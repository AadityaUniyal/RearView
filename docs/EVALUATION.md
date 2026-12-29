# Evaluation

What RearView's numbers are worth, measured. Each section says what was measured, on what, and how to repeat
it: first how accurate the arrivals and waits are, then how Sediment stores the pings compared with RocksDB and
Postgres.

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

## Storage: Sediment against RocksDB and Postgres

**What this is and is not.** One recorded feed of a simulated city, replayed into each store through the same
ingest code RearView runs. Every store was measured once per machine, except crash recovery, which was run three
times; run-to-run spread was not measured, so differences of a few percent mean nothing. Compare stores on the
same machine only: the two machines below differ by more than the stores do.

**The workload.** 300 routes and 5,528 buses from 07:00 to 09:00 on a Monday, polled every 10 s: 720 snapshots,
2,600,474 pings, 94.3 MB of recordings. That is 361 pings a second at the feed's own pace. Each store starts
empty, writes one batch per snapshot, then answers 2,000 random one-hour bus tracks and 2,000 random 15-minute
route windows (seed 1). Each store returned the same pings for the same queries: 473,756 for the tracks and
1,857,933 for the routes. Every store is equally durable: a write is in the store's log when it returns but not
forced to disk. This is how RearView runs Sediment (`SyncMode.NONE`), RocksDB's default for writes, and
Postgres with `synchronous_commit = off`. RocksDB is otherwise as it comes: its default 64 MB write buffer and
LZ4 block compression, both checked on rocksdbjni 11.14.0. Postgres keeps one row per ping, keyed by feed,
vehicle and time, with an index on route and time.

```bash
mvn -q -pl rearview-bench exec:java -Dexec.args="compare --dir /tmp/bench"                # all three stores
mvn -q -pl rearview-bench exec:java -Dexec.args="compare --dir /tmp/bench100 --stores sediment,rocksdb --speed 100"
mvn -q -pl rearview-bench exec:java -Dexec.args="recovery --dir /tmp/recovery"
mvn -q -pl rearview-bench compile exec:exec@jmh -Djmh.args="HotPaths"                  # or EngineOps
```

Postgres reads its JDBC URL from `REARVIEW_BENCH_POSTGRES_URL` and must not be given a password in it. The
`Benchmark` workflow runs the first and third commands on a GitHub runner with a Postgres service beside it.

**The machines.**

| Machine | CPU | Memory | Disk | System | Java |
| --- | --- | --- | --- | --- | --- |
| GitHub runner (`ubuntu-latest`) | AMD EPYC 9V45, 4 vCPUs | 15 GiB | 145 GB root volume | Ubuntu; Postgres 18 in a container on the same runner | Temurin 17.0.21.1 |
| Laptop | Intel Core i7-13620H, 10 cores, 16 threads | 16 GB | KIOXIA KBG50ZNV1T02 NVMe SSD | Windows 11 | 17.0.20 |

Postgres is not installed on the laptop, so the three-way comparison is the runner's
([run 52459939705](https://github.com/AadityaUniyal/RearView/actions/runs/52459939705)).

### Results

Latencies are in microseconds: a write is one snapshot of about 3,600 pings, each stored under its bus key and
its route key.

**All three stores, as fast as each takes it, on the GitHub runner:**

| Store | Pings/s | Write p50 / p99 | Bus track p50 / p99 | Route window p50 / p99 | On disk |
| --- | ---: | ---: | ---: | ---: | ---: |
| Sediment | 192,971 | 6,062 / 149,086 | 300 / 882 | 4,318 / 8,364 | 189.4 MB |
| RocksDB | 327,020 | 7,542 / 11,345 | 80 / 164 | 2,387 / 3,182 | 84.5 MB |
| Postgres | 80,321 | 39,689 / 97,365 | 859 / 19,769 | 2,853 / 32,654 | 546.8 MB |

**Sediment and RocksDB on the laptop, as fast as each takes it, and paced at 100 times the feed's speed:**

| Store | Speed | Pings/s | Write p50 / p99 | Bus track p50 / p99 | Route window p50 / p99 | On disk |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Sediment | fastest | 73,009 | 15,427 / 391,118 | 1,077 / 4,750 | 14,434 / 49,204 | 189.4 MB |
| RocksDB | fastest | 115,971 | 21,890 / 34,546 | 265 / 1,248 | 6,534 / 12,581 | 81.0 MB |
| Sediment | 100× | 36,137 | 18,783 / 55,071 | 1,109 / 2,904 | 15,246 / 28,306 | 189.5 MB |
| RocksDB | 100× | 36,140 | 26,847 / 49,906 | 256 / 1,555 | 6,414 / 18,349 | 81.0 MB |

Both kept up at 100×. The 1× and 10× runs were not made. A store that keeps up at 100×, and at full speed writes
200 times faster than the feed, keeps up at 1×; the paced runs would take 2 hours (1×) and 12 minutes (10×) a
store.

Sediment's own counters after the laptop runs:

| Speed | Write amplification | Flushes / compactions | Writes that waited for a flush | Time writes were held back |
| --- | ---: | ---: | ---: | ---: |
| fastest | 6.89 | 118 / 139 | 72 | 9.6 s of 35.6 s |
| 100× | 8.06 | 118 / 145 | 0 | 0 |

Write amplification is bytes written to disk (log, flushes and compactions) per byte handed to the engine. The
bench does not read RocksDB's equivalent, so the two are not compared here.

**Crash recovery.** A child process writes 300 polls of 1,000 buses (300,000 pings) and is killed with no close
or sync; the store is then opened again and every bus's track read back. Three kills per row:

| Store | Memtable | Log to replay | Reopen, median / slowest (runner) | Reopen, median / slowest (laptop) | Pings lost |
| --- | --- | ---: | ---: | ---: | ---: |
| Sediment | 4 MB, as RearView runs it | at most 2.3 MB | 31 / 47 ms | 209 / 347 ms | 0 |
| Sediment | 64 MB | 26.1 MB | 526 / 552 ms | 1,169 / 1,231 ms | 0 |
| RocksDB | 64 MB, its default | 26.1 MB | 532 / 626 ms | 1,241 / 1,503 ms | 0 |

This is a killed process, not a power cut. Data a store has handed to the operating system survives a killed
process, so these runs test that the log replays correctly and how long that takes. They do not test what an
unsynced log loses when the machine itself goes down; with `SyncMode.NONE` that can be the last writes since the
last sync, always as a prefix of the writes in order.

**The engine's pieces (JMH, laptop).** Two forks, each with 3 warm-up and 5 measured iterations (2 s each for
the pieces, 5 s for whole operations); ± is JMH's 99.9% interval. Keys come from a shuffled list of 50,000 pings, so caches see a realistic spread of keys rather than
one key again and again.

| Operation | Time |
| --- | ---: |
| Bloom filter, key present | 110 ± 18 ns |
| Bloom filter, key absent | 121 ± 3 ns |
| Seek inside one 4 KB data block | 719 ± 63 ns |
| Encode one ping (key and value) | 310 ± 195 ns |
| Decode one ping | 250 ± 26 ns |
| Memtable add, 40,000 entries | 3,036 ± 809 ns |
| Memtable get, 40,000 entries | 2,344 ± 613 ns |
| Whole write of 100 pings in one batch, into a Sediment on disk already holding 360,000 | 3,078 ± 943 µs |
| Get, key present | 51 ± 30 µs |
| Get, key absent (a bus never seen) | 8.5 ± 3.6 µs |
| One bus's 15 minutes, 90 pings decoded | 480 ± 162 µs |
| One route's 15 minutes, about 300 pings decoded | 11,819 ± 1,799 µs |

The whole operations run on a Sediment as RearView runs it, holding an hour of 1,000 buses, and writes keep
adding later polls, so they pay for flushes and compactions as they go.

### What lost, and why

Sediment lost most of these comparisons to RocksDB. It beat Postgres on writes, disk and tail latency, but not
on route windows.

- **RocksDB writes faster at full speed: 1.7 times on the runner, 1.6 on the laptop.** Its p99 write on the
  runner is 11 ms against Sediment's 149 ms. Sediment's counters say why: at full speed 72 writes found the
  previous memtable still being flushed and waited for it, 9.6 s in all, more than a quarter of the run. Sediment
  keeps one memtable being flushed at a time, by one background thread, and at this rate fills its 4 MB memtable
  about three times a second (118 flushes in 36 s). RocksDB's write buffer is 16 times larger. Paced at 100× the
  feed, Sediment never waited, and its write latencies were level with RocksDB's (p50 lower, p99 55 ms against
  50 ms). JMH suggests where a write's time goes: a memtable add costs about 3 µs, and a snapshot is about 7,200 adds (two keys a ping), about
  22 ms, the same order as the measured write p50. If so, a memtable that is quicker to search would speed up
  every write.
- **RocksDB reads faster: bus tracks about 4 times, route windows about 2 times.** Sediment has no block cache:
  every block a read needs is read from its file (from the operating system's cache, here), checked against its
  CRC32C and parsed again. RocksDB keeps blocks it has read in a block cache by default. Sediment's data is also
  2.2 times larger and spread over more files (86 table files after the full-speed run). The route window is one
  scan of the route index and then one point lookup per ping, in both stores, so the lookup's cost is what
  separates them. JMH agrees: a get whose key is there takes 51 µs, one the Bloom filters rule out 8.5 µs, and
  the difference is the data block being read, checked and searched. The missing block cache is the likely main
  cause; it was not measured on its own.
- **RocksDB takes less than half the disk.** It compresses blocks with LZ4 by default; Sediment does not compress.
  Postgres takes 2.9 times more than Sediment: a row header for every ping, and two indexes, its primary key and
  the route index.
- **Postgres writes slowest and has the worst tails**, 2.4 times slower than Sediment to write. Its p99 bus
  track is 20 ms and its worst 530 ms, against under 1 ms and 9 ms for Sediment. Its median route window
  (2.9 ms) beats Sediment's (4.3 ms): each entry of its route index points straight at its row, where each of
  Sediment's route keys leads to a whole lookup by bus key.
- **Crash recovery is level.** Given the same 26 MB of log, Sediment and RocksDB reopen in the same time, about
  half a second on the runner, and none of the 18 kills, on both machines, lost a ping. Run as RearView runs it,
  with a 4 MB memtable, Sediment never has more than a few MB of log to replay and reopens in 31 ms on the runner
  (209 ms on the laptop). That is the other side of the small memtable that stalls writes at full speed.

**What it means for RearView.** Every store kept far ahead of the feed: the slowest, Postgres, wrote 220 times
faster than this city produces pings, and Sediment 200 to 530 times faster. So one city is not the test. A
server polling many cities would meet Sediment's write stalls first and its read speed next. The changes these
numbers point to, each to be measured the same way, are:

1. a block cache;
2. block compression;
3. letting writes continue into a new memtable while more than one older one is flushed.

### After adding a block cache

Sediment now keeps data blocks it has read in an 8 MiB block cache (see ARCHITECTURE.md). The `Benchmark`
workflow replays the same recording into Sediment twice, with the cache and with it off, on the same runner in
the same job ([run 52472826808](https://github.com/AadityaUniyal/RearView/actions/runs/52472826808): AMD EPYC
7763, 4 vCPUs). That runner was a different CPU from the one above, so compare rows within this table, not with
the earlier one.

| Store | Pings/s | Write p50 / p99 | Bus track p50 / p99 | Route window p50 / p99 | Block reads from the cache |
| --- | ---: | ---: | ---: | ---: | ---: |
| Sediment, cache off | 154,593 | 8,859 / 150,595 | 527 / 1,528 | 6,635 / 17,309 | none |
| Sediment, 8 MiB cache | 160,072 | 8,695 / 148,075 | 349 / 1,332 | 3,741 / 13,770 | 95.7% |
| RocksDB | 221,278 | 11,475 / 16,024 | 167 / 318 | 3,978 / 5,291 | – |
| Postgres | 44,185 | 74,757 / 103,962 | 1,208 / 2,281 | 3,781 / 7,082 | – |

The same JMH read benchmarks as above, on that runner, one fork each:

| Operation | Cache off | 8 MiB | 32 MiB |
| --- | ---: | ---: | ---: |
| Get, key present | 5.71 ± 0.49 µs | 2.88 ± 0.07 µs | 2.91 ± 0.07 µs |
| Get, key absent | 1.80 ± 0.03 µs | 1.56 ± 0.01 µs | 1.50 ± 0.02 µs |
| One bus's 15 minutes | 74.4 ± 0.3 µs | 58.2 ± 0.9 µs | 47.4 ± 0.5 µs |
| One route's 15 minutes | 1,519 ± 43 µs | 731 ± 22 µs | 705 ± 12 µs |

What changed:

- **Route windows are 44% faster in the replay (twice as fast in JMH), and now match RocksDB's median.** A route
  window is one point lookup per ping, and consecutive pings of a bus sit in the same block, so most lookups find
  the block the one before just read. Its p99 is still 2.6 times RocksDB's.
- **Bus tracks are a third faster, but still twice as slow as RocksDB's.** A track is one scan over a few
  neighbouring blocks, so it gains less from the cache. What is left was not measured part by part. The likely
  costs are the merge over every level's iterator, the memtables included, for each scan, and decoding each
  entry again.
- **Writes did not change**, as expected: the cache serves reads. Sediment's write stalls on its small memtable
  remain the larger gap.
- **8 MiB is enough for this workload.** 32 MiB made point lookups no faster and tracks somewhat faster, so the
  default stays at 8 MiB. This workload asks for random hours over the whole recording, which is hard on a cache.
  In the server running a simulated city, where the reads are its own work on recent pings, 99% of block reads
  came from the cache.

A note on the laptop figures above. While measuring the cache, the laptop turned out to be running on battery,
which throttles its CPU; runs of the same code slowed by more than half within the session, so those runs were
not used. Whether it was on battery during the earlier laptop runs was not recorded. That may explain why its
JMH lookups (51 µs for a get that finds its key) were about nine times slower than the runner's (5.7 µs, cache
off). The runner's figures are the ones to rely on, and laptop runs should be made on mains power from now on.
