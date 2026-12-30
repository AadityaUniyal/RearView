# RearView

[![CI](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml/badge.svg)](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml)
[![Benchmark](https://github.com/AadityaUniyal/RearView/actions/workflows/bench.yml/badge.svg)](https://github.com/AadityaUniyal/RearView/actions/workflows/bench.yml)

**How reliable is your bus, really?**

Indian cities such as Delhi publish where every bus is, every few seconds, but not where it has been. RearView
keeps that history. It records each city's live bus feed and turns it into the answer a live tracker cannot give:

> *If I reach this stop at 8:40 on a weekday, how long do I usually wait, and how bad is a bad week?*

It is free and open, for any Indian city whose transport agency publishes a GTFS-Realtime feed. An admin adds a
city's feeds and RearView does the rest. It is not a live arrival-time app: it tells you how a route has behaved,
not where the next bus is.

Underneath is **Sediment**, a log-structured (LSM-tree) storage engine written from scratch for this project in
about 4,000 lines of Java with no dependencies outside the JDK. On the same recorded feed it is benchmarked
against RocksDB and Postgres. The results, including where it loses, are [below](#benchmarks).

## What you get

For each stop on each route, from weeks of recorded positions:

- **A wait heatmap:** the typical wait and the worst week's wait for every weekday and hour, in the city's own time,
  over the last 1 to 26 weeks. Where the timetable is known, it also shows how much longer that is than the
  timetable promises.
- **Replay:** every bus on a route over two hours of any past day, played back on the map at up to 120× speed, so
  you can see the bunching and the gaps behind a long wait.
- **Live context:** the buses that reported in the last five minutes, marked as context only. No figure is taken
  from them.
- **Under the hood:** the storage engine's own counters, live: files per level, write amplification, Bloom filter
  skips, block cache hits and stalled writes.
- **A REST API** for all of the above, and an **admin area** where each city's feeds are added, tested, paused and
  health-checked. Feed keys are stored encrypted.

## How it works

```mermaid
flowchart LR
    feed["City's live bus feed<br/>(GTFS-Realtime, every 10 s)"] --> poller[Poller]
    gtfs["City's timetable<br/>(static GTFS)"] --> rel
    poller --> rec[("Raw recordings<br/>for replay")]
    poller --> ingest["Ingest<br/>one atomic batch per snapshot"]
    ingest --> sed

    subgraph sed [Sediment, the storage engine]
        direction TB
        wal[Write-ahead log] --> mem[Memtable]
        mem -->|flush| l0[Level-0 tables]
        l0 -->|compaction| ln[Levels 1 to 6]
        cache[Block cache] -.- ln
    end

    sed --> rel["Reliability<br/>stop arrivals → headways → hourly waits"]
    rel --> sed
    sed --> api[REST API]
    api --> web["Web app<br/>heatmap · replay · live · under the hood"]
```

1. **Poll.** One poller per feed fetches the city's GTFS-Realtime snapshot at the feed's own interval. Each raw
   snapshot is also kept on disk, so any run can be replayed later.
2. **Store.** Each bus position (a *ping*) is written to Sediment twice, under its bus and under its route, in one
   atomic batch per snapshot, so a crash never leaves half a snapshot.
3. **Detect arrivals.** A bus arrives at a stop when it first comes within 50 m, matched in trip order and checked
   against the timetable. Stops passed between two pings are filled in by interpolation. Buses that do not say
   which trip they are on are matched to one from the stops they pass.
4. **Summarise.** Arrivals give headways, the gaps between buses, and headways give the average wait for someone
   who turns up at random: `Σh² / (2·Σh)`. It grows when buses bunch, even when their number stays the same. Each
   hour is summarised once it is over, and late data reopens it.
5. **Serve.** A Spring Boot REST API serves the figures, and a Next.js and MapLibre web app shows them.

Details are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Two parts

| Part | What it is |
| --- | --- |
| **Sediment** ([`sediment/`](sediment)) | A key-value storage engine: write-ahead log with CRC32C checksums, skip-list memtable, SSTables with Bloom filters and a block index, leveled compaction on a background thread, snapshots, an LRU block cache and a manifest of every table. It is tested against a `TreeMap` reference with seeded random operations, with simulated crashes at random points, with flipped bytes on disk, and with deliberately planted bugs that the tests must catch. A 20-minute soak runs every night. |
| **RearView** (`rearview-*`, [`web/`](web)) | The product built on it: feed polling and recording, ingest, arrival detection, wait figures, the REST API with an admin area, and the web app. Any store can sit behind its `PingStore` interface; Sediment, RocksDB and Postgres all do, which is what makes the comparison below fair. |

## Benchmarks

![Sediment against RocksDB and Postgres: writes per second, and median time to read one bus's hour and one route's 15 minutes](docs/images/benchmarks.svg)

These come from one recording of a simulated city of 300 routes and 5,528 buses: 2 hours polled every 10 seconds,
2.6 million pings. Every store replays it through the same ingest code RearView runs, then answers the same 4,000
random reads, and each returns exactly the same pings. Every run is on a GitHub Actions runner by the
[Benchmark workflow](.github/workflows/bench.yml), so anyone can run it again.

**What Sediment does well**

- **It keeps up with a large city over 400 times over.** It writes 160,000 pings a second; this city produces 361.
- **It writes 2.4 to 3.6 times faster than Postgres and takes 2.9 times less disk** (189 MB against 547 MB),
  across the two runs.
- **The block cache made route reads 44% faster,** bringing them level with RocksDB and Postgres: a median of
  3.7 ms against 4.0 and 3.8 ms. Single-key reads got twice as fast (5.7 to 2.9 µs). In the server running a
  simulated city, 99% of block reads come from the cache.
- **Crash recovery is as fast as RocksDB's and loses nothing.** A writer killed mid-stream reopens in 31 ms
  as RearView runs it. Given the same 26 MB of log as RocksDB, it reopens in 526 ms against RocksDB's 532 ms. Not
  one ping was lost in 18 kills.

**Where RocksDB still wins, and why**

- **Writes are 1.4 to 1.7 times faster, with a much better tail** (p99 16 ms against 148 ms). Sediment's 4 MB
  memtable fills about three times a second at full speed, and writes wait while the previous one is flushed.
  RocksDB's buffer is 64 MB. Paced at 100 times the feed's speed, Sediment never stalls and matches RocksDB.
- **Reading one bus's hour is about twice as fast** (167 against 349 µs median).
- **It takes less than half the disk**, because it compresses blocks with LZ4 and Sediment does not compress yet.

| Store (runner, [run 52472826808](https://github.com/AadityaUniyal/RearView/actions/runs/52472826808)) | Pings/s | Write p50 / p99 (µs) | Bus's hour p50 / p99 (µs) | Route's 15 min p50 / p99 (µs) |
| --- | ---: | ---: | ---: | ---: |
| Sediment, 8 MiB block cache | 160,072 | 8,695 / 148,075 | 349 / 1,332 | 3,741 / 13,770 |
| Sediment, cache off | 154,593 | 8,859 / 150,595 | 527 / 1,528 | 6,635 / 17,309 |
| RocksDB 11.14 (defaults) | 221,278 | 11,475 / 16,024 | 167 / 318 | 3,978 / 5,291 |
| Postgres 18 | 44,185 | 74,757 / 103,962 | 1,208 / 2,281 | 3,781 / 7,082 |

Disk use is from the earlier run ([52459939705](https://github.com/AadityaUniyal/RearView/actions/runs/52459939705)):
Sediment 189.4 MB, RocksDB 84.5 MB, Postgres 546.8 MB.

**Read these honestly.** Each store was measured once per run, so differences of a few percent mean nothing.
The two runs landed on different CPUs, so compare stores within a run, not across runs. Every store is equally
durable: writes reach its log but are not forced to disk. The full method, both machines, the JMH
microbenchmarks and the engine changes these numbers point to are in
[docs/EVALUATION.md](docs/EVALUATION.md#storage-sediment-against-rocksdb-and-postgres).

## How accurate the waits are

The simulator knows when each bus truly reached each stop, which no real feed does, so accuracy is measured
there. The simulated feed is made deliberately messy: 10% of reports lost, 15% of buses not saying their trip, and
vehicle clocks off by 20 s. On that feed RearView finds 96% of arrivals, and almost none of those it reports are
false (at most 2 in about 25,000). The median error of a stop's hourly wait is 1.2 to 1.4%. Overall, waits come
out about 12% too long, because a missed bus merges two gaps into one; [docs/EVALUATION.md](docs/EVALUATION.md)
breaks down where that comes from. A real feed's error will differ, and checking against one is the next phase.

## Status

| Done | Next |
| --- | --- |
| Phases 0–9: feeds and simulator, Sediment (log, tables, compaction, block cache), ingest into three stores, arrivals and waits, REST API, web app with admin area, benchmarks and evaluation. Phase 10 so far: a [security review](docs/SECURITY.md) with its fixes, and [container images](docs/DEPLOY.md) | The rest of Phase 10: deploying it, recording a real city's feed, checking arrivals against a real trip by hand, and putting it in front of commuters. Then [an installable app](docs/APP.md) built around a commuter's own stop (Phases 11–16) |

RearView has so far run on simulated feeds only. It has not yet been deployed or used by anyone outside the
project. The plan, step by step, is in [docs/ROADMAP.md](docs/ROADMAP.md).

## Try it

Needs Java 17 and Maven, and Node 22 for the web app. No feed key is needed: a built-in simulator makes up a city
and its live feed.

**See it in the browser.** Start the server with a simulated city:

```bash
mvn -q install -DskipTests
mvn -q -pl rearview-server exec:java -Dexec.args="serve --port 8080 --simulated"
```

Then start the web app in a second terminal and open `localhost:3000`:

```bash
cd web
npm ci
npm run dev
```

`--simulated` serves a made-up city as `sim`, with its last two days (`--days N`, up to 28) already run through
ingest and reliability, so the heatmap has something to show. This takes about a minute per two days. While the
server runs, the city's feed is polled every ten seconds on the wall clock. The live view shows buses between 05:00
and midnight India time, and each hour's waits are added once the hour is over. Everything is stored in a Sediment
engine in a temporary directory, which is removed when the server stops.

**Call the API:**

```bash
curl localhost:8080/api/health
curl localhost:8080/api/cities
curl localhost:8080/api/cities/sim/routes
curl localhost:8080/api/cities/sim/routes/R1/stops
curl localhost:8080/api/cities/sim/routes/R1/stops/R1-S6/reliability?weeks=1
curl "localhost:8080/api/cities/sim/vehicles/SIM-0001/track?from=2026-12-27T02:30:00Z&to=2026-12-27T03:30:00Z"
curl "localhost:8080/api/cities/sim/routes/R1/replay?from=2026-12-27T02:30:00Z&to=2026-12-27T04:30:00Z"
curl localhost:8080/api/cities/sim/live?route=R1
curl localhost:8080/api/engine/stats
```

For the track and replay examples, use yesterday's date.

**From the command line:**

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="simulate --hours 2 --record recordings"
mvn -q -pl rearview-server exec:java -Dexec.args="report --recordings recordings --feed simulated"
mvn -q -pl rearview-server exec:java -Dexec.args="replay --recordings recordings --feed simulated --store data/pings"
mvn -q -pl rearview-server exec:java -Dexec.args="track --store data/pings --vehicle SIM-0001 --limit 5"
mvn -q -pl rearview-server exec:java -Dexec.args="check-arrivals"
```

These do the following:

- `simulate` records a simulated feed.
- `report` grades a feed's recordings.
- `replay` loads recordings into a Sediment store as fast as it can and prints its throughput. Add `--speed 1` to
  keep the feed's own pace, or `--feed-number 2` to store a second feed beside the first.
- `track` reads one bus's pings back.
- `check-arrivals` runs a simulated day through the whole pipeline and prints how well arrivals and waits match
  the truth.

**Run the benchmarks yourself:**

```bash
mvn -q -pl rearview-bench exec:java -Dexec.args="compare --dir /tmp/bench --stores sediment,rocksdb"
mvn -q -pl rearview-bench exec:java -Dexec.args="recovery --dir /tmp/recovery"
mvn -q -pl rearview-bench compile exec:exec@jmh -Djmh.args="EngineOps"
```

Add `postgres` to `--stores` with a Postgres URL in `REARVIEW_BENCH_POSTGRES_URL`; never put a password in the
URL. To repeat the published numbers, run the Benchmark workflow from the repository's Actions tab.

## Running it for a real city

To run it on a server, use the containers: [docs/DEPLOY.md](docs/DEPLOY.md) covers the master key, the first
admin, starting, updating, and backing up the data volume. In short:

```bash
docker compose run --rm -T server new-master-key >> .env
docker compose run --rm server create-admin --store /data/rearview --name NAME
docker compose up -d --wait
```

Without Docker, give the server a store so data is kept between runs. With no admin in the store yet, the server asks for the
first one at the console, or you can stop it and run `create-admin`. Then sign in for a session token.
`signin.json` is a file you write with `{"name": "asha", "password": "..."}` and delete afterwards, so the password
never lands in your shell history:

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="serve --store data/rearview"
mvn -q -pl rearview-server exec:java -Dexec.args="create-admin --store data/rearview --name asha"
curl -X POST localhost:8080/api/admin/session -H "Content-Type: application/json" -d @signin.json
curl localhost:8080/api/admin/session -H "Authorization: Bearer TOKEN"
```

Add feeds in the web app's admin area at `/admin`, or through the admin API. `feed.json` holds the feed, including
its key if it needs one, so delete it afterwards too. Test a feed before adding it:

```json
{"id": "delhi-buses", "slug": "delhi", "city": "Delhi", "agency": "the publisher's name",
 "staticGtfsUrl": "https://...", "liveUrl": "https://...", "keyPlacement": "QUERY_PARAMETER", "keyName": "key",
 "key": "...", "pollIntervalSeconds": 10, "licenceNote": "what the licence allows and the credit it asks for"}
```

```bash
curl -X POST localhost:8080/api/admin/feeds/test -H "Authorization: Bearer TOKEN" -H "Content-Type: application/json" -d @feed.json
curl -X POST localhost:8080/api/admin/feeds -H "Authorization: Bearer TOKEN" -H "Content-Type: application/json" -d @feed.json
curl localhost:8080/api/admin/feeds -H "Authorization: Bearer TOKEN"
```

Feed keys are stored encrypted with a master key from the server's environment. Make one once, put the line it
prints in `.env` (git-ignored) or the server's environment, and keep a copy somewhere safe. Without it the stored
keys cannot be read and have to be entered again. Without a master key the server still runs, but feeds that need
a key wait.

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="new-master-key" >> .env
```

The web app expects the server on `localhost:8080`. Set `REARVIEW_API_URL` to point it elsewhere (see
`web/.env.example`). The browser only ever talks to the web app, so the server need not be public. The map uses
[OpenFreeMap](https://openfreemap.org/)'s public Liberty style, which needs no account or key. OpenFreeMap promises
no uptime, so `NEXT_PUBLIC_MAP_STYLE_URL` swaps in another style at build time. In `web/`, `npm test` runs the
unit tests and `npm run build` checks types and builds the app.

## Repository layout

| Path | What is there |
| --- | --- |
| [`sediment/`](sediment) | The storage engine, usable on its own |
| [`rearview-core/`](rearview-core) | Pings and their keys, the ping and reliability stores on Sediment, and the headway and wait maths |
| [`rearview-stores/`](rearview-stores) | The same ping store on RocksDB and Postgres, for comparison |
| [`rearview-server/`](rearview-server) | Feeds, polling, recording, the simulator, timetables, ingest, arrival detection, the REST API, the admin and the command line |
| [`rearview-bench/`](rearview-bench) | Replay, store comparison, crash recovery and JMH benchmarks |
| [`web/`](web) | The Next.js web app |
| [`Dockerfile`](Dockerfile), [`web/Dockerfile`](web/Dockerfile), [`compose.yaml`](compose.yaml) | The container images and how they run together |

## Docs

- [Users and problem](docs/USERS.md): who it is for, and the assumptions still to test
- [Architecture and design](docs/ARCHITECTURE.md): file formats, compaction, concurrency, the API and the web app
- [Evaluation](docs/EVALUATION.md): how accurate arrivals and waits are, and how Sediment compares with RocksDB and Postgres
- [Roadmap](docs/ROADMAP.md): every step, done and to do
- [RearView as an app](docs/APP.md): the plan for an installable app, and how we will know it worked
- [Running it with Docker](docs/DEPLOY.md): the containers, the data volume, HTTPS, backups and updates
- [Running it on Oracle Cloud's free tier](docs/ORACLE.md): an Always Free Arm machine with a DuckDNS name, step by step
- [Security](docs/SECURITY.md): what the review before deployment checked, fixed and left open
- [Data, licences and the feed health report](docs/DATA.md)
- [Development workflow](docs/WORKFLOW.md)

## Data

Bus data comes from each city's own published feeds, added by an admin and used under each publisher's licence;
for Delhi that is the [Delhi Transport Stack](https://delhi.transportstack.in/) portal. RearView is an
independent project. It is not affiliated with any transport department or bus operator, including the Transport
Department of Delhi, DTC or DIMTS, and its figures are not official.
