---
routeOverride: "/blog/browser-extension-cors-bridge"
title: "Your home server says no: a browser extension as a CORS bridge"
description: "Parrot's web app couldn't read from Storyteller, Audiobookshelf or OPDS servers because they send no CORS headers, and a server at home is out of reach for a public https page anyway. How Parrot Connector, a small Manifest V3 extension, fetches for the page: one approval per origin, one Port per request, base64 chunks with flow control, a 20 second keep-alive, and the redirect gap I chose to accept."
date: "2026-12-08"
cover: "/articles/browser_extension_cors_bridge.jpeg"
---
# Your home server says no: a browser extension as a CORS bridge

Parrot is an ebook and audiobook reader. On a phone it talks to your own book server directly: a Storyteller on a NAS, an Audiobookshelf, a Calibre-Web, any OPDS catalogue ([how the OPDS client works](/blog/opds-catalogue-client-kotlin-multiplatform)). The same Kotlin code also runs in a browser through Kotlin/Wasm ([how that started](/blog/android-app-in-the-browser-kotlin-wasm)), and there it hit a wall that no amount of Kotlin could get around.

This note is about that wall, the options I weighed, and the small browser extension that ended up carrying Parrot's requests over it.

---

## The wall is a rule, not a bug

A web page may send a request to another origin, but it may only *read* the answer if the server says so with `Access-Control-Allow-Origin`. Phone apps have no such rule. Self-hosted book servers mostly don't send the header, because nobody asked them to.

So the web app at `https://parrotapp.dev` could use Parrot Cloud and browse Project Gutenberg, and that was it. Storyteller: no, measured. Audiobookshelf, Kavita, Calibre-Web: no, from their code. Gutenberg downloads and covers: no. `mode: "no-cors"` doesn't help either. The request reaches the server, but the page gets an opaque answer it can't read.

And CORS was only the first hurdle. A server at home adds two more:

- **Local network access.** A public page reaching a private address (`192.168.1.20`, `nas.home`) now gets a browser permission prompt in Chromium ([Chrome's Local Network Access](https://developer.chrome.com/blog/local-network-access)).
- **Mixed content.** `parrotapp.dev` is a `.dev` domain, so it's HSTS-preloaded and https only. Plenty of home servers are plain `http://`.

---

## The options

I wrote them down with costs before building anything:

| Option | Reaches home servers | Cost to the user |
|---|---|---|
| A relay on our own backend | No | Nothing |
| A help page for users who run a reverse proxy (4 header lines) | Yes | Edit their proxy |
| Ask Storyteller and Audiobookshelf to add CORS upstream | Yes, someday | Update their server |
| A desktop wrapper (Electron or Tauri) | Yes | Install an app. It stops being a web app. |
| **A browser extension that fetches for the page** | **Yes** | **Install it, approve each server** |

The relay was the tempting one, because it's invisible to the user. It also can't see anything on your home network, it would carry your server's password and whole audiobooks through my backend, and it only really fixes public catalogues. I said no to it.

The proxy help page works (I measured sign-in, book list and downloads through a proxy that adds the headers), and it stays as the fallback. But it asks a lot of a reader. The extension was the only option that works for everyone on a desktop browser, home servers included. Phones don't need it: they have the app.

---

## What an extension can do that a page can't

An extension with a host permission for an origin can `fetch` that origin from its service worker, and CORS doesn't apply. That's the entire trick. Everything else in this note is about doing it without turning the extension into an open proxy.

The rules I started from:

- **Only Parrot may use it.** In Chromium, `externally_connectable` lists the pages that may talk to the extension, and the release build lists exactly one: `https://parrotapp.dev/*`. On any other page `chrome.runtime` isn't even defined. The worker checks the sender's exact origin again anyway.
- **Only servers the user approved.** Host permissions are optional, and one approval covers exactly one origin: scheme, host and port.
- **No cookies, ever.** Every fetch uses `credentials: "omit"`, and headers like `Cookie`, `Origin`, `Referer` and `Sec-*` are dropped before the request goes out. A `Set-Cookie` in the answer isn't stored or passed on.
- **Parrot Cloud never goes through it.** The page sends Supabase and its own files straight to the browser's `fetch`, even if someone approved those origins.

---

## Approving a server

When the page first needs a server, it asks the extension to open its own small window: "Let Parrot reach this server?" with the server's origin and the page that asked. Allow calls `chrome.permissions.request` with a pattern for that one origin, and then the browser shows its own prompt on top. Two clicks, both of them from the user, and neither of them inside the page.

The pattern needs care. A Chromium pattern without a port matches every port of the host, so the port is always written out, including the defaults:

```js
function patternOf(origin) {
    const u = new URL(origin);
    if (PER_HOST) return `${u.protocol}//${u.hostname}/*`;
    return `${u.protocol}//${u.hostname}:${u.port || (u.protocol === "https:" ? 443 : 80)}/*`;
}
```

That `PER_HOST` branch is Firefox. There, a match pattern that names a port never matches anything (measured in Firefox 158), so the permission has to cover the whole host. The extension then keeps its own list of the exact origins the user approved and checks both. Firefox's prompt still shows the host, not the port, which I'd rather it didn't.

Most of the bugs in this part were about questions nobody was waiting for any more. A tab closed while its approval window was open. A page navigated away. Two requests asked about the same server at once. Each of those needed the window to close when the last waiter left, and a late click in an old window must never settle a newer question.

---

## One Port per request

Runtime messaging between a page and an extension is JSON only. A `Uint8Array` arrives as a plain object with numbered keys, so binary data travels as base64. One-shot `sendMessage` is fine for "is it installed?" and "is this server approved?", but a 150 MB book needs streaming. So each fetch gets its own Port:

```
page -> {t:"req", url, method, headers, body, timeoutMs}
ext  -> {t:"head", status, statusText, headers, url, redirected}
page -> {t:"more"}
ext  -> {t:"chunk", b64}      at most 1 MiB
page -> {t:"more"}
...
ext  -> {t:"end"}
```

The extension reads from the server only when the page asks for `more`. Without that, a fast server would fill the page's memory with base64 strings faster than Wasm could take them. On the page side, the chunks feed a `ReadableStream`, so Ktor's browser engine gets an ordinary `Response` and the shared networking code doesn't know an extension is involved. The 150 MB test book arrived in under a second through the extension, with the same SHA-256 on both ends.

There's a second reason for the chunk loop: a chunk goes out when it's full **or** after one second with anything in it.

```js
while (size < CHUNK && !(size && Date.now() - begun > 1000)) {
    const { value, done: last } = await reader.read();
    if (last) { ended = true; break; }
    parts.push(value); size += value.length;
}
```

That's because of how Manifest V3 workers die.

---

## Keeping the worker alive

A Manifest V3 service worker is stopped after about 30 seconds without extension events. An open Port doesn't count as activity, and a slow server is silent. So a download from a slow NAS could have its worker stopped halfway through.

The fix is a little silly. Any extension API call resets the idle timer, so while a request is open, the worker makes a harmless one every 20 seconds:

```js
const keepAlive = setInterval(() => chrome.runtime.getPlatformInfo(), 20000);
```

I measured both sides in Firefox, whose Manifest V3 background is an event page with the same idea. A server silent for 90 seconds without the call: the background was stopped mid-wait. With it: the late answer arrived in the same background. A 400 second slow download ran in one background from start to end.

If the worker does get stopped, the Port closes with neither `end` nor `error`. The page reads that as `worker-restarted` and may try again. Nothing is resumed in the middle.

---

## Who asks, and when

The page side decides per request. I didn't want to ask anybody anything for a server that works without help (a Komga with CORS turned on, for example), so the order is:

1. Parrot Cloud and the page's own files: the browser's `fetch`, always.
2. An origin the extension already approved: through the extension.
3. Anything else: the browser's `fetch` first. If that gets **no answer at all** and the extension is installed, ask once per origin per page session, and if the user allows it, send the same request again through the extension.

Covers never trigger the question. A library page with forty covers from an unapproved server must not open forty windows, or even one.

The extension check itself costs a little. Firefox has no `externally_connectable`, so there the page talks to a content script through `window.postMessage`, and a "hello" that never gets an answer is the only way to learn the extension isn't installed. The page waits up to 1.5 seconds for it, once per page session, before its first request to a user's server.

---

## The redirect gap

This is the part I accepted rather than fixed.

The extension should check every hop of a redirect against the approved list. In a Chromium extension service worker, `fetch` with `redirect: "manual"` returns an opaque answer with no `Location` header (measured, Brave on Chromium 155), so there's no hop to check before it's sent. What the extension does instead is follow the redirect and check the final address. An unapproved one gives `not-approved`, and nothing of its answer reaches the page.

But the hop *was* sent. Measured: a GET with `Origin: null`, no cookies, and no `Authorization` (Chromium drops it across origins). Firefox does the same, without any `Origin` header at all. So a server you approved could make the extension send a bare GET to another address, and that skips the local-network prompt. It can't read the answer, and it gets no credentials. The real fix is the `webRequest` permission to see each hop, which is a much scarier line in a store listing. I wrote the trade-off down in the release checklist and shipped without it.

---

## Testing an extension headless

Every check runs from one Node command against throwaway servers: a stock Storyteller in a container, a slow-download server, a server that echoes cookies, a second page origin that plays the stranger. Chromium is driven over the DevTools protocol and Firefox over WebDriver BiDi, which can install a temporary add-on from a folder.

A few results I'm glad I measured instead of assumed:

- A foreign page got `chrome.runtime` as `undefined`, and the test server saw nothing from it.
- A cookie set by the page, plus a forged `Cookie` header, both arrived at the server as nothing.
- A 16 MiB + 1 byte upload never reached the server. 15 MiB arrived with the same hash.
- From a public https page, a server at `192.168.1.98`, one at `127.0.0.1` and one at `nas.home` all answered through the extension, with no local network prompt.
- Zero requests to Parrot Cloud's backend went through the extension in any run.

The one thing headless can't do is click the browser's own permission prompt. That part I checked by hand.

---

## Where it is now

Parrot Connector is on the [Chrome Web Store](https://chromewebstore.google.com/detail/gjiehfkleenppbjmafjdbjjjlbjjjphm) (Brave and other Chromium browsers use it too), on Edge Add-ons and on [Firefox Add-ons](https://addons.mozilla.org/firefox/addon/parrot-connector/). It is under 400 lines of plain JavaScript with no dependencies. Safari is researched and not built: it needs a small signed Mac app around the extension.

What I'd tell someone facing the same wall: before building an extension, check whether your users' servers can just send the header. If they can't, keep the extension stupid. Mine does one thing, fetch an approved origin without cookies, and every rule around that is something the page can't talk it out of.

[Try Parrot in your browser](https://parrotapp.dev/) or read more [about Parrot](/parrot).
