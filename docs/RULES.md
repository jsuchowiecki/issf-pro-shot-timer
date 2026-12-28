# ISSF rules and metrics

What the app takes from the rulebook, and how every number it shows is defined.
Which test covers which rule is in [TESTING.md](TESTING.md#rule-traceability).

## ISSF rules (2025 edition)

Timings follow the **ISSF Pistol Rules, Edition 2025** (in force from
1 January 2026). Settings → ISSF rules can switch back to the 2023 edition.

| Rule | 2025 | Where |
|---|---|---|
| Precision series (25m Pistol, CFP) | **240 s** (2023: 300 s) | 8.7.6.4 table |
| ATTENTION + 7 s red before the first green | every 25 m series | 8.7.6.3, 8.7.6.4, 8.7.6.5 |
| READY position (45°) | RFP, Duel, STP 20 s / 10 s; not STP 150 s or Precision | 8.7.2, 8.7.6.5 e |
| Sighting series | one before each RFP stage (8 s); one per stage of that stage's type for 25m Pistol / CFP; one 150 s before STP | 8.7.6.3 b, 8.7.6.4 a, 8.7.6.5 a |
| Rest before the next LOAD | **60 s** by default, adjustable in Settings → Timing; dry fire 10 s | 8.7.6.4, 8.7.6.5 |
| EST tolerance | green lasts series time + 0.1 s; Duel 3 s + 0.3 s | 8.7.6.4 i |

The range screen labels a sighting series and shows the 45° hint only where
the READY position applies. Sighting series are off by default (Settings →
ISSF rules) and are never counted in statistics. A shot that lands after the
nominal close but inside the EST tolerance is still marked OT, with "EST counts it"
beside it: a shot an electronic target would have taken, but late against the
nominal time.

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
