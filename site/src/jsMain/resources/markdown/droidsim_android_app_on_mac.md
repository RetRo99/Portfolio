---
routeOverride: "/blog/droidsim-android-app-on-mac"
title: "DroidSim: running a real Android app on a Mac without an emulator"
description: "Google's Android CLI hides a simulator called DroidSim that runs one Android app as a plain macOS process, with no VM. I ran Parrot on it for 22 rounds: what worked, what needed a patch, what is impossible, why the engine kept dying of SIGPIPE, and where it fits next to an emulator."
date: "2026-12-14"
cover: "/articles/droidsim_android_app_on_mac.jpeg"
---
# DroidSim: running a real Android app on a Mac without an emulator

Google's Android CLI has a feature its docs never mention. Set `ANDROID_CLI_APKSIM=1` and run `android apksim`. It downloads a 598 MB pack and opens your APK in a Mac window. There's no emulator image, no hypervisor and no QEMU. The pack calls itself DroidSim.

I wanted to know if it could replace the emulator for everyday checks on Parrot, my ebook and audiobook reader. Parrot is a decent stress test. It has a WebView reader, ONNX Runtime voices, Media3 audio, foreground services and catalogue downloads. So I ran it on DroidSim for 22 rounds and wrote down what happened.

Everything here comes from one version: Android CLI 1.1.17205650, DroidSim 0.1.0, built from AOSP `android-17.0.0_r1`, API 37. Google hasn't documented any of it. These are my measurements on that build, and a newer CLI may change any of them.

---

## What DroidSim is

DroidSim runs one Android app inside one macOS process. I read through the pack to see how.

The `host/` folder has 75 arm64 dylibs. They include `libart`, `libbinder`, `libhwui`, `libminikin` and `libsqlite`. ANGLE does GL on Metal, and SDL2 handles the window, input and sound. So your Kotlin runs on a real ART, just on macOS. System services are faked inside the app process. There is no separate system server.

Your own `.so` files go through `libdroidsim_nativeloader.dylib`. It's an ELF loader that maps arm64 libraries into the Mac process. It binds their NDK imports to macOS replacements. Anything it can't bind is logged as `DROIDSIM-UNIMPL`. For Parrot that was `libvulkan.so` and `syscall(279)`. That's `memfd_create`, which ML runtimes use for shared memory.

Each instance runs one app. There's no launcher, DocumentsUI, share sheet, Play Services or camera.

The device calls itself `droidsim`. `ro.droidsim=1` is set if your app wants to detect it. `Build.IS_EMULATOR` is false, so emulator checks take the real-device path. The API level is fixed at 37.

The pack folder is named after the CLI version. DroidSim only updates when the CLI does.

Also, don't mix it up with `aglose/apksim` on GitHub. That's an unrelated rebuild of the same idea. Tools that wrap an APK as a Mac app are something else too.

---

## Running it

```
brew install --cask android-cli
ANDROID_CLI_APKSIM=1 android apksim -- run --audio null --renderer software parrot.apk
```

I passed two flags every time. `--audio null` keeps it quiet. The default plays real sound on the Mac. `--renderer software` fixed the reader. With the default GPU renderer the EPUB reader's WebView stayed blank.

Everything else goes through `ctl`. `dump-views` gives the view tree as JSON. `input tap / swipe / key / text` drives the app. `screenshot` saves a PNG. `logcat` and `am start / force-stop` do what you'd expect. That's enough to script a flow. My helper finds a node by its label and taps the middle of it:

```
android apksim -- ctl $INSTANCE dump-views > v.json
# find the node whose text or desc matches "Read", tap its centre
android apksim -- ctl $INSTANCE input tap $x $y
```

Tap by label. My fixed-coordinate taps fired before the screen was ready and missed.

On an Apple silicon Mac, cold starts took 2.59, 2.72 and 2.66 s. A warm relaunch took under a second. `install -r` took 13.6 s. Idle, the engine used about 0.8 GB. The tablet and foldable profiles also started in under a second.

---

## What worked

With the software renderer, most of the plain app just ran. Onboarding, the library, catalogue browsing and book downloads all worked. In the EPUB reader I could turn pages, scroll, jump chapters, search and bookmark. The PDF reader worked too. Settings, themes, profiles and statistics were fine, and the app came back after process death. mp3 audiobooks played through Media3 with the sleep timer, speed and skip. Firebase started, WorkManager jobs ran, and SQLDelight data survived a force-stop. Layouts looked right on the phone, tablet and foldable profiles.

I tracked 45 features. 24 worked without any change. For something that starts in under three seconds, I think that's a lot.

---

## What failed

### Notifications after a WebView

Read-aloud crashed the engine every time, with SIGSEGV at address 0x0. It took me a while to see the pattern. Once a WebView exists in the process, any `createNotificationChannel` or `notify` call crashes. I confirmed it with a 150-line probe app that made each call with and without a WebView. Parrot posts notifications for playback, voice downloads and sync, so all three died. I patched the notification calls out locally. Then Supertonic, Kokoro and Piper voices synthesised and played without a crash. So ONNX Runtime was never the problem.

### Codecs

The decoder list has mp3 and aac. Opus, Vorbis and FLAC report a moving position while nothing plays. There's no AAC encoder. `MediaExtractor` and `MediaMetadataRetriever` are stubs that report zero tracks.

### m4a after the reader opens

An m4a played in 16 of 16 runs in a plain Media3 probe. It also played in Parrot, as long as the reader was never opened. After opening an EPUB, the same file crashed ExoPlayer's playback thread 3 times out of 3. I never found out why.

### JPEG in the WebView

I loaded a probe page with one image of each type. PNG, WebP and GIF showed up. JPEG didn't. So every JPEG in a book shows as broken.

### Text selection

DroidSim has no selection toolbar service. A long-press selects text, but nothing appears to act on it. Highlights and notes only worked after I made the app poll the selection itself.

### Maestro

Maestro appends ` &` to `am instrument`. DroidSim's `adbd` refuses that with "runs single commands only". I wrote a small adb proxy to fix it, and the driver started. It still didn't help. While instrumentation runs, the engine hosts only the test packages. `launchApp` for Parrot throws `ActivityNotFoundException`, and no proxy changes that.

### Things with nothing to run on

File pickers, the share sheet, widgets, Android Auto, Google sign-in, recording audio, system TTS and the camera can't work. DroidSim ships nothing for them. `AudioRecord` just returns silence.

---

## SIGPIPE, the one I couldn't explain

In practice the worst problem was SIGPIPE. The engine died of it at random moments. It was often within 40 ms of a tap or a `dump-views`, and up to about 2 s after one in the rounds I timed. The backtrace ends at `_sigtramp` with no app frames.

The death rate swung a lot on the same flow:

| Round | Deaths |
|---|---|
| 11, network open | 6 of 8 |
| 11, outbound traffic blocked | 0 of 8 |
| 16 | 8 of 16 |
| 17, headless | 0 of 6 |
| 19 | 2 of 16 |
| 22f | 5 of 5 |

I checked my launch shell first. Stdin came from `/dev/null` and output went to a file, which `lsof` confirmed. Detached launches still died. Launching under `trap '' PIPE` changed nothing, but I couldn't confirm the setting reached the engine. Killing 75 `ctl` clients mid-run didn't take the instance down. Last, a probe app wrote to closed peers from Java, TLS, the WebView and a pipe. Each write got EPIPE back, as it should, and 14 of 14 launches survived.

Round 11 points at networking: 0 of 8 deaths with traffic blocked, p = 0.0014. But blocking traffic also blocks half of what Parrot does, so I can't call it the cause. If you script DroidSim, put a retry around every launch.

---

## Where it fits

DroidSim is the fastest way I've found to see an Android screen on a Mac. A debug build is up in under three seconds. You get three device profiles and a `ctl` you can script. I'd use it for a first look after a UI change, a tablet layout check, or a smoke run of a plain flow.

I wouldn't use it instead of an emulator or a phone. Notifications after a WebView, most codecs and m4a after the reader all failed inside DroidSim. Apps with heavy native code will hit those gaps first. SIGPIPE killed anywhere from none to all of the launches in a round. Maestro can't launch the app, and `ctl` scripts don't carry over to other tools. Pickers, the share sheet, a launcher and Play Services are missing.

So I keep it for quick looks, and I stay on the emulator for anything with media, notifications or a release behind it. DroidSim is at 0.1.0 and still hidden behind an environment switch, so I'd expect a lot of this to change. Has anyone else tried it on an app with heavy native code?
