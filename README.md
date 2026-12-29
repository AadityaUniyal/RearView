# RearView

[![CI](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml/badge.svg)](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml)

**How reliable is your bus, really?**

Cities like Delhi publish where their buses are right now. RearView keeps that history and answers the question a live
tracker cannot: *if I reach my stop at 8:40 on a weekday, how long will I usually wait, and how bad is a bad
day?*

It is built on **Sediment**, an LSM-tree storage engine written from scratch for this project.

> Status: Sediment is complete (Phases 2–4). RearView polls, records and grades any city's GTFS-Realtime feed, built and tested on a simulator (Phase 1), and stores its pings in Sediment, with the same store also on RocksDB and Postgres for comparison (Phase 5). It turns pings into stop arrivals, headways and hourly wait figures, measured against the simulator's true arrivals (Phase 6, [evaluation](docs/EVALUATION.md)). A REST API (Phase 7) and a web app (Phase 8) show it, with an admin area where each city's own feeds are added. Sediment is measured against RocksDB and Postgres on the same recorded feed, including where it loses (Phase 9, [evaluation](docs/EVALUATION.md#storage-sediment-against-rocksdb-and-postgres)). Next: deploy and check against real feeds and users (Phase 10). See the [roadmap](docs/ROADMAP.md).

## Two parts

| Part | What it is |
| --- | --- |
| **Sediment** (`sediment/`) | A key-value storage engine in Java with no dependencies outside the JDK: write-ahead log, memtable, SSTables with Bloom filters, leveled compaction, snapshots. Tested with seeded crash simulation and a reference model. |
| **RearView** (`rearview-*`, `web/`) | Records the live bus feeds of the cities an admin adds into Sediment and turns it into wait-time figures per route, stop, weekday and hour, with a map, replay and a live view of the engine at work. |

## Who it is for

Daily bus commuters deciding when to leave, and people who study or report on bus service in their city. It is not a
live arrival-time app. Details and the assumptions still to test: [docs/USERS.md](docs/USERS.md).

## Try it

Needs Java 17 and Maven. No feed key is needed: the simulator makes up a city and its live feed.

```bash
mvn -q install -DskipTests
mvn -q -pl rearview-server exec:java -Dexec.args="simulate --hours 2 --record recordings"
mvn -q -pl rearview-server exec:java -Dexec.args="report --recordings recordings --feed simulated"
mvn -q -pl rearview-server exec:java -Dexec.args="replay --recordings recordings --feed simulated --store data/pings"
mvn -q -pl rearview-server exec:java -Dexec.args="track --store data/pings --vehicle SIM-0001 --limit 5"
```

`replay` loads the recording into a Sediment store as fast as it can (add `--speed 1` to keep the feed's own
pace) and prints its throughput; `track` reads one bus's pings back. Replay the same recording with
`--feed-number 2` to store a second feed beside the first.

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="check-arrivals"
```

`check-arrivals` runs a simulated day through the whole pipeline and prints how well arrivals and waits match
the truth.

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="serve --port 8080 --simulated"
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

`serve` runs the web server with the REST API under `/api`, until it is stopped with Ctrl-C. `--simulated`
serves the simulator's made-up city as `sim`, with its last two days (`--days N`, up to 28) already run
through ingest and reliability, so the reliability endpoint has something to show. The last of those days'
pings are kept for the track endpoint (use yesterday's date in the example), and while the server runs the
city's feed is polled on the wall clock every ten seconds, so `live` shows buses between 05:00 and midnight
India time, and each hour's waits are added once the hour is over (from the first whole hour after the start). It is stored in a Sediment engine in a temporary directory, so `engine/stats` shows the engine at
work; the directory is removed when the server stops, and the history takes about a minute per two days to make.

To keep data between runs, give the server a store; with no admin in it yet, it asks for the first one at the
console (or stop it and run `create-admin`). Then sign in for a session token. `signin.json` is a file you write
with `{"name": "asha", "password": "..."}` and delete afterwards, so the password never lands in your shell
history:

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="serve --store data/rearview"
mvn -q -pl rearview-server exec:java -Dexec.args="create-admin --store data/rearview --name asha"
curl -X POST localhost:8080/api/admin/session -H "Content-Type: application/json" -d @signin.json
curl localhost:8080/api/admin/session -H "Authorization: Bearer TOKEN"
```

Feeds are then added through the admin API (the web app's admin pages will do the same). `feed.json` holds the
feed, its key included if it needs one, so delete it afterwards too; test the feed before adding it:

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
prints in `.env` (git-ignored) or the server's environment, and keep a copy somewhere safe: without it the stored
keys cannot be read and have to be entered again. Without a master key the server runs, but feeds that need a key
wait.

```bash
mvn -q -pl rearview-server exec:java -Dexec.args="new-master-key" >> .env
```

### Web app

The web app in `web/` is a Next.js site that talks to the server through its own `/api` path, so the browser
never needs the server's address. With the server running, in another terminal (Node 22 or later):

```bash
cd web
npm ci
npm run dev
```

It opens on `localhost:3000` and expects the server on `localhost:8080`; set `REARVIEW_API_URL` to point it
elsewhere (see `web/.env.example`). `npm test` runs its unit tests and `npm run build` checks types and builds it.
The map uses [OpenFreeMap](https://openfreemap.org/)'s public Liberty style, which needs no account or key; it
promises no uptime, so `NEXT_PUBLIC_MAP_STYLE_URL` swaps in another style at build time.

## Docs

- [Users and problem](docs/USERS.md)
- [Architecture and design](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Data, licences and the feed health report](docs/DATA.md)
- [Evaluation: how accurate the arrivals and waits are, and how Sediment compares with RocksDB and Postgres](docs/EVALUATION.md)
- [Development workflow](docs/WORKFLOW.md)

## Data

Bus data comes from each city's own published feeds, added by an admin and used under each publisher's licence;
for Delhi that is the [Delhi Transport Stack](https://delhi.transportstack.in/) portal. RearView is an
independent project. It is not affiliated with any transport department or bus operator, including the Transport
Department of Delhi, DTC or DIMTS, and its figures are not official.
