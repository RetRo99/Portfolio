---
routeOverride: "/blog/kokoro-onnx-runtime-threads-android"
title: "More threads made Kokoro slower: ONNX Runtime TTS on Android phones"
description: "Kokoro text-to-speech on ONNX Runtime, benched on two Android phones and a tablet: why 4 threads beat 6 and 8 on big.LITTLE chips, how the S24 capped its fastest core while thermal status still said 0, and the longer run that corrected my first conclusion."
cover: "/articles/kokoro_threads_android.jpeg"
date: "2026-12-17"
---
# More threads made Kokoro slower

*ONNX Runtime text-to-speech on two phones and a tablet, and the throttling the thermal API didn't report*

I build Parrot, an e-book reader that reads books aloud. The voices run on the phone. There is no server, and the book text never leaves the device. For that to work, the phone has to make speech faster than it plays it.

The number I watch is the real-time factor, RTF. It is synthesis time divided by audio length. At 0.5, the phone makes a minute of speech in 30 seconds. At 1.0, it just keeps up. Above 1, the listener waits between sentences. That gap is the first thing people notice.

The voice in this post is Kokoro: an 82M parameter model, int8, on ONNX Runtime 1.29 for Android. I wanted to answer one small question. How many threads should it use? The usual answer is "all the cores". On these devices that was wrong.

## The bench

I wrote a debug-only screen that reads 40 sentences from the first chapter of Alice in Wonderland. That is 164.8 seconds of audio. For each run it logs load time, time per sentence, total RTF, thermal status at the start and end, and which CPUs the threads were allowed on.

I ran it on a Galaxy Z Fold3 (Snapdragon 888), a Galaxy S24 (Exynos 2400) and a Lenovo tablet (Snapdragon 870). These are not new phones, and none of them is cheap.

Heat ruins phone benchmarks. So before each run, the bench waits until the device is cool. It polls PowerManager and waits for thermal status 0 and a thermal headroom under a set value. One run on the Fold3 slipped through at status 1; I marked it.

The gate uses headroom, not battery temperature, for an annoying reason. Parrot prepares audio in the background, but only while charging. To keep that work out of the bench, I told Android the battery was unplugged with `dumpsys battery`. That override also freezes the battery temperature Android reports. So the obvious gate never moved.

Each setting ran twice on the phones and once on the tablet. Two runs per cell is thin, and I'll say where it matters.

## More threads, slower

| Threads | Fold3 (SD888) | S24 (Exynos 2400) | Lenovo (SD870) |
|---|---|---|---|
| 2 | 1.164, 1.157 | 0.945, 1.207 | 1.384 |
| 3 | not run | 1.365, 1.386 | not run |
| 4 | 1.038, 1.070 | 1.287, 1.295 | 1.297 |
| 6 | 1.404, 1.414 | 1.238, 1.255 | not run |
| 8 | 1.374, 1.402 | 1.540, 1.557 | not run |

RTF for the whole 40-sentence run. Lower is better, under 1 keeps up. The Lenovo ran once per setting.

![RTF by thread count on each device](/articles/kokoro_threads_rtf.svg)

On the Fold3, 4 threads won with 1.038 and 1.070. Two threads gave about 1.16. Six and eight threads were worse than two, at 1.37 to 1.41. The Lenovo agreed: 4 threads at 1.297, 2 threads at 1.384. The S24 is its own story, below.

The reason is the CPU layout. Phone chips mix a few fast cores with slower ones. Linux reports each core's relative speed in `/sys` as `cpu_capacity`. On the Fold3, CPUs 0 to 3 read 325, CPUs 4 to 6 read 828, and CPU 7 reads 1024. So it has four fast cores and four slow ones. The Lenovo has the same shape.

ONNX Runtime splits each operator across its threads, then waits for the last one. With 4 threads, all of them can sit on fast cores. With 6 or 8, some land on the small cores, and every operator waits for them. On these devices, more threads than fast cores cost 30 to 40 percent.

So I tried pinning the threads to the fast cores. ORT has a session option for thread affinity. I set it, and the bench's CPU column didn't change: every thread could still run on CPUs 0 to 7. As far as I can tell, ORT 1.29 ignores that option on Android. The speed matched too, 1.052 and 1.062.

I also tried the other knobs. Turning thread spinning off was worse on the Fold3, at 1.123 and then 1.514. Dynamic block sizing gave nothing (1.078, 1.074). An optimised model saved to disk cut load time from about 1.5 s to 698 ms. RTF stayed the same, and the file was 113.6 MB next to the 92 MB model. One second of load wasn't worth that much storage.

XNNPACK looked fine at first, with RTF 1.073. Then I checked the audio length. It produced 202.9 s of audio for text that gives 164.7 s everywhere else. So the RTF was measured on different output. I dropped it without finding out why.

## The S24 was throttled at thermal status 0

The S24 has a different layout. Its `cpu_capacity` reads 253, 653, 730 and 1024 across its clusters. Six cores have at least half the speed of the fastest. So I expected 6 threads to win here.

The numbers didn't say much. Six threads gave 1.24 to 1.26, four gave 1.29, three gave 1.37 to 1.39, eight gave 1.54 to 1.56. And the very first 2-thread run gave 0.945.

That was the only Kokoro run under 1 in the whole bench. It looked like the answer: fewer threads, less heat, real time. It wasn't.

The 0.945 was the first run of the day. Every S24 run after it landed between 1.2 and 1.4, whatever the setting. So I added the fastest core's `scaling_max_freq` to the bench log. That file shows the frequency cap the kernel has set right now.

At the start of the next cool run, the cap read 2784 MHz. The core can do 3207. During the run and after it, the cap sat at 1536 to 1728 MHz. Mid-run, every cluster was capped at 1536 MHz. Thermal status read 0 the whole time. The skin was at 36 to 38 C, and this phone moves to status 1 at 38 C.

So the gate passed, and the phone was already slowed down. On this phone, thermal status 0 does not mean full speed. The Fold3 capped its fast core too, at 2150 of 2841 MHz. But it at least said so: its status went from 0 to 3 within one run, about three minutes. The Lenovo showed no cap, but it was also sitting on its charger.

Here is the reading that matters, from the bench code:

```kotlin
val status = if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else -1
val headroom = if (Build.VERSION.SDK_INT >= 30) "%.2f".format(power.getThermalHeadroom(0)) else "-"
// The fastest core's frequency cap: phones throttle by capping it long before status 1.
val capMhz = runCatching {
    File("/sys/devices/system/cpu/cpu$top/cpufreq/scaling_max_freq").readText().trim().toInt() / 1000
}.getOrDefault(-1)
```

I should be honest about one gap. The 0.945 run had no frequency logging yet. So I can't prove its clock was higher. What I can say is this. It was the first run. Three more 2-thread runs gave 1.207, 1.272 and 1.369. And the next cool start already showed a cap. I trust the repeated numbers over the single good one.

## Then a longer run corrected me

A bench of 40 sentences is short. Listening to a book is not. So the next step was a live run on the S24: Kokoro at 1x, ten minutes of a later Alice chapter, in the normal player. Thermal status stayed 0 throughout.

That run first concluded that 2 threads were better, because they ran cooler. Review caught it. Here are the RTFs per stretch of the ten minutes:

| Threads | Stretch 1 | 2 | 3 | 4 |
|---|---|---|---|---|
| 4 | 1.46 | 1.37 | 1.39 | 1.37 |
| 2 | 1.45 | 1.41 | 1.51 | 1.49 |

They start level, then 2 threads fall behind: 1.49 against 1.37 at the end. Two threads did run 1.6 C cooler. Cooler, but slower. The setting went back to 4.

Neither setting keeps up at 1x on this phone. With 4 threads, there were 33 waits over one second in ten minutes. The longest was 14.1 s. A larger read-ahead buffer of 12 sentences helped only at the start: 1.19, then 1.35 to 1.42.

## What shipped

The rule in the app now counts the fast cores. A core is fast if its `cpu_capacity` is at least half the fastest. Then it clamps to 2 to 4:

```kotlin
internal fun intraOpThreads(capacities: List<Int>, processors: Int = capacities.size): Int {
    val fastest = capacities.maxOrNull() ?: 0
    if (fastest <= 0) return processors.coerceIn(2, 4)
    return capacities.count { it * 2 >= fastest }.coerceIn(2, 4)
}
```

That gives 4 on the Fold3 and the Lenovo, 4 on the S24 (six fast cores, clamped), and 2 on a phone with two big cores. If `cpu_capacity` is missing, it falls back to each core's max frequency, then to the core count. A unit test covers seven sysfs layouts. The cap at 4 is not a claim that 4 is best. On the S24, heat moved the numbers more than threads did, so I picked the value that was never clearly beaten.

This all runs on plain onnxruntime-android. Before, Parrot used sherpa-onnx, and I moved Kokoro off it to drop espeak-ng, which is GPL. The phonemes now come from a separate G2P front end. The move cost speed. On the S24, a 21-sentence chapter went from RTF 1.055 to 1.246, about 15 to 25 percent slower. That comparison was hot: the phone was charging, at thermal status 1 and about 51 C, and the runs weren't interleaved. So treat the size of the gap loosely. The old build also dropped text, since espeak cut sentences at "Mr.". The APK grew by 1.11 MB.

So: Kokoro does not keep up at 1x on these devices. The bench gives about 1.05 on the Fold3, 1.2 to 1.4 on the S24 and 1.30 on the Lenovo. On all three, the rule picks 4, which is what the old code picked too. So it changed nothing on these devices. It matters on phones with fewer fast cores, where 4 threads would spill onto slow ones. For comparison, Supertonic, a smaller voice, ran at 0.76 to 0.78 on the S24 in the same bench. That one keeps up.

## What I'd measure next

The holes in this data are clear to me. Every cell needs three or more runs, interleaved, so heat drift spreads across settings instead of landing on one. Every run needs per-core clocks and thermal headroom logged from the first second, not added halfway. I'd compare int8 with fp16 and fp32, which I never ran because they need another model download. NNAPI and XNNPACK deserve a fair test, with the audio checked before the RTF counts.

I have no memory or battery numbers for any of this. A reader that talks for hours needs both. And all three devices are flagships, from 2021 to 2024. The real test is a mid-range Snapdragon phone that someone keeps for five years. That is where a thread count of 4 and a capped big core will matter most.
