# Architecture

Two modules, one rule: everything that decides something is pure Kotlin in `:domain`,
and everything that touches Android is in `:app`. `:domain` is a plain JVM module, so an
Android import there does not compile.

## Modules

```
domain/   pure Kotlin, zero Android imports - unit-tested on the JVM
  model/      ISSF ground truth (IssfRules), SeriesSpec, TrainingScope, TimingConfig
  engine/     SessionPlanner (event+scope -> series list)
              ScheduleBuilder (series list -> deterministic CueSchedule)
              CueSchedule.collapseWindow (manual advance, pure)
              SessionClock (real time to schedule time, waits taken out)
  analysis/   SeriesAnalyzer (shots + windows -> SeriesAnalysis)
              FeedbackComputer (mode-aware verdict + metrics)
  detection/  OnsetDetector (which sounds are sudden and loud), ShotSelector
              (which of them are shots), Calibration, ShotCalibration, CaptureClock
  stats/      Statistics (aggregates built from the same SeriesAnalysis)

app/
  data/       Room entities + DAOs, repositories, ScopeParam codec
  service/    SessionPlayer (schedule playback on the monotonic clock)
              ShotDetectionController (capture -> domain detector)
              TrainingSessionManager (owns a live session)
  audio/      Oboe engine (native) + Java fallback, cue tones, spoken commands
  ui/         Compose screens (home, scope picker, range, review,
              programs, progress, settings), MVVM-lite
```

## Decisions

**Why the timing engine is pure and up-front.** The whole session timeline is
computed before the first cue fires, from `(event, scope, reps, seed)` plus
config. Same inputs, same schedule — which is what makes the golden-file tests
in `domain/src/test/resources/golden/` meaningful. The playback layer
(`SessionPlayer`) is the only code that touches a clock, and it treats the
schedule as read-only (manual advance goes through the pure `collapseWindow`).

**Why the monotonic clock.** All dispatch is against
`SystemClock.elapsedRealtimeNanos()`. Wall-clock time can jump (NTP, time
zones); the monotonic clock cannot, and it keeps counting in Doze. The visual
transition is the authoritative signal because a screen commit is ~one frame
(≈16 ms) from the scheduled instant, well inside the ±50 ms budget, whereas
audio output latency is device- and route-dependent.

**Why no foreground service.** A session is only timed while its screen is in front: leaving
it aborts an open window and pauses the rest. The range screen stays lit, and Android neither
dozes nor mutes the microphone of an app in front. A service would only have kept the
microphone open while nothing was being timed. The price: Android may close a session that
stays paused in the background for long. Its saved series are kept.

**Why Oboe, not MediaPlayer/SoundPool.** MediaPlayer has decoder spin-up and
unbounded start latency; SoundPool gives no latency guarantees and re-mixes
through a slow path on many devices. The Oboe output stream is opened once in
low-latency/exclusive mode and cue tones (`CueTones`) are pre-synthesized PCM mixed in from
the next callback — triggering a tone is one atomic store. Capture uses an
Oboe input stream with the `Unprocessed` preset so AGC/noise suppression does
not mangle muzzle-blast transients. If the native library is unavailable the
app falls back to `AudioTrack`/`AudioRecord` low-latency mode
(`JavaAudioEngine`) so emulators still work; the fallback is honest — it never
pretends to Oboe's latency.

**Bluetooth.** Bluetooth audio adds 100–300 ms of variable sink latency. The
app watches for a Bluetooth audio route and shows a persistent "trust the screen"
warning. Settings → Cues can instead send both window tones early
(`SessionPlayer.audioLeadMs`), by a delay set by hand or measured by holding an
earpiece against the phone's microphone (`SoundDelayCheck`). The lead applies only
while Bluetooth is connected: when headphones drop out, the next tone comes from the
speaker on the boundary itself. The schedule and the visual boundaries never move
(asserted in `SessionCuesTest` and `TimingAccuracyTest`).

**Spoken commands** (off by default) say LOAD, ATTENTION and UNLOAD in the app's
language through Android's text-to-speech. Only a voice stored on the phone is used, so
the app stays offline; without one ATTENTION falls back to its tone. A command never
overlaps an open window or its late-shot second, where the microphone is listening.
UNLOAD comes after that second. Dry fire speaks only ATTENTION.

**CSV export** (Progress → Save as CSV) writes one line per shot to a file you choose.
`record` is `final` for what you kept in the review and `raw` for what the microphone
heard, so filter on it before you average anything. All numbers are whole numbers.
`window_ms` is the planned window and `open_ms` how long it was really open, which differs
after Advance. The separator is `;` where the decimal separator is a comma, as in Polish.

**Manual start.** Every series parks in an `ARMED` state until the shooter taps
START — you are rarely standing ready the instant a drill is selected. The
timeline parks at the `SeriesStart` cue and `SessionClock` takes the wait out of
the session time, as it does for the review and a pause, so arming can never
shift a window boundary. It also remembers when each wait happened: a sound made
while the timeline waited belongs to no series and is dropped.

## Training scope parameterization

`TrainingScope` is a sealed type: `FullMatch`, `SingleStage(stage)`,
`IsolatedSeries(kind, reps)`, `Custom(windowMs, expectedShots, reps)`,
`DryFire(windowMs, reps)`. `SessionPlanner.plan(event, scope)` expands it to an
ordered `List<SeriesSpec>`; `ScheduleBuilder` turns that into the cue timeline.
A program block is just an encoded `(event, scope)` pair (`ScopeParam` codec,
also used in nav routes), so a saved program is an ordered list of scoped
blocks and a program run is one concatenated schedule.

## Data and auditability

Every fired series stores: the scheduled per-exposure open/close instants
(`windowsPacked`), every sound heard with its loudness and confidence
(immutable), the corrected shot set
(with per-shot provenance DETECTED/ADDED/ADJUSTED), manual-advance actual
elapsed time, and the verdict as worded at the time. Statistics, and the verdicts
shown in Progress, are recomputed from the
corrected shots through the same analyzer that produced the on-the-spot
feedback — one code path, no drift by construction.

## Assumptions

1. **Schedule offsets are from session start (t = 0)**, not per-series. Every
   cue carries its series/exposure index, so per-series offsets are trivially
   derivable, and one deterministic timeline per scoped session is simpler to
   golden-file test and to play back.
2. **STP full match order** is 150 s stage → 20 s stage → 10 s stage, 4 series
   of 5 each (the rulebook course of fire).
3. **ATTENTION before every series.** Under the 2025 rulebook every 25 m
   series starts with ATTENTION followed by 7 s ± 0.1 s of red before the
   first green (8.7.6.3 f/h, 8.7.6.4 g, 8.7.6.5 d). The ready interval
   defaults to that 7 s; the optional ±1 s jitter in Settings is a training
   aid and is *not* ISSF timing. The Duel's 7 s red before each later
   exposure is fixed by the rules.
4. **Review pauses the session.** After each series the timeline parks in a
   REVIEW phase until the shooter saves or discards; the inter-series rest
   starts counting on continue. Correction must be unhurried, and this keeps
   the schedule audit-clean (the rest is simply re-anchored, windows never move).
5. **Manual DI** (a small `AppContainer`), no Hilt — the graph is ~8 objects.
6. **Mixed programs and detector presets:** the dry-fire high-sensitivity
   detector applies when *all* blocks of a program are dry-fire. A mixed
   live/dry program uses the live-fire preset (switching detector configs
   mid-session is deferred with the other future work).
7. **Language switching** uses the AndroidX per-app locale API; on Android < 13
   the choice applies after activity recreation.

## Range screen and look

**Range screen options** (Settings → Range screen): a colour-blind palette
(orange and blue instead of green and red), full
brightness while on the line, and silencing notifications during a session
(needs Do Not Disturb access). Pause, Advance and Stop need a 1 s hold while
a series is live, so a glove brush can't end a series. Advance only shows for
windows of 20 s or more.

**Look.** The app is black and white; red and green are kept for the range lights and
for shots judged against them. FIRE is an unbroken bright field with a triangle, a closed
target is a darker field with a square inside a thick black frame, so either one can be
told from colour, brightness, outline, shape or word alone. Colours, type, spacing and
shapes live in `ui/theme/Theme.kt`, shared components in `ui/common/`. Dark only. The type
is Sofia Sans (SIL Open Font License, `assets/licenses`). Before and after pictures are in
`docs/screenshots/`.
