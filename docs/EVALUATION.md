# Evaluation

What RearView's numbers are worth, measured. Each section says what was measured, on what, and how to repeat
it. Storage benchmarks (Sediment against RocksDB and Postgres) are added in Phase 9.

## Arrival detection and wait figures, on simulated feeds

**What this is and is not.** These figures come from the simulator, not from a real city. The simulator knows
when each bus truly reached each stop, which no real feed does, so it is the only place the error can be
measured exactly. Its fault rates were chosen for testing, not measured on any feed (see [DATA.md](DATA.md)). The
numbers show how the method behaves and which faults matter; a real feed's error will differ, and Phase 10 checks
arrivals by hand against a real replayed trip.

**How it was run.** A simulated day, 05:00 to 23:00, of 6 routes with 16 stops each and a bus every 8 minutes
each way (1,620 trips, 25,920 true arrivals). The feed is polled every 10 seconds and every snapshot goes through
the same ingest, storage, arrival detection and hourly summaries as a live feed. Each detected arrival is matched
to the true arrival of the same trip at the same stop. Each hour's average wait at each stop is compared with the
average wait computed, by the same code, from the true arrivals.

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="check-arrivals"              # messy feed, seed 1
mvn -q -pl rearview-server exec:java -Dexec.args="check-arrivals --clean"      # no faults
mvn -q -pl rearview-server exec:java -Dexec.args="check-arrivals --no-skew"    # messy, clocks right
```

The messy feed loses 10% of reports, lists 2% of vehicles twice, has 15% of buses that never give their trip,
1% of reports without a GPS fix, and vehicle clocks off by 20 s (one standard deviation). Pings come every
10 ± 3 s.

| Run | Recall (of buses giving their trip) | Precision | Timing error, median / p90 of size | Wait, all hours: detected vs true |
| --- | --- | --- | --- | --- |
| Clean | 100% | 100% | 5 s / 9 s (all early) | 240 s vs 240 s (0%) |
| Messy, seed 1 | 85.5% (96.4%) | 100% | 13 s / 35 s | 352 s vs 261 s (+35%) |
| Messy, seed 2 | 85.9% (96.4%) | 100% | 13 s / 35 s | 349 s vs 262 s (+33%) |
| Messy, seed 3 | 86.0% (96.3%) | 100% | 13 s / 35 s | 358 s vs 260 s (+38%) |
| Messy, clocks right | 85.5% (96.4%) | 100% | 5 s / 10 s | 351 s vs 261 s (+35%) |
| Messy, every bus gives its trip | 96.3% | 100% | 13 s / 35 s | 292 s vs 261 s (+12%) |
| Messy, polled every 30 s | 81.1% (91.4%) | 100% | 15 s / 38 s | 418 s vs 261 s (+60%) |

The "every bus gives its trip" run was a one-off with the trip fault set to zero, made to separate the causes
below, and was run before stops were filled in between pings (which changes little at 10 s, see below). The others
can be repeated with the commands above (`--seed`, `--poll-seconds`).

### What the numbers say

- **Every detected arrival is real.** Precision is 100% in every run: the timetable check stops a bus being
  matched to a stop across the road on its way back.
- **Timing is good enough for headways.** On a clean feed every arrival is about 5 s early, because the first
  ping inside the 50 m radius comes on the approach. A shift shared by every bus cancels out of headways, which is
  why the clean wait is exact. Vehicle clock error is the larger part of the messy feed's timing error (13 s
  against 5 s without it), and it barely moves the wait figures.
- **Missed buses are what matters, and they make waits look longer.** A missed arrival joins two headways into
  one, and the average wait weighs each headway by its square, so a few misses raise it a lot. Split by where the
  stop is on the trip (seed 1, 10 s polling):

  | Stops | Wait, all hours: detected vs true |
  | --- | --- |
  | Between a trip's first and last stop | 318 s vs 261 s (+22%) |
  | First stop of a trip | 367 s vs 258 s (+43%) |
  | Last stop of a trip | 812 s vs 264 s (+208%) |

  - Buses that never give their trip id cannot be tied to a route, so none of their arrivals are seen. At 15% of
    buses this is the whole of the +22% between the ends: every missed arrival of a bus that gave its trip was at
    a first or last stop.
  - The first and last stops of trips are missed often. In the simulator a bus appears at its first stop only as
    it leaves and is gone the moment it reaches its last, so a ping inside the radius is down to luck. Whether
    real feeds behave like this is not known yet; buses usually wait at terminals, and Phase 10's replayed trip
    will show what a real feed reports there.
- **Stops passed between pings are filled in.** Filling them barely matters at 10 s, where almost every stop in
  the middle of a trip has a ping inside its radius, and helps at 30 s (seed 1, same code with and without it):

  | Polling | Filled in | Their timing error, median / p90 | Recall of buses giving their trip | Wait, middle stops | Wait, all stops |
  | --- | --- | --- | --- | --- | --- |
  | 10 s, without | — | — | 96.3% | +22.1% | +34.9% |
  | 10 s, with | 14 | 15 s / 38 s | 96.4% | +22.0% | +34.8% |
  | 30 s, without | — | — | 90.2% | +25.1% | +62.7% |
  | 30 s, with | 270 | 17 s / 38 s | 91.4% | +22.4% | +60.3% |

  With clocks right their error is 11 s median, against 5 s for stops with a ping inside the radius: a bus that
  stopped there briefly is spread over the gap. This is a best case. Simulated buses run in straight lines at a
  steady speed between stops with no GPS error, which is exactly what interpolation assumes; real roads bend and
  real buses stop at signals, so real error will be larger. Using the route's shape from `shapes.txt`, where a
  feed has one, would do better than straight lines.
- **One hour at one stop is noisy.** The median error per stop and hour is about 20% on the messy feed. The figures
  meant for commuters combine many hours (for example four weeks of Mondays at 8), where the error is the pooled
  figure above.

### What would reduce it

Filling stops passed between pings was the first change tried; it is measured above and removes the misses in
the middle of trips. What is left, each to be measured with the same check:

1. **Tie trip-less pings to a trip.** A bus without a trip id still moves along one route at timetable-like times;
   matching its positions to the timetable would recover its arrivals. This is the +22% between the ends, and real
   feeds often have the route even when the trip is missing.
2. **First and last stops.** Nobody boards a bus at its last stop, so its wait figure means little and could be
   left out, as GTFS's `pickup_type` allows a feed to say. The first stop matters, as people board there; how to
   detect it should wait for Phase 10's look at what a real feed reports at terminals, since the simulator's
   behaviour there is an assumption.

Until then, a feed's health report shows the share of its pings that name a trip (Phase 1). Waits for a feed where
that share is low should be read as an upper bound.
