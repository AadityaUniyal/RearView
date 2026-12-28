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

| Run | Recall (buses giving their trip / not) | Precision | Timing error, median / p90 of size | Wait, all hours: detected vs true | Wait per stop and hour, median error |
| --- | --- | --- | --- | --- | --- |
| Clean | 100% (100% / none) | 100% | 5 s / 9 s (all early) | 240 s vs 240 s (0%) | 0.0% |
| Messy, seed 1 | 95.9% (96.4% / 92.5%) | 99.996% | 13 s / 35 s | 293 s vs 261 s (+12%) | 1.2% |
| Messy, seed 2 | 96.0% (96.4% / 92.9%) | 99.992% | 13 s / 35 s | 291 s vs 262 s (+11%) | 1.4% |
| Messy, seed 3 | 95.9% (96.3% / 92.7%) | 100% | 13 s / 35 s | 295 s vs 260 s (+13%) | 1.3% |
| Messy, clocks right | 96.0% (96.4% / 92.8%) | 100% | 5 s / 10 s | 292 s vs 261 s (+12%) | 0.3% |
| Messy, polled every 30 s | 91.2% (91.4% / 89.9%) | 99.992% | 16 s / 38 s | 369 s vs 261 s (+41%) | 1.3% |

A detected arrival is matched to the nearest true arrival of the same bus at the same stop of the same pattern,
within ten minutes, each true arrival used once. Matching by bus rather than by trip id counts a bus without a
trip id that was placed on a neighbouring trip of its route as found, since its arrival times are right; how often
the placed trip is the very one is given below. Every run can be repeated with the commands above (`--seed`,
`--poll-seconds`).

### What the numbers say

- **Detected arrivals are real.** Precision is 100%, or one or two arrivals short of it in about 25,000: the
  timetable check stops a bus being matched to a stop across the road on its way back, and buses without a trip
  id are only placed where one route fits clearly.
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

  This split was measured before buses without a trip id were matched.

  - Buses that never give their trip id could not be tied to a route, so none of their arrivals were seen. At 15%
    of buses this was the whole of the +22% between the ends: every missed arrival of a bus that gave its trip was
    at a first or last stop. They are now placed on the timetable; see below.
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
- **Buses without a trip id are placed on the timetable.** The stops a bus passes, and when, are matched to the
  trip that explains at least three of them in order and on time (see ARCHITECTURE.md). Same code and seeds, before
  and after:

  | Run | Their arrivals found | On the very trip | Wait, all stops | Wait per stop and hour, median error |
  | --- | --- | --- | --- | --- |
  | Seed 1 | 0% → 92.5% | 94.4% | +34.8% → +12.2% | 19.2% → 1.2% |
  | Seed 2 | 0% → 92.9% | 95.1% | +33.3% → +11.1% | 21.5% → 1.4% |
  | Seed 3 | 0% → 92.7% | 96.1% | +37.5% → +13.3% | 20.8% → 1.3% |
  | Seed 1, polled every 30 s | 0% → 89.9% | 94.8% | +60.3% → +41.5% | 20.1% → 1.3% |

  What is left, about +12% at 10 s, is what a one-off run with every bus giving its trip measured before (+12%):
  the first and last stops of trips. Their timing error is 16 to 18 s median with clock skew and 5 s without, as
  for other buses. Of their 217 missed arrivals on seed 1, 111 are first stops, 82 last stops and 24 in between.
  About 5% of their found arrivals are on a neighbouring trip of the right route, a bus late enough to be closer
  to the next trip's timetable; their times, and so the headways, are unchanged.

  This is a favourable test. The synthetic city's routes cross only near its centre, so a bus is rarely seen at
  stops two routes share; real Indian routes share long stretches of road, where the matcher refuses to choose
  and leaves the bus out, so it will find fewer there. Simulated trips start 2 minutes early or late as one standard
  deviation (never more than 1 minute early) and each leg runs 15% fast or slow, well inside the matcher's 10
  minutes early and 30 late; a bus outside that is left out. Both make real
  recall lower but should not make wrong arrivals, which is the trade the matcher is built for.
- **One hour at one stop is less noisy now.** The median error per stop and hour fell from about 20% to about
  1%, because most of it was hours missing the buses that gave no trip. The worst tenth of hours are still off by
  17% to 20% at 10 s. The figures meant for commuters combine many hours (for example four weeks of Mondays at 8),
  where the error is the pooled figure above.

### What would reduce it

Filling stops passed between pings and placing buses that give no trip on the timetable are both measured above.
What is left, to be measured with the same check:

1. **First and last stops.** Nobody boards a bus at its last stop, so its wait figure means little and could be
   left out, as GTFS's `pickup_type` allows a feed to say. The first stop matters, as people board there; how to
   detect it should wait for Phase 10's look at what a real feed reports at terminals, since the simulator's
   behaviour there is an assumption.
2. **Route shapes.** Interpolation and trip matching both work from stops alone. A feed's `shapes.txt`, where it
   has one, would place pings on the real road.

A feed's health report shows the share of its pings that name a trip (Phase 1). Where that share is low, the
waits rest on the trip matcher, and on a real feed its recall is not yet measured.
