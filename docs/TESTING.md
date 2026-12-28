# Test strategy

The question behind every test here: could the app tell a shooter something wrong without
anyone noticing? A crash is annoying. A window that is 200 ms short, or a neighbour's shot
counted as yours, is worse, because it looks like a result.

## Levels

| Level | Where | What belongs there |
|---|---|---|
| Domain, JVM | `domain/src/test` | Rules, schedules, analysis, statistics, detection. Anything that can be decided without a device |
| Golden files | `ScheduleGoldenTest`, `resources/golden` | The full timeline of each course of fire, as text a person can check against the rulebook |
| Benchmark | `DetectionBenchmarkTest` | Precision, recall and onset error on 19 synthetic scenarios, compared with a recorded baseline |
| App, JVM | `app/src/test` | Tone synthesis, colour contrast, parsing of typed numbers |
| Instrumented | `app/src/androidTest` | Room and its migrations, the player on a real clock, detection with a simulated microphone, Compose screens |
| By hand | [DEVICE_TEST_PLAN.md](DEVICE_TEST_PLAN.md) | Live fire, calls, Bluetooth, sunlight, audio timestamps of a new phone |

## Risks

| Risk | What guards against it |
|---|---|
| A window is longer or shorter than it says | One schedule computed in advance, monotonic clock, `TimingAccuracyTest` (±50 ms on a device) |
| Bluetooth sound delay moves the window | Tones are sent early, boundaries never move: `SessionCuesTest`, `TimingAccuracyTest` |
| Sounds from before START count as shots | `SessionClockTest`, `ShotDetectionControllerTest` |
| Echo, target impact or the phone's own tone counts as a shot | `ShotSelectorTest`, `DetectionTest`, `CueToneBlankingTest`, benchmark |
| A detector change helps one range and harms another | Benchmark: no scenario may fall below its baseline |
| Audio is lost and a shot with it | Reported in the review: `ShotDetectionControllerTest` |
| Averages are made up from incomplete series | `SeriesAnalyzerTest`, `FeedbackTest`, `StatisticsTest` |
| The screen and the statistics disagree | Both use the same analysis: `FeedbackTest`, `StatisticsTest` |
| An update loses or changes history | `Migration1To3Test` to `Migration5To6Test`, with Room's schema check; schemas from version 6 on in `app/schemas` |
| A correction overwrites what was detected | Raw rows are never changed: `Migration4To5Test` |
| A stray tap ends or loses a series | `RangeFieldTest`, `ReviewSheetTest`, `AfterReviewGuardTest`, `NavigationTest` |
| Android recreates the screen or kills the app mid-session | Corrections and choices are kept, a cut-off session ends with its last series: `ReviewSheetTest`, `NavigationTest`, `InterruptedSessionTest` |
| A session goes on after its screen is gone | `StopDuringStartTest`, `NavigationTest` |

## Rule traceability

Rule numbers are from the ISSF Pistol Rules, Edition 2025. Test names are shortened.

| Rule | Requirement | Test |
|---|---|---|
| 8.7.6.4 | Precision series last 240 s | `TrainingScopeTest`: SP precision stage yields 6 x 240s; golden `precision_series_240s` |
| 2023 edition | Precision series last 300 s | `ScheduleStructureTest`: the 2023 ruleset keeps the five-minute series; golden `precision_series_300s_rules_2023` |
| 8.7.6.3 to 8.7.6.5 | ATTENTION and 7 s of red before the first green | `ScheduleStructureTest`: STP and precision series start with ATTENTION; golden files |
| 8.7.6.3 | Rapid fire stage is 8, 8, 6, 6, 4, 4 s | `ScheduleStructureTest`: rfpm stage order; golden `rfpm_full_stage` |
| 8.7.6.4 | Duel: five times 3 s of green after 7 s of red | `ScheduleStructureTest`: exactly 5 exposures; golden `duel_series` |
| 8.7.6.5 | Standard pistol: four series each of 150, 20, 10 s | `TrainingScopeTest`: full STP match |
| 8.7.2 | READY position only where it applies | `ScheduleStructureTest`: only 20s and 10s need READY; precision without READY |
| 8.7.6.3 b, 8.7.6.4 a, 8.7.6.5 a | Sighting series per event | `ScheduleStructureTest`: the five sighting tests; golden `sp_full_match_with_sighting` |
| 8.7.6.4 i | Tolerance of electronic targets | `FeedbackTest`: EST green extension at 100 and 101 ms, duel at 300 and 301 ms |
| App's own | A shot exactly at the close is in time, 1 ms later is not | `SeriesAnalyzerTest`: a shot exactly at close |

## Golden files and baselines

Both are recorded only on purpose, and the diff is reviewed like code:

```bash
./gradlew :domain:test -Dgolden.record=true      # after an intended schedule change
./gradlew :domain:test -Dbenchmark.record=true   # after an intended new baseline
```

A golden file that changes without a rule behind it is a bug, not a file to record again.

## Continuous integration

Each pull request, and each push to `main`, runs two jobs: JVM tests with the coverage gate,
lint and the build; and the instrumented tests on an API 34 emulator. `TimingAccuracyTest`
is left out there, because a shared runner's emulator says nothing about a phone's timing.

Tests that involve time compute their instants from the schedule instead of sleeping towards
them, so that a slow machine does not look like a slow app.

## Measured so far

| What | Result | When and where |
|---|---|---|
| 4 s window, phone idle | 3993 to 4003 ms in 10 runs | 7 December 2026, Pixel 7a, Android 17 |
| 4 s window, all cores busy | 3996 to 4002 ms in 10 runs | same |
| Database upgrade with real history (v3 to v4) | 23 sessions, 47 series and 685 shots, none lost | same |
| Real 9 mm and .38 recordings from phones, outdoors | 97% of 256 shots, median error 5 ms | 24 December 2026, [public dataset](https://zenodo.org/records/7004819) |
| The same from other recording devices | 72% of 328 shots; most misses on very quiet microphones | same |

The phone recordings were also used to set one threshold, so their figure is slightly
flattering.

## Known gaps

- **.22 LR and indoor ranges** have only been measured on synthetic audio. No open recordings
  were found. This is the biggest gap, since most of these events are shot with .22 LR.
- **A neighbour as loud as you** at the phone is counted as you. Loudness is the only clue.
- **Audio timestamps** differ between phones. A constant offset would shift every reaction time
  without an error, so a new phone needs the timestamp check in the device test plan.
- **Calls, Bluetooth and Doze** in the middle of a series are checked by hand only.
- **The real recordings test** is skipped by default, because the dataset is too big to keep here.
