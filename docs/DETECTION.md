# Acoustic shot detection: how it works and where it lies

Two steps, both in `domain/detection`:

1. `OnsetDetector` listens to the stream: first-order high-pass at 300 Hz (kills
   rumble and mains hum), 5 ms RMS frames, and an onset wherever a frame is above
   the threshold **and** at least twice as loud as the 20 ms before it.
2. `ShotSelector` looks at a whole series: it removes the cue tones, folds echoes
   and target impacts into their shot (refractory period, default **300 ms** live,
   100 ms dry; a clearly louder sound takes over from a quiet one), and compares
   loudness. A sound 8 dB or more below the shooter's usual level is not counted;
   the review asks "yours, or another lane?".

The threshold is `max(calibrated floor, tracked floor) x multiplier`, capped so
that a clipped shot can always pass it. The multiplier comes from the sensitivity
slider. The tracked floor is the 25th percentile of the last 3 s, loud frames
included, so it follows a room that gets louder.

"Calibrate with 5 shots" in Settings sets the sensitivity from the shooter's own
shots and remembers their level. Audio is measured as it arrives, never recorded.

**Why 300 ms** (found on a real 25 m range): the loudest thing after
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
these events. Regression-tested in `DetectionTest`. Onset timestamps are
frame-start resolution (±5 ms).

**When a sound was made** comes from the audio system's own timestamps
(`CaptureClock`), not from counting samples, so clock drift and lost audio do not
move later shots. Audio lost during a series is reported in its review. A stream
that breaks (a headset is plugged in) is reopened.

**Cue-tone blanking.** The phone's own open/close tones (and haptic buzz) fire
exactly at the window boundaries and the microphone hears them as onsets. Since
they fire at scheduled instants, sounds that start within 230 ms after each open
and 180 ms after each close are set aside (`CueToneBlanking`, applied only when
audio or haptic cues are enabled; the raw data keeps them for audit). They are
removed before anything else is decided, so a tone cannot hide the shot after
it. Residual limitation: an OT shot within ~180 ms of the close overlaps the cue
acoustically. Add it manually in review, or switch audio and haptic cues off
(under hearing protection the tones are inaudible anyway, and the screen is the
designed primary channel).

**Measuring it.** `DetectionBenchmarkTest` runs 19 labelled scenarios and fails if
any has lower recall or precision than the recorded baseline, which is the
detector this one replaced (`domain/src/test/resources/benchmark/baseline.txt`).
Results land in `domain/build/reports/detection-benchmark.txt`. The audio is
synthetic: it compares detectors on equal terms, it does not predict accuracy on
a real range.

`RealRecordingsTest` does the same on real 9 mm and .38 shots, recorded outdoors on
phones and other devices ([Gunshot/Gunfire Audio Dataset](https://zenodo.org/records/7004819),
Kabealo and Wyatt, CC BY 4.0). It is skipped unless `-Dbenchmark.recordings` points at a
downloaded copy. It has no .22 LR and no indoor range.

Known limitations, stated in the UI as well:

- Loudness is the only thing that separates your shots from the next lane. A
  neighbour who is as loud at the phone as you are will be counted, so keep the
  phone close to your own pistol and check the review.
- Hard echoes later than the refractory period can still count twice; raise it in
  Settings.
- **Dry-fire trade-off:** a striker click can sit a few dB above room tone, so
  the dry-fire preset uses a dedicated, much lower threshold range and its own
  ambient calibration. At high sensitivity a cough is a detection; since a
  dry-fire series expects exactly one shot, extra onsets are flagged
  ("likely noise or bounce — pick the real one"), never averaged.
- Devices without usable audio timestamps fall back to counting samples from the
  start of capture, which leaves a small constant bias in reaction times.
