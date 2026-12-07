# ISSF Pro Shot Timer

A training timer for ISSF 25 m pistol events (RFPM, STP, CFP, SP) plus a
dry-fire mode, built for shooters training on paper targets: acoustic shot
detection gives you splits and first-shot reaction, a full-screen red/green
field mirrors EST lights through hearing protection, and one-tap scope presets
get you from the home screen to the line in two taps.

## Assumptions made against the spec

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

## ISSF rules (2025 edition)

Timings follow the **ISSF Pistol Rules, Edition 2025** (in force from
1 January 2026). Settings → ISSF rules can switch back to the 2023 edition.

| Rule | 2025 | Where |
|---|---|---|
| Precision series (25m Pistol, CFP) | **240 s** (2023: 300 s) | 8.7.6.4 table |
| ATTENTION + 7 s red before the first green | every 25 m series | 8.7.6.3, 8.7.6.4, 8.7.6.5 |
| READY position (45°) | RFP, Duel, STP 20 s / 10 s; not STP 150 s or Precision | 8.7.2, 8.7.6.5 e |
| Sighting series | one before each RFP stage (8 s); one per stage of that stage's type for 25m Pistol / CFP; one 150 s before STP | 8.7.6.3 b, 8.7.6.4 a, 8.7.6.5 a |
| EST tolerance | green lasts series time + 0.1 s; Duel 3 s + 0.3 s | 8.7.6.4 i |

The range screen labels a sighting series and shows the 45° hint only where
the READY position applies. Sighting series are off by default (Settings →
ISSF rules) and are never counted in statistics. A shot that lands after the
nominal close but inside the EST tolerance is still marked OT, with "(EST ok)"
beside it: a shot an electronic target would have taken, but late against the
nominal time.

**Range screen options** (Settings → Range screen): a colour-blind palette
(orange and blue instead of green and red, with ▶/■ glyphs on both palettes), full
brightness while on the line, and silencing notifications during a session
(needs Do Not Disturb access). Pause, Advance and Stop need a 1 s hold while
a series is live, so a glove brush can't end a series. Advance only shows for
windows of 20 s or more.

## Building and running

```bash
# Full app (needs Android SDK; NDK + CMake auto-install on first build):
./gradlew :app:assembleDebug

# Domain unit tests - pure JVM, no device, no emulator:
./gradlew :domain:test

# Re-record golden schedule files after an intentional engine change:
./gradlew :domain:test -Dgolden.record=true   # then REVIEW the diff

# Instrumented timing-accuracy test (device attached):
./gradlew :app:connectedDebugAndroidTest
```

Min SDK 26, target 35. The `:domain` module is a plain Kotlin JVM module —
open the project in Android Studio and everything imports as-is.

## Architecture

```
domain/   pure Kotlin, zero Android imports - unit-tested on the JVM
  model/      ISSF ground truth (IssfRules), SeriesSpec, TrainingScope, TimingConfig
  engine/     SessionPlanner (event+scope -> series list)
              ScheduleBuilder (series list -> deterministic CueSchedule)
              CueSchedule.collapseWindow (manual advance, pure)
  analysis/   SeriesAnalyzer (shots + windows -> SeriesAnalysis)
              FeedbackComputer (mode-aware verdict + metrics)
  detection/  OnsetDetector (DSP), Sensitivity mapping, Calibration
  stats/      Statistics (aggregates built from the same SeriesAnalysis)

app/
  data/       Room entities + DAOs, repositories, ScopeParam codec
  service/    SessionPlayer (schedule playback on the monotonic clock)
              ShotDetectionController (capture -> domain detector)
              TrainingSessionManager (owns a live session)
              SessionForegroundService (wake lock, Doze protection)
  audio/      Oboe engine (native) + Java fallback, cue tones
  ui/         Compose screens (home, scope picker, range, review,
              programs, history/stats, settings), MVVM-lite
```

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

**Why Oboe, not MediaPlayer/SoundPool.** MediaPlayer has decoder spin-up and
unbounded start latency; SoundPool gives no latency guarantees and re-mixes
through a slow path on many devices. The Oboe output stream is opened once in
low-latency/exclusive mode and cue tones are pre-synthesized PCM mixed in from
the next callback — triggering a tone is one atomic store. Capture uses an
Oboe input stream with the `Unprocessed` preset so AGC/noise suppression does
not mangle muzzle-blast transients. If the native library is unavailable the
app falls back to `AudioTrack`/`AudioRecord` low-latency mode
(`JavaAudioEngine`) so emulators still work; the fallback is honest — it never
pretends to Oboe's latency.

**Bluetooth.** Bluetooth audio adds 100–300 ms of variable sink latency. The
app detects a Bluetooth audio route, shows a persistent "trust the screen"
warning, and can fire audio early (`audioLeadMs`) — but the schedule and the
visual boundaries never move (asserted in `TimingAccuracyTest`).

**Manual start.** Every series parks in an `ARMED` state until the shooter taps
START — you are rarely standing ready the instant a drill is selected. The
timeline parks at the `SeriesStart` cue and the armed dwell is absorbed into
`pausedTotalMs` (the same mechanism as the post-series review park), so arming
can never shift a window boundary.

## Feedback metric definitions

All computed in `SeriesAnalyzer`/`FeedbackComputer` from the **corrected**
shot set, and re-used verbatim by the statistics layer (asserted in tests).

| Metric | Definition |
|---|---|
| First-shot reaction | first shot time − first window-open instant; undefined (never shown) if the first shot precedes the open |
| Split | delta between consecutive shots, sorted by time |
| Split consistency | population σ of splits; **only for a complete series** (detected = expected), otherwise withheld — no rhythm from partial data |
| In-window | open ≤ shot ≤ close; a shot exactly at close counts, 1 ms later is late |
| Time margin | close − last in-window shot (single-window series) |
| Total time used | last shot − first open (pace metric for STP 150 s and Precision) |
| Duel per-exposure reaction | shot − that exposure's open, per exposure; spread = max − min across the 5 |
| Dry-fire release time | the single shot's reaction; session consistency = σ of release times across reps |
| OT | shot − its exposure's close, for any shot after the close; a miss, but still a fired shot |

**OT (over time).** Shots stay registered for **1 s after the window closes**
(`TimingConfig.afterWindowMs`). Everything in that tail is a real shot the
shooter fired — counted in the series, flagged late, and displayed as **OT**,
which is a miss under ISSF rules. There is deliberately only one post-close
boundary: an onset is either in the window or OT.

**Cue-tone blanking.** The phone's own open/close tones (and haptic buzz) fire
exactly at the window boundaries and the microphone hears them as onsets. Since
they fire at scheduled instants, detection is blanked for 150 ms after each
open and 180 ms after each close (`CueToneBlanking`, applied only when audio or
haptic cues are enabled; raw data stays unfiltered for audit). The close tone
and buzz are both kept to 120 ms specifically so this blank stays short, since
it overlaps the start of the OT zone. Residual limitation, stated honestly: an
OT shot within ~180 ms of the close overlaps the cue acoustically and cannot be
separated by an energy detector — add it manually in review, or switch audio
and haptic cues off (under hearing protection the tones are inaudible anyway,
and the screen is the designed primary channel).

## Training scope parameterization

`TrainingScope` is a sealed type: `FullMatch`, `SingleStage(stage)`,
`IsolatedSeries(kind, reps)`, `Custom(windowMs, expectedShots, reps)`,
`DryFire(windowMs, reps)`. `SessionPlanner.plan(event, scope)` expands it to an
ordered `List<SeriesSpec>`; `ScheduleBuilder` turns that into the cue timeline.
A program block is just an encoded `(event, scope)` pair (`ScopeParam` codec,
also used in nav routes), so a saved program is an ordered list of scoped
blocks and a program run is one concatenated schedule.

## Acoustic detection: how it works and where it lies

Pipeline (all in `domain/detection`, unit-tested with synthetic waveforms):
first-order high-pass at 300 Hz (kills rumble/handling noise) → 5 ms RMS
frames → rising-edge crossing of an adaptive threshold → refractory period
(default **300 ms** live, 100 ms dry) so blast + echo + impact count once.

**Why 300 ms** (learned the hard way on a 25 m range): the loudest thing after
the muzzle blast is the bullet *hitting the target*, heard back at the firing
line after the flight time plus the sound's return trip —

| | .22 LR (~330 m/s) | centre fire |
|---|---|---|
| flight 25 m | ~76 ms | ~70–93 ms |
| sound back 25 m | ~73 ms | ~73 ms |
| **total** | **~149 ms** | **~145–166 ms** |

The original 150 ms default sat exactly on that boundary, so the impact report
escaped suppression about half the time and almost every shot registered twice
~0.15 s apart. 300 ms clears it with 2× margin while leaving ~3× headroom
under the tightest genuine ISSF split (RFPM 4 s ⇒ ~0.8–0.9 s). Trade-off: two
real shots closer than 300 ms merge into one — not achievable with a pistol in
these events. Regression-tested in `DetectionTest`. The threshold is
`max(calibrated ambient floor, slow EMA of current ambient) × multiplier`,
where the multiplier comes from the sensitivity slider — higher sensitivity,
lower multiplier, more false positives. Onset timestamps are frame-start
resolution (±5 ms), an order of magnitude inside the ISSF 0.1 s budget.

Known limitations, stated in the UI as well:

- The mic cannot tell your shots from the next lane. On a busy range expect
  surplus detections — the correction timeline is a first-class step, not an
  apology.
- Reverberant indoor ranges can defeat the refractory period on hard echoes;
  raise it in Settings (60–400 ms) and re-calibrate in the actual room.
- **Dry-fire trade-off:** a striker click can sit a few dB above room tone, so
  the dry-fire preset uses a dedicated, much lower threshold range and its own
  ambient calibration. At high sensitivity a cough is a detection; since a
  dry-fire series expects exactly one shot, extra onsets are flagged
  ("likely noise or bounce — pick the real one"), never averaged.
- A small constant capture latency (~10–30 ms device-dependent) biases all
  onsets equally; splits and spreads are unaffected, absolute reaction times
  carry that bias.

## Data and auditability

Every fired series stores: the scheduled per-exposure open/close instants
(`windowsPacked`), the raw detected onsets (immutable), the corrected shot set
(with per-shot provenance DETECTED/ADDED/ADJUSTED), manual-advance actual
elapsed time, and the cached verdict. Statistics are recomputed from the
corrected shots through the same analyzer that produced the on-the-spot
feedback — one code path, no drift by construction.

## Tests

- `./gradlew :domain:test` — 57 JVM tests: golden schedules (reviewed files
  under `domain/src/test/resources/golden/`), duel off-by-one guard, scope
  isolation, manual advance, analyzer boundary cases (shot at close vs +1 ms),
  feedback verdicts, no-fabricated-averages rules, dry-fire single-shot
  invariants, detector sensitivity direction/calibration/refractory on
  synthetic waveforms, stats consistency.
- `./gradlew :app:connectedDebugAndroidTest` — on-device ±50 ms window
  accuracy and the Bluetooth-lead-does-not-move-boundaries assertion.
- `docs/DEVICE_TEST_PLAN.md` — the lab matrix (caliber × environment ×
  adjacent lane), interruption checklist, and localization render pass.

## Deferred (deliberately out of this version)

Scoring/group analysis, CSV export, cloud/accounts/networking, driving a
second device as a downrange EST light, on-screen turning-target graphics,
per-block detector switching in mixed programs.
