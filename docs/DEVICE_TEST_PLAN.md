# Device and lab test plan

The JVM unit tests in `:domain` cover everything deterministic. What remains
needs a physical device, a range, or both. This document is the checklist the
release gate runs through; each item states the procedure and the pass
criterion.

## 1. Timing accuracy (instrumented, `app/src/androidTest`)

`TimingAccuracyTest` asserts a real 4 s window stays within ±50 ms measured
against `elapsedRealtimeNanos()`. Run it three ways and record the three
results:

| Condition | Procedure |
|---|---|
| Cold start | Reboot the device, run the test first thing. |
| Thermal throttling | Run a 15-minute GPU benchmark until the device is hot, then run the test. |
| Background-resume | Start a 150 s STP series, background the app 30 s into the load phase, resume, complete the series; verify the abort/pause behavior and re-run the accuracy test after. |

Pass: every measured window within ±50 ms; a backgrounded open window aborts
loudly (never a silently short/long window).

## 2. Acoustic detection matrix (lab / range)

CI compares detectors on synthetic audio only (`DetectionBenchmarkTest`); real
accuracy has to be measured. For each cell of the
matrix fire (or click) 20 known shots and count:

- **precision** = detected true shots / all detections
- **recall** = detected true shots / 20
- **onset error** = |detected − video/EST reference|, median and p95

| Caliber | Environment | Adjacent lane |
|---|---|---|
| .22 LR | dry indoor / reverberant indoor / outdoor | absent / present |
| centre fire | dry indoor / reverberant indoor / outdoor | absent / present |
| dry-fire click | quiet room / noisy room | n/a |

Procedure per cell: calibrate ambient in the room first (Settings →
Calibrate), select the matching caliber preset, run an isolated-series scope,
save the series unedited, export nothing - read the raw vs corrected sets from
the DB with `adb shell "run-as com.proshottimer sqlite3 ..."`.

Pass targets (first version): recall ≥ 0.95 and precision ≥ 0.8 in "dry
indoor, no adjacent lane"; onset error median ≤ 20 ms. Reverberant/adjacent
cells are measured and documented, not gated - the correction UI is the
mitigation.

**Echo double-count check:** in the most reverberant room available, fire 5
shots with ≥ 400 ms spacing; the detector must report exactly 5 onsets
(refractory period absorbs the echoes). If it double-counts, raise the
refractory in Settings and re-measure.

**Target-impact check (25 m, the 2026-07 regression):** fire a 5-shot series on
a live 25 m range and confirm exactly **5** markers, not 10. The bullet striking
the target is heard back at the line ~150 ms after the shot; the 300 ms
refractory must absorb it. Record the actual marker count per series — this is
the acceptance criterion for the fix and can only be measured with live ammunition.

**OT check:** fire (or clap) a deliberate late shot ~0.5 s after the window
closes. It must appear as a red marker, be counted in the series, and show in
the OT metric row with its overtime. Repeat within ~0.15 s of the close with
audio cues ON (expected: masked by the close cue — documented limitation) and
with cues OFF (expected: detected).

**Waiting check:** on a busy range, wait at least 90 s before START, then fire one
series, and stay at least 2 minutes in the review before the next. Neither series
may show shots you did not fire.

**Adjacent lane check:** run "Calibrate with 5 shots", then fire a series while the
next lane shoots. Count its shots that are counted as yours, that are asked about,
and your own that are asked about.

**Timestamp check (new device):** film the screen and the pistol in one 240 fps
video, fire three single shots, and compare the time from green to muzzle flash
with the first-shot reaction shown. Pass: within 20 ms. A constant offset means the
device's audio timestamps are off.

**Headset check:** plug in or unplug a wired headset in the middle of a window. The
review must report lost sound, and shots after it must still be detected.

## 3. Degradation

- Deny RECORD_AUDIO on first launch → range mode must show "cues only" and the
  full session must still run and save (with manually added shots).
- Occupy the mic with another app (voice recorder) and start a session → same
  cues-only path, no crash.

## 4. Interruption matrix (manual, one pass per release)

Each row must either continue correctly or abort loudly - never silently
produce a wrong result.

| # | Interruption | When | Expected |
|---|---|---|---|
| 1 | Incoming call | mid-window | Series aborts with the "aborted" dialog; nothing saved for that series. |
| 2 | Notification heads-up | mid-window | Timing unaffected (visual field continues; ±50 ms budget holds). |
| 3 | Screen-lock attempt | mid-window | FLAG_KEEP_SCREEN_ON prevents timeout; manual power press aborts like backgrounding. |
| 4 | Bluetooth connect/disconnect | mid-series | Warning banner toggles; window boundaries unchanged (verify vs a stopwatch video). |
| 4b | Bluetooth headphones on or off, early sound set | mid-series | The next tone comes from the device in use. From the phone's speaker it is not early. |
| 5 | Low battery / Doze | 240 s Precision window | The lit screen keeps the timer exact; verify final duration. |
| 6 | Audio focus loss (other app plays) | mid-window | Same as call: abort loudly. |
| 7 | Background + resume | during rest | Session pauses; resume continues with correct remaining rest. |
| 7b | Background for 10 min, then resume | during rest | Still paused, with the saved series kept; or, if Android closed the app, it opens on Home and the saved series are in Progress. |
| 7c | Background, then resume | during rest | The microphone works again: the next series detects shots and shows none you did not fire. |
| 8 | Pause/Resume | any phase | Countdown freezes and resumes; subsequent windows still nominal length. |

## 5. Localization render check

Switch language to Polish (Settings → Język) and walk: scope picker for every
event, range mode (all phases - use a 3 s dry-fire rep), the review screen
with a count mismatch, Settings. No truncated or clipped strings at the
default font scale and at 1.3× font scale.

## 6. Look and reach

| Check | Pass |
|---|---|
| Phone on the bench, hearing protection on, eyes on the target | The change from red to green is noticed without looking at the phone, in a dim hall and in sunlight |
| Same, with tinted shooting glasses and with the colour-blind palette | As above |
| Review with the phone in one hand | Delete a shot, move one, answer an uncertain sound, undo and save with the thumb |
| Drag a shot on the timeline past its neighbour | It follows the finger; one Undo takes it back |
| TalkBack on Home, Review and Progress | Every control has a name; the timeline and charts are read as one sentence; a shot can be moved and deleted without dragging |
| Launcher icon, normal and themed | The rapid fire target is recognisable at its smallest size |

## 7. Voice, Bluetooth sound and export

| Check | Pass |
|---|---|
| Spoken commands on, in English and in Polish, phone in flight mode | "Load", "Attention" and "Unload" are heard in the app's language |
| A series with spoken commands, no shots fired, phone speaker at full volume | The review shows no shots |
| A phone without a Polish voice | Settings says so and offers to add one; ATTENTION is a tone |
| Bluetooth headphones: measure the delay three times | The results agree within 30 ms |
| With the measured delay, film the screen with an earpiece at the camera | Both tones start within 50 ms of the colour change |
| A series with a Bluetooth speaker next to the phone, no shots fired | The review shows no shots. If it does, the delay is set too long |
| Save as CSV, open in the spreadsheet you use | One column per value, one line per shot |
| Update over an installed version with sessions in it | All sessions are there; rest is 60 s, unless you had changed it |
