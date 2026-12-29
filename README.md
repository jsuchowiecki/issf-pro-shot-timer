# ISSF 25m Pistol Timer

[![CI](https://github.com/jsuchowiecki/issf-pro-shot-timer/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/jsuchowiecki/issf-pro-shot-timer/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin 2.0](https://img.shields.io/badge/Kotlin-2.0-7F52FF)

An Android training timer for the ISSF 25 m pistol events. It runs the course of fire,
shows the red and green lights full screen, hears your shots through the microphone,
and tells you your first-shot reaction, your splits and what was over time.
It works offline, records no audio, and speaks English and Polish.

![Home, ATTENTION, FIRE, review, progress and drill selection](docs/screenshots/overview.png)

<sub>The sessions in the pictures are made up.</sub>

## What it does

- **Events:** 25m Rapid Fire, Standard, Centre Fire and Sport Pistol under the 2025 ISSF
  rules, with a switch back to 2023. Whole matches, single stages, single series, custom times.
- **Dry fire:** single-shot release training that listens for the striker's click.
- **Shot detection:** tells your shots from echoes, target impacts and quieter lanes by
  loudness, and asks when it is not sure.
- **Review:** every detected shot can be moved, deleted or added. The raw detections are kept.
- **Progress:** charts per drill, saved programs, and CSV export.
- **Range use:** hold-to-confirm buttons, a colour-blind palette, spoken commands, and tones
  sent early for Bluetooth headphones.

## Why it may interest you as an engineer

A timer that is wrong by a tenth of a second, quietly, is worse than none. The project is
built around being able to show that it isn't:

- **The rules and the timing are pure.** The whole session is computed before the first cue,
  so the same input always gives the same schedule. Reviewed [golden files](domain/src/test/resources/golden)
  pin every course of fire.
- **Detection is measured, not tuned by ear.** A [benchmark](docs/DETECTION.md) runs 19 labelled scenarios and fails
  the build if any gets worse than the recorded baseline.
- **It fails loudly.** A series interrupted in an open window is aborted, not saved. Lost audio
  is reported in the review. An incomplete series gets no rhythm figures.
- **Data survives updates.** Every database upgrade since the first version has a migration test.
- **The limits are written down**, in [TESTING.md](docs/TESTING.md#known-gaps) and in the app itself.

| Check | Size | Runs |
|---|---|---|
| JVM tests of `:domain` | 127 tests, 96% line coverage, gate at 90% | every pull request |
| JVM tests of `:app` | 10 tests (tones, contrast, input) | every pull request |
| Instrumented tests | 65 tests (database, session, detection, UI) | every pull request, on an emulator |
| Android lint | warnings are errors | every pull request |
| Range and device tests | [checklist](docs/DEVICE_TEST_PLAN.md) | by hand, before a release |

## Architecture

```mermaid
flowchart LR
    subgraph domain[":domain, pure Kotlin"]
        Planner[SessionPlanner] --> Builder[ScheduleBuilder] --> Schedule[(CueSchedule)]
        Detector[OnsetDetector] --> Selector[ShotSelector] --> Analyzer[SeriesAnalyzer]
        Analyzer --> Feedback[FeedbackComputer]
        Analyzer --> Stats[Statistics]
    end
    subgraph app[":app, Android"]
        Player[SessionPlayer]
        Mic[Oboe or AudioRecord] --> Capture[ShotDetectionController]
        UI[Compose screens]
        DB[(Room)]
    end
    Schedule --> Player --> UI
    Capture --> Detector
    Feedback --> UI
    UI -->|corrected shots| DB
    DB --> Stats
```

`:domain` has no Android dependency, so an Android import there does not compile. Only
`SessionPlayer` touches a clock, and only the monotonic one.

| Document | About |
|---|---|
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modules, and why things are the way they are |
| [RULES.md](docs/RULES.md) | ISSF rules used, and the definition of every metric |
| [DETECTION.md](docs/DETECTION.md) | How shots are heard, how that is measured, where it goes wrong |
| [TESTING.md](docs/TESTING.md) | Test strategy, risks, rule-to-test traceability, known gaps |
| [RELEASE.md](docs/RELEASE.md) | Signing and building a release for Google Play |
| [DEVICE_TEST_PLAN.md](docs/DEVICE_TEST_PLAN.md) | What needs a phone, a range, or both |

**Built with:** Kotlin, Jetpack Compose, Room, coroutines, Oboe (C++), JUnit 5, Compose UI
tests, Kover, GitHub Actions.

## Build and test

You need JDK 17 and the Android SDK. The NDK and CMake install themselves on the first build.

```bash
./gradlew :app:installDebug                      # put the app on a connected phone
./gradlew :domain:test :app:testDebugUnitTest    # JVM tests, no device
./gradlew :domain:koverHtmlReport                # coverage report
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest         # needs a phone or an emulator
```

Minimum Android 8.0 (API 26), target API 36.

## Not included

Scoring and group analysis, accounts and cloud sync, a second phone as a downrange light,
and separate detector settings for each block of a mixed program.

## How it was made

Developed with [Claude Code](https://claude.com/claude-code); the commits it wrote are marked.

## License

[MIT](LICENSE). The Sofia Sans typeface is under the
[SIL Open Font License](app/src/main/assets/licenses/SofiaSans-OFL.txt).

An independent project, not affiliated with or endorsed by the ISSF. For competition, the
official rulebook decides.
