# Architecture

RearView is two things that are built and tested separately:

- **Sediment**: an LSM-tree key-value storage engine, written from scratch in Java with no dependencies outside
  the JDK. It knows nothing about buses.
- **RearView**: an application that records the live bus feeds of the cities an admin adds into Sediment and
  turns the history into reliability answers for commuters.

The application reaches the engine only through a small interface, so the same workload can run on RocksDB or
Postgres for an honest comparison.

## System overview

```text
Each city's GTFS-Realtime feed (protobuf)               Each city's static GTFS (routes, stops, schedule)
        │ one poller per feed, at its own interval                 │ loaded when added, refreshed daily
        ▼                                                          ▼
┌───────────────────────────── rearview-server (Spring Boot) ─────────────────────────────┐
│  Feeds (added by an admin) ─► Poller ──► Recorder (raw snapshots to disk, for replay)   │
│     │                                                                                   │
│     ▼                                                                                   │
│  Ingest: parse ─► skip unchanged pings ─► encode keys ─► one atomic batch per snapshot  │
│     │                                                                                   │
│     ▼                                                                                   │
│  PingStore interface ──► SedimentPingStore │ RocksDbPingStore │ PostgresPingStore       │
│     │                                                                                   │
│     ▼                                                                                   │
│  Reliability: stop arrivals ─► headways ─► hourly summaries (finalised after watermark) │
│     │                                                                                   │
│     ▼                                                                                   │
│  REST API (/api/...)                                                                    │
└─────────────────────────────────────────────────────────────────────────────────────────┘
        │ JSON
        ▼
web (Next.js + MapLibre): Route reliability · Stop · Replay · Live context · Under the hood
```

## Repository layout

```text
RearView/
├── sediment/          LSM storage engine, JDK only
├── rearview-core/     pings, keys, PingStore and ReliabilityStore on Sediment, headway and wait maths
├── rearview-stores/   the same PingStore on RocksDB and Postgres, kept apart so their drivers stay out of the server
├── rearview-server/   Spring Boot: poller, recorder, ingest, static GTFS, arrival detection, hourly summaries, REST API
├── rearview-bench/    workload replay and JMH benchmarks: Sediment vs RocksDB vs Postgres
├── web/               Next.js + MapLibre frontend
└── docs/
```

Each module is added in the phase that first needs it (see [ROADMAP.md](ROADMAP.md)). Java 17, Maven.

---

## Sediment: the storage engine

### Public API

```java
try (Sediment db = Sediment.open(path, Options.defaults())) {
    db.put(key, value);
    db.delete(key);
    byte[] v = db.get(key);                       // null if absent
    db.write(new WriteBatch().put(k1, v1).put(k2, v2)); // all or nothing
    try (Snapshot s = db.snapshot();
         Cursor c = db.scan(from, to, s)) { ... } // ordered, consistent view
}
```

Keys and values are byte arrays. Keys are ordered by unsigned lexicographic comparison.

### Write path

1. The batch gets the next sequence number and is appended to the **write-ahead log** (WAL).
2. Depending on `SyncMode`, the WAL is fsynced before the call returns (`EVERY_BATCH`, the default), or only
   when the caller asks with `sync()` or `close()` (`NONE`). A timer-based mode is left out until a benchmark
   shows `NONE` plus the caller's own `sync()` schedule is not enough.
3. Entries go into the **memtable**, a skip list ordered by (user key ascending, sequence descending).
4. When the memtable passes its size limit (default 4 MiB) it becomes **immutable**, a new memtable and a new
   WAL file start, and a background thread flushes it to an SSTable in level 0. The old WAL is fsynced before
   writes move to the new one, so `SyncMode.NONE` cannot leave a gap between them. If the previous flush is
   still running when the memtable fills again, the write waits for it: memory stays bounded. A waiting flush
   runs before any further compaction, so a long compaction backlog cannot hold writes behind it.
5. Once the flush is recorded in the manifest, the old WAL files are deleted. The delete is not synced: a WAL
   that comes back after a crash is older than the manifest's WAL number, so open ignores it and deletes it
   again.
6. A flush that fails stops further writes, as a failed WAL write does; reopening the database recovers.

**Durability contract:** with `SyncMode.EVERY_BATCH`, every write whose call has returned survives a crash. The
crash tests check exactly this sentence.

### Read path

`get` looks in the memtable, then the immutable memtable, then level-0 files from newest to oldest, then one file
per deeper level, found by binary search on key ranges. A Bloom filter is checked before any data block is read.
The first entry found wins. A tombstone means "absent".

Data blocks come through a block cache shared by every table: blocks already read, checked against their CRC32C
and parsed, keyed by table file number and offset, up to 8 MiB by default (`Options.withBlockCacheBytes`, 0 to
turn it off). A block found there costs neither a file read nor a checksum. The cache is split into 16 shards,
each a least-recently-used list under its own lock, so concurrent readers rarely wait for each other. File numbers
are never reused while the database is open, so a cached block cannot stand for other bytes; a deleted table's
blocks are dropped at once. Compaction reads through the cache but never adds to it: one pass over a whole table
would otherwise push out the blocks queries keep coming back to. The index block and Bloom filter of every open
table are held by the table itself, outside this limit. Phase 9 found the missing cache was the likely reason
RocksDB read faster; the `Benchmark` workflow now also replays Sediment with the cache off, so each run shows what
it changes.

`scan(from, to)` returns a cursor over `[from, to)`. It merges iterators from every source, keeps only the
newest version of each key visible to the read's sequence, and skips tombstones. The merge finds the smallest
key with a linear pass over its sources: there are only a few (two memtables, the level-0 files, one per deeper
level), so a heap would not pay for itself.

**Snapshots and pinning:** `snapshot()` records the current sequence number; `get` and `scan` can read at it.
Every read takes its sequence number and the current `Version` together, under one lock, so a compaction cannot
drop a version between the two. The version stays pinned until the read ends (for a scan, until its cursor is
closed). Files a compaction replaces are deleted only once no pinned version names them. Compaction keeps every
version an open snapshot can see, which is why snapshots should be closed when no longer needed. Closing one
frees nothing at once: the space comes back when a later compaction, or an age rewrite, passes over those keys.

### On-disk formats

**WAL record**
```text
[crc32c u32][length u32][type u8][payload]
payload = sequence u64, count u32, then per entry: op u8, keyLen varint, key, valueLen varint, value
```
The CRC covers length, type and payload. Recovery reads records until the first short or bad one and treats
everything after it as a torn write. It never appends to an old log: new writes go to a new log file, so the
torn tail needs no truncation. Each replayed log is fsynced before new writes start. Otherwise a crash could
keep a newer log while losing the unsynced end of an older one, and the database would come back with a gap
in its history.

**SSTable**
```text
[data block]...[data block][filter block][index block][footer]
```
- Data blocks of about 4 KiB. Keys are prefix-compressed against the previous key, with a full "restart" key
  every 16 entries so a block can be binary-searched.
- Filter block: one Bloom filter for the whole table over its user keys, at 10 bits per key (about 1% false
  positives). One filter per table instead of one per block keeps the format simple; a table is small enough
  that the filter costs one read when the table is opened, and it stays in memory.
- Index block: the last key of each data block, with its offset and size.
- Footer: offsets of the filter and index blocks and a magic number.
- Every block ends with a CRC32C. A checksum mismatch is reported as corruption, never returned as data.

**Manifest:** an append-only log of version edits (files added or removed per level, next file number, last
sequence, live WAL number), in the WAL record format. A file named `CURRENT` names the live manifest and is
replaced by writing a temporary file, fsyncing it, renaming it over the old one and fsyncing the directory.
Each open starts a new manifest holding the whole state, so manifests do not grow across restarts. A torn
final edit is ignored and reported: it was never acknowledged, so the logs it would have retired still exist.

**Lock:** a `LOCK` file, held with an OS file lock while the database is open, so a second process (or a second
handle in the same process) cannot open it at the same time.

**Recovery:** read `CURRENT` and the manifest, check that every table it lists exists, replay the WAL files the
manifest still needs, then start a new manifest and a new WAL. Every numbered file found on disk is marked as
used, so no file number is ever handed out twice. Table files the manifest does not list are left by a flush or
compaction interrupted before its manifest edit; their data is still in the WAL or in the input tables. They are
reported as orphans in the recovery report and never read. If the manifest read back cleanly they are deleted. If
its final edit was torn they are kept for inspection, since that is the one case where something unexpected may
have happened.

Each table's creation time is stored in the manifest with the file. Manifests written before this field existed
still open, and their tables count as created at time zero.

### Levels and compaction

- Level 0 holds flushed memtables, whose key ranges may overlap.
- Levels 1 and deeper hold files with non-overlapping key ranges. Level 1's target size is 10 MiB and each deeper
  level is 10 times larger. Compaction output files are cut at about 2 MiB.
- **Picking:** level 0 scores its file count over the trigger (4 files); a deeper level scores its bytes over its
  target. The highest score of 1 or more is compacted. Level 0 is compacted whole, since its files overlap. A
  deeper level gives up one file at a time, chosen round-robin by key, so every part of the key space is visited
  in turn.
- **Running:** the chosen files are merged with the overlapping files of the next level. A single file with
  nothing to overlap is moved down by a manifest edit alone, without rewriting it. An output file is never cut
  between two versions of one key, so a key's history lives in one file per level and a read stops at the
  first file that holds the key. Outputs are fsynced and the directory is synced before the manifest edit that
  makes them live; the inputs are deleted after it.
- **What compaction drops:** the oldest sequence still in use is the oldest open snapshot, or the last sequence
  if none is open. A version is dropped when a newer version of the same key is at or below that sequence, since
  no reader can see past it. A tombstone at or below it is dropped only if no deeper level holds that key;
  otherwise an older value below would come back.
- **CompactionFilter:** the application can reject values. The filter sees only values newer than the newest
  open snapshot, so it never changes what a snapshot reads. A rejected value becomes a tombstone, and is dropped
  outright where no deeper level holds the key, for the same reason as above.
- **TTL through compaction:** the engine has no idea what a timestamp is. RearView supplies a `CompactionFilter`
  that drops raw pings older than the retention period. The engine stays generic and expiry costs no extra I/O.
- **Age rewrite:** a quiet level may not be compacted for a long time, so the filter and the drop rules would
  never reach it. With `maxFileAge` set (off by default), a file older than that is rewritten in place when no
  level is over its target. The check runs after each flush and at open.
- **Write stalls:** at 8 level-0 files each write is delayed by 1 ms, once; at 12 writes wait until compaction
  brings level 0 back down. The delay spreads the slowdown across many writes before the hard stop is reached,
  so reads never degrade without limit.

### Concurrency

- Writes are serialised by one lock. Group commit, where one fsync covers several writers, is added only if the
  benchmarks show the lock is the bottleneck.
- Reads pin a reference-counted, immutable `Version` (the current set of files) and never block writes.
- One background thread runs flushes and compactions. A waiting flush goes first; compactions run when it is
  done. A background failure stops further writes until the database is reopened.

### Storage abstraction and crash testing

All file access goes through a `Storage` interface with two implementations:

- `DiskStorage`: real files through `FileChannel`, with `force()` for fsync.
- `SimStorage`: in memory. It tracks which bytes have been synced. Calling `crash()` throws away everything not
  synced, and can tear the last write at a random byte, using a seeded random generator so every failure can be
  replayed from its seed.

This makes crash recovery testable in milliseconds instead of by killing processes.

### Metrics the engine reports

`stats()` returns:

- Write amplification: (WAL bytes + flushed bytes + compaction output bytes) ÷ bytes of keys and values the user
  wrote.
- Space amplification: bytes in all tables ÷ bytes in the deepest non-empty level. In a settled leveled tree the
  deepest level holds about the live data, so this is an estimate that needs no full scan.
- Files and bytes per level, flushes and compactions run, writes delayed, waits for a flush or a compaction,
  time spent stalled, and how many table probes the Bloom filters answered without reading a block.
- Block cache: block reads by queries it answered and those that went to a file, and the memory it holds against
  its limit. Compaction's reads are not counted.

These feed the "Under the hood" page, so a visitor can watch the engine work.

---

## RearView: the application

### Data model and keys

All numbers in keys are big-endian, so byte order equals numeric order and a time range is one contiguous scan.
Every key starts with the feed's id, a `u16` given out when the admin adds the feed. Ids, not names, keep keys
short, and a renamed feed keeps its data. With the feed first, one feed's data is one contiguous key range, so
retention, export and removing a feed each work on a single range, and two cities never share a key.

| Key space | Key | Value | Answers |
| --- | --- | --- | --- |
| Pings by vehicle | `feedId u16, 0x01, vehicleId (u16 length + UTF-8), vehicleTimestamp u64 ms` | ping | "Where was bus X between 8 and 9?" |
| Pings by route | `feedId u16, 0x02, routeId, timestamp u64, vehicleId` | empty | "Which buses ran route R today?"; an empty route id holds pings that name no route |
| Stop arrivals | `feedId u16, 0x03, routeId, stopId, arrivalTime u64, vehicleId` | interpolated or seen, direction, stop sequence, trip | headways at a stop |
| Hourly summaries | `feedId u16, 0x04, routeId, stopId, hourStart u64, direction u8` | arrivals and headway sums | the commuter view |
| Feed state | `feedId u16, 0x05, 0x01` / `0x02, hourStart` / `0x03, hourStart` / `0x04` | watermark / what an hour wrote / late mark / when a snapshot was last stored | finishing and recomputing hours; telling a gap in polling from a quick restart |
| Admin accounts | `0xFFFF, 0x10, name` | password hash | signing in |
| Feeds | `0xFFFF, 0x11, feed id` | the feed's settings, its number and its city's short name, without its key | starting the feeds after a restart |
| Server state | `0xFFFF, 0x12, 0x01` | the next feed number | adding a feed |
| Feed keys | `0xFFFF, 0x13, feed id` | the feed's key, sealed with the master key | polling a feed that needs a key |

The id `0xFFFF` is never given to a feed: its range holds the server's own records, such as admin accounts and
the feeds admins added. Feed numbers start at 2 (1 is the simulated city's) and are never given out twice, so a
removed feed's data can never be taken for a new feed's.

A ping is stored with a version byte first, then latitude and longitude as `int32` microdegrees, bearing, speed,
route and trip ids, and the time it was received.

### Ingest

- **Polling:** each feed has its own poller, interval, timeout and request limit, set to what its publisher
  allows. A failing feed backs off on its own and never slows the others. Each raw snapshot can also be saved to
  disk by the Recorder, so benchmarks replay real traffic.
- **Simulator:** a built-in source generates GTFS-Realtime snapshots from a static GTFS, with seeded gaps,
  duplicates, missing trip ids and clock skew. It also records the true arrival times it used, so arrival
  detection is measured against known answers. Development and tests need no real feed or key.
- **Duplicates:** the key includes the vehicle and its own timestamp, so writing the same ping twice writes the
  same key and value: the write is idempotent. A small in-memory map of each vehicle's last timestamp skips
  unchanged pings before they reach the engine.
- **Atomicity:** all pings from one snapshot, in both key spaces, go in one `WriteBatch`. The two key spaces
  never disagree after a crash.
- **Time:** the vehicle's own timestamp is used. If it is missing, the feed header's timestamp is used and the
  ping is flagged.

### Reliability

Measured against the simulator's true arrivals in [EVALUATION.md](EVALUATION.md).

- **Timetable:** the static GTFS gives the time zone (`agency.txt`) and the days each service runs
  (`calendar.txt`, `calendar_dates.txt`). Times count from noon minus twelve hours, as GTFS defines, so trips keep
  their wall-clock times on the days clocks change. The zip is fetched again from time to time and swapped in only
  if it changed, parses and has trips; a bad upload leaves the previous version in use.
- **Stop arrival:** a bus on a trip arrives at a stop the first time a ping puts it within 50 m. Stops are matched
  in trip order, once each. A later stop is accepted only if the timetable says the bus could have got there,
  which stops a ping matching a stop across the road on the way back. A stop passed between pings, with matched
  stops on both sides, is filled in: the pings are placed along the straight lines from stop to stop and the time
  is interpolated between the two either side of it. Such arrivals are stored as interpolated. Pings over 150 m
  from those lines, and pairs over five minutes apart, are not used; a trip's stops before its first match are
  not filled.
- **Buses that give no trip:** their pings, which the route index keeps under the empty route id when they name
  no route, are put together by vehicle. The stops each bus passes are matched to the timetable: a trip explains
  a run of them when they are its stops in order, the bus is no more than 10 minutes early or 30 late at each, and
  its lateness changes by at most 10 minutes from one to the next. The bus is put on the trip that explains the
  most, at least three. If trips of two routes or directions explain as many, it is put on neither, so a bus on a
  shared road is left out rather than counted on the wrong route; among one route's trips the closest timetable
  wins. A ping that names a route but no trip is matched only to that route. A feed without a time zone is not
  matched.
- **Headway:** the time between consecutive arrivals of the same route and direction at the same stop. A gap over
  two hours is a break in service, not a headway.
- **Average wait for a passenger who arrives at random:** `AWT = Σh² / (2 · Σh)` over the headways `h`, which is
  half the mean headway times `1 + cv²`. It grows when buses bunch, even if the number of buses stays the same.
  It assumes passengers do not time their arrival, which suits frequent routes better than a bus every half hour.
  Summaries keep the count, sum and sum of squares, so hours combine exactly into weeks.
- **Excess wait:** `AWT − scheduled AWT`, both from headways closing in the same hour. Only feeds with a time
  zone and their own calendar have it; others get headway figures and no excess wait.
- **Hours:** the feed's local hours, so 8 to 9 in Delhi is 08:00 to 09:00 IST. An hour starts on any quarter hour
  in UTC, as every zone's offset is a whole number of quarter hours (India is +5:30).
- **Watermark:** an hour is finished 15 minutes after it ends. Its arrivals, a summary for every route, direction
  and stop that had a bus or a scheduled one, and the new watermark are written in one batch. A stop with
  scheduled buses and none seen gets a summary with no arrivals, so a cancelled hour shows up.
- **Late data:** a ping for a finished hour is stored and marks its hour, before and after the write. The hour and
  the hours that read from it are summarized again. Writing an hour again replaces it, using the hour's manifest of
  what it wrote, and removes the mark only if it still has the value read before recomputing, so pings that land
  during a recomputation are not lost.

### REST API (first version)

| Endpoint | Returns |
| --- | --- |
| `GET /api/cities` | the cities served, by short name, with each one's time zone, number of routes, the area its buses' stops cover, and its feed's publisher and licence note |
| `GET /api/cities/{city}/routes` | routes in the city's timetable, numbers in number order (2 before 10) |
| `GET /api/cities/{city}/stops?q=&limit=20` | the city's stops whose names match `q`, words in any order and each the start of a word in the name, case ignored; names that start with `q` first, then by name. `total` counts every match, `stops` holds at most `limit` (1 to 100); a blank `q` lists every stop. Stops no trip calls at, such as depots, are left out |
| `GET /api/cities/{city}/stops/{stopId}/routes` | the stop, and every route some trip of which calls there, in route order, each with the directions (`directionId`, `headsign`) whose commonest stop pattern includes the stop; 404 for a stop no trip uses |
| `GET /api/cities/{city}/stops/{stopId}/waits?hour=8&day=weekday&weeks=4` | for every route at the stop, one line per direction it heads in through the stop, with the average wait of the matching hours (0 to 23, on a weekday or at a weekend) over the last 1 to 26 weeks, every headway pooled as in the heatmap, and how many hours and buses went into it. One small answer per stop, for the stop page and saved stops |
| `GET /api/cities/{city}/routes/{id}/stops` | stops on a route per direction, from its commonest stop pattern |
| `GET /api/cities/{city}/routes/{id}/stops/{stopId}/reliability?weeks=4` | wait figures by weekday and local hour, per direction, over the last 1 to 26 weeks of finished hours |
| `GET /api/cities/{city}/vehicles/{id}/track?from=&to=` | one vehicle's pings, oldest first, for replay: ISO-8601 times at most 24 hours apart, at most 17,280 points with `truncated` set when there were more |
| `GET /api/cities/{city}/routes/{id}/replay?from=&to=` | every bus seen on a route, each with its points oldest first, for playback: ISO-8601 times at most 3 hours apart, at most 17,280 points with `truncated` set when there were more |
| `GET /api/cities/{city}/live?route=` | each bus's latest position from the last five minutes, as context only, optionally for one route |
| `GET /api/engine/stats` | Sediment's counters since it was opened: files and bytes per level, bytes written by the log, flushes and compactions, write and space amplification, write stalls, lookups the Bloom filters saved, and block reads the block cache answered |
| `GET /api/health` | ingest lag per feed, last successful poll, disk use |
| `POST /api/admin/session` | sign in with `{"name", "password"}`; returns a session token |
| `GET`, `DELETE /api/admin/session` | the signed-in admin; signing out |
| `GET`, `POST /api/admin/feeds` | the feeds, each with its state (polling, failing and why, paused, needs a key); adding one |
| `GET`, `PUT`, `DELETE /api/admin/feeds/{id}` | one feed; replacing its settings; removing it |
| `POST /api/admin/feeds/{id}/pause`, `/resume` | stopping and restarting its polling and its city |
| `POST /api/admin/feeds/test`, `/api/admin/feeds/{id}/test` | fetching a feed once, before or after saving it, and saying whether RearView can use it |
| `GET /api/admin/feeds/{id}/health` | the feed's state, and how usable its snapshots have been today and the whole day before, measured from what this server fetched |

Every city has a short name for its URLs (`delhi`), lower-case letters, digits and hyphens, and one feed of its
own. Errors are `{"error": "..."}` with a message written for the client; no stack trace or exception message
from inside the server reaches it. A value the vehicle did not report, such as its bearing or trip, is null
rather than a stand-in number. A vehicle with no pings gives an empty answer, not a 404: a feed's vehicles come
and go.

The live view is read from memory, not the store: ingest writes through a wrapper around the city's ping store
that, once a write has succeeded, keeps each vehicle's latest ping. A vehicle quiet for an hour is dropped from
it. Positions older than five minutes are not shown, as a bus that stopped reporting could be anywhere.

All cities share one Sediment engine; their keys start with their feed numbers, so the engine's figures are the
server's, not one city's. Every endpoint that returns a city's data has the city in its path, and a test reads
the server's routes and fails on any other endpoint not listed as server-wide (the city list, health and engine
statistics). Another serves two cities from one engine with the same route, stop and vehicle ids and checks that
each endpoint answers for one city with that city's data only.

The reliability endpoint ends its window at the feed's watermark, the end of the last finished hour, so it never
shows an hour that could still change. Each weekday and hour cell pools the headways of every week in the window
rather than averaging weekly averages, so a quiet week with one long gap weighs as much as the time people
actually spent waiting in it. A cell gives the pooled average wait, the timetable's, the excess wait over the
hours that have a timetable, the worst single week's average and the longest gap; a figure with nothing to
measure is null rather than zero.

### Feeds and the admin

- **A feed** is: an id, its city's short name and name, the publisher, the static GTFS URL, the live feed URL,
  how the key is sent (none, query parameter or header, and its name), the key, the poll interval (5 seconds to
  5 minutes) and licence notes, which hold the credit the publisher asks for. URLs are http or https with no user
  name or password in them.
- **Adding a feed** is done by a signed-in admin on the web app. Before a feed is saved, the server can fetch it
  once and say what it found: how many vehicles, how many name a trip, how old the snapshot is, and what to fix
  when it fails. While it runs, the feed health report (vehicles per snapshot, seconds between pings, share with
  trip ids, duplicates, trip ids matched in the static GTFS) shows whether its figures can be trusted. It is
  measured from every snapshot fetched, whether or not it could be stored, over the day under way and the whole
  day before (days counted from when the feed started polling); older days are dropped, so it needs no store.
  Each snapshot is parsed a second time for it, which costs far less than the fetch.
- **Running a feed:** an active feed's static GTFS is loaded first, tried again every 5 minutes until it loads
  and checked for a new version every 6 hours; its city is served once the timetable is in, and its live feed is
  polled into the store from then on. Pausing stops both; removing a feed also forgets its settings and key, and
  its stored data stays under its number until retention removes the pings. Ids and short names are unique, an
  id cannot change, and an edit that moves the live feed to another host must give the key again, so a stored
  key is never sent to a host it was not entered for.
- **Wait figures while a feed runs:** every minute each served feed finishes the hours that are due (15
  minutes after they end) and summarizes again the hours late pings marked, with the same summarizer as the
  offline pipeline; a test checks the two give the same figures. A feed polled for the first time starts with
  its first whole hour. A gap in polling (the server stopped, or the feed paused) would read as buses that did
  not come, since the first bus after it closes a headway opened before it. So when polling starts more than 5
  minutes after the feed's last stored snapshot, the hours from the watermark through the starting hour, and
  those after it whose headways could reach back past the gap (2 hours, the longest headway counted), are
  finished with no figures: the page shows no figures for them rather than wrong ones. A quicker restart loses
  nothing. A gap in the publisher's own feed while the server polls it is not yet told apart from missing
  buses; the feed health report is where it should show.
- **The server fetches the URLs admins give**, for the feed test, polling and timetables. So that a stolen
  session cannot use it to reach the server's own network, such as a database beside it or a cloud's metadata
  service, a URL is fetched only if every address of its host is public: loopback, private, link-local,
  carrier-grade NAT, unique local IPv6, multicast and reserved ranges are refused, IPv4 inside IPv6 is judged by its
  IPv4 address, and the check is made before every request. Live feeds never follow a redirect; timetables follow
  up to five, never from HTTPS to HTTP, each checked like the first. Responses are capped (32 MB live, 256 MB
  timetables). The check resolves the host name and the HTTP client resolves it again, so a name whose answer
  changes in between (DNS rebinding) could still get past it; on a cloud machine, also require tokens for the
  metadata service and block it from the server's process. Tests and local development, which serve feeds from
  the same machine, set the system property `rearview.feeds.allowPrivateHosts=true`.
- **Admin accounts:** the first admin is created at first start from the server console (`serve --store DIR`
  asks for one when there is none; `create-admin` adds one to a store no server is using). The password is read
  at the console, never from an argument, and needs at least 12 characters. Passwords are stored as PBKDF2 with
  HMAC-SHA-256 hashes of 600,000 rounds (OWASP's figure for it) and a salt of their own; the rounds are stored
  with each hash, so they can be raised later. Signing in as a name that has no account costs the same hash, so
  timing does not tell which names exist.
- **Sessions:** signing in returns a random 256-bit token, sent back as `Authorization: Bearer` on every admin
  request. A header, not a cookie, so a browser never sends it by itself and another site cannot act for a
  signed-in admin. A session ends after 30 minutes unused, 12 hours after sign-in, or on sign-out; sessions are
  held in memory, only as SHA-256 hashes of their tokens, so a restart signs everyone out. Every path under
  `/api/admin` other than signing in answers 401 without a live session, before any controller runs, also for
  paths that do not exist. Every admin answer, the sign-in with its new token included, is marked
  `Cache-Control: no-store`. A test reads the server's route table and sends every admin endpoint, as found
  there, requests with no token, a malformed one, an unknown one and a signed-out one, and checks each is
  refused and changed nothing; another checks that every endpoint outside `/api/admin` only reads.
- **Failed sign-ins:** after five in a row for one name it is locked for a minute, doubling with each further
  failure up to 15 minutes (429 with `Retry-After`). Names without accounts are locked the same way. A name no
  account could have (the rule for names is public) is refused at once and never remembered, so long made-up names
  cannot fill memory. A password check costs a fraction of a second of CPU on purpose, so at most two run at once;
  a sign-in that cannot start one within two seconds is told the server is busy (429, `Retry-After: 1`), not
  counted as a failure, and polling and the API keep their CPU. The server must sit behind HTTPS, as passwords and
  tokens cross the network.
- **Keys** are encrypted in storage with a master key that comes from the server's environment
  (`REARVIEW_MASTER_KEY`, or a git-ignored `.env` file beside the server; `new-master-key` makes one) and is never
  stored with the data, so a copy of the store alone gives away no key. Each key is sealed with AES-256-GCM and a
  fresh random nonce, with the feed's id bound in, so a sealed key moved to another feed does not open; each also
  carries a fingerprint of the master key, so a server started with the wrong one refuses to start and says so
  rather than reporting damage. Without a master key the server still runs, and feeds that need a key wait. Keys
  are kept apart from the feeds' settings: the API never returns a key, and shows only whether one is set; feed
  fetch errors are worded with the URL that has no key, and the poller never follows a redirect, which could
  carry a key to another host. A key is held in memory as long as its feed is polled. Changing the master key
  means entering every feed's key again.
- **Licences differ per feed.** RearView shows a city only once its feed's licence notes are filled in, and each
  city's pages carry the credit its publisher asks for.

### Web

Next.js and MapLibre GL. The base map is OpenFreeMap's public Liberty style: no account, no key and no stated
request limit, with the attribution it requires shown by MapLibre from the style. It has no uptime promise, so the
style is a build setting (`NEXT_PUBLIC_MAP_STYLE_URL`) and can move to another provider or a self-hosted copy.

The browser only ever calls the web app's own `/api/...`. A route handler passes those requests to the server
named by `REARVIEW_API_URL`, read at run time, so there is no CORS to configure and the server need not be public.
It forwards only `Accept`, `Authorization` and `Content-Type`, passes back only the status, body and the headers
the pages use, never steps outside `/api`, rewrites a `Location` that points at the server into a path, and
answers 502 without naming the server when it cannot be reached. Both the web app and the server refuse a request
body over 64 KB with 413, whether or not its length is declared, before reading the rest; the largest body the API
takes, a feed's settings, is a few kilobytes. Every page is sent with headers that forbid other sites to frame
it (`frame-ancestors 'none'`, `X-Frame-Options: DENY`), so an admin page cannot be overlaid to trick a click, along
with `nosniff`, a referrer policy that sends other sites only the origin, and a permissions policy that turns off
camera, microphone and location. There is no script policy, as Next.js puts scripts inline in each page; HSTS is
for whatever terminates HTTPS in front of the app. MapLibre's Web Worker is copied into `public/`
before each build, because bundlers move MapLibre's module away from the worker file it expects beside it.

- **Cities:** the home page lists every city served, with a filter box, and shows each as a point on a map of
  India; choosing one fits the map to the area its stops cover. That area comes from the stops trips actually call
  at, leaving out stops no trip uses and positions that cannot be real (0, 0 or off the globe), so one stray depot
  or a missing position does not zoom the map out to half the country.
- **Routes and stops:** a city's page lists its routes, narrowed as a number or place is typed (numbers that start
  with what was typed first, so "5" finds 5 and 534 before 105), at most 80 at a time because big cities have
  thousands. A route's page draws each direction's stops as a line and lists them in order; the chosen direction
  and stop go in the address (`?way=1&stop=...`) so a view can be shared. Route and stop ids go in paths encoded,
  and the server lets an encoded slash through (`534%2FA`) so an id holding one stays one id; Spring matches and
  decodes paths segment by segment, so this cannot join or split a path around the admin guard, which a test checks.
- **Stop search:** a city's page has a "Your stop" box above its routes. A quarter of a second after typing
  pauses it asks the server's stop search, cancelling any search still in flight, and lists the best 8 stops,
  each linking to its stop page.
- **Stop:** `/city/{city}/stop/{stop}`, with no map, so it loads quickly on a slow connection. It lists every
  route that calls at the stop, one line per direction, with the usual wait for an arrival time and a weekday or
  weekend. The choice is kept in the address (`?at=08:40&day=weekday`), so a shared link asks the same
  question; with none there, the page asks about now on the city's clocks. The waits come from the stop's
  `/waits` endpoint, one request for every route, asked again only when the hour or the day type changes. A
  line links to the route's heatmap at this stop.
- **My stops:** a stop page's "Save to My stops" button keeps the stop's city, id and name in the browser's
  `localStorage` (`rearview.myStops`), newest first and at most 20. There is no account and nothing is sent to
  the server; clearing the browser's data forgets them. A browser that will not store anything still works,
  without keeping the list. The home page lists them above the cities, each with the shortest usual wait of
  any route there at this hour of a weekday or a weekend on its city's clocks: one `/waits` request per stop.
  Each answer is kept beside the saved stops (`rearview.stopFigures`, only for stops still saved), so when a
  figure cannot be fetched, or the list of cities cannot be loaded at all, the last one is shown with the hour it
  is for and when it was fetched ("5 min for 101 at 17:00 on a weekday, as of 30 Dec, 17:08").
- **Phones:** at 560 pixels wide or less, a page is one column that scrolls as a whole: the map takes the top
  42% of the screen and the panel follows it, instead of floating over the map and hiding half of it. The map
  then fits a route or a city with an even margin, as nothing covers it. Wherever the screen is that narrow or is
  touched with a finger (a coarse pointer), every link, button, field and map zoom button is at least 44 pixels
  tall. The map's credit links stay small, as MapLibre draws them.
- **Installing:** `src/app/manifest.ts` is served as `/manifest.webmanifest` and linked from every page. It
  opens the home page full screen (`standalone`), and its title-bar and splash colours are the header's ink and
  the page's paper, which a test reads from `globals.css` so the two cannot drift apart.
- **Icons:** the mark is a route as the map draws it, a line through three stops with the brand's orange dot in
  the middle. It is drawn with `next/og` at build time, so no image files are kept: `/icons/icon-192.png` and
  `/icons/icon-512.png` (rounded), `/icons/maskable-512.png` (full bleed, the whole mark inside the central circle
  80% wide that Android may cut it to, which a test checks), and Next.js's `/icon` for the browser tab and
  `/apple-icon` for the iPhone home screen (square, as iOS rounds it itself).
- **Service worker:** `public/sw.js`, registered only in a production build as `/sw.js?v=<build>`, the version
  set once per build in `next.config.ts` (or by `RV_VERSION`). Build files under `/_next/static`, icons and the
  map's worker come from the cache once fetched; pages come from the network and are kept for when there is
  none. Everything else goes to the network untouched: the API, other sites such as map tiles, anything but a
  GET, and Next.js's soft-navigation data. The admin area (`/admin`, `/api/admin`) is never read from or written
  to a cache, matched on the decoded, lower-case path so `/%61dmin` is caught too; a test loads `sw.js` in a
  sandbox and checks this for every page under `src/app/admin` and every admin endpoint the server's
  controllers map, so a new one cannot slip into a cache. Another checks the manifest against what Chrome asks
  before it offers to install (a name, standalone display, a start page in scope, 192 and 512 pixel icons and
  a maskable one), and that it lists only icons the app draws. A new release's worker clears the last release's caches when it takes over.
- **Updates:** the first visit after a release installs its worker, which then waits, so a page already open
  keeps the files and caches it started with. While one waits, a bar at the foot of the screen says a new version
  is ready; its Reload button tells the waiting worker to take over (`SKIP_WAITING`) and reloads that tab once it
  has. Nothing changes until it is pressed, or until every page of the old release is closed.
- **Offline page:** `/offline`, built ahead and kept by the worker when it installs, with every `/_next/static`
  file its HTML names. With no signal, a page that was never kept gets this page instead: it says so and still
  lists My stops with their last figures, as those live in the browser.
- **Lighthouse:** a CI job serves the production build, with the server behind it on the simulated city, and
  runs Lighthouse CI three times on the home page and a stop page with its mobile profile
  (`web/lighthouserc.json`). The median run must score 95 or more for accessibility (both score 100 today). For
  performance the plan's target is 90 (`docs/APP.md`), which neither page meets yet: the home page scores about
  64, held back by MapLibre's script work on a slow phone (almost 4 seconds blocking the main thread), and the stop
  page about 84. So CI fails below 50 and 75 respectively, which catches a page getting slower while the gap
  stays in view for Phase 13's low-data mode and JavaScript budget.
- **Install offer:** on the home page under My stops. Where the browser offers to install the app (Chrome on
  Android fires `beforeinstallprompt`), its banner is held back and an "Install RearView" button shown instead,
  used once. On an iPhone or iPad, which offer no such button, it gives Safari's Share → Add to Home Screen steps.
  Once installed, or when the page is already open as the app, it shows nothing.
- **Wait heatmap:** at the chosen stop, a weekday × hour grid of the typical wait or the worst week's wait, over the
  last 1, 4, 12 or 26 weeks, in the city's own hours. Weekdays run across and hours down, so it fits a phone.
  Waits fall in five bands (under 5, 5–10, 10–20, 20–30, 30 minutes or more) shaded in one blue, darker for
  longer; the shades are steps of a checked ramp whose lightness rises visibly at each step and whose lightest
  still stands out from the card. Five, not more, because one hue cannot keep more steps apart at a glance. An
  hour with nothing measured is an outline, never a shade, so it cannot pass for a short wait. Hovering or
  tapping a cell shows its figures (typical and worst-week wait, longest gap, against the timetable, buses seen
  and in how many of the weeks), and the same figures are in a table for screen readers and anyone who cannot
  tell the shades apart.
- **Replay:** a route's buses over two hours of a chosen day and hour, in the city's own time, on a time slider
  that plays at 10 to 120 times real speed. Between two pings a bus moves in a straight line; across a gap of more
  than two minutes it is left off the map, because the feed lost it and a drawn path would be invented. The
  route's pings come from the route index the ping stores already keep, so one read serves every bus.
- **Live:** on a city's and a route's map, every bus that reported its position in the last five minutes, asked
  for again every 15 seconds while the page is in view and not at all while it is hidden. A position over a
  minute and a half old is drawn faded. A switch hides them, and the page says they are context only: no figure
  shown anywhere is taken from them.
- **Under the hood:** `/under-the-hood`, linked from every page's header. It says how a position travels through
  Sediment (log, memtable, level-0 file, compaction) and shows the engine's own counters, asked for again every 5
  seconds while the page is in view: files and bytes per level as a table with a bar on one linear scale, write
  and space amplification, the share of table files Bloom filters skipped, the share of block reads the block
  cache answered, writes held back, and flushes and compactions since the page was opened. A server that keeps
  its data in memory says so instead.
- **Credit:** every city's pages (the city, its routes and their replays) end with the publisher's credit and
  the licence note the admin entered for its feed, then say that RearView is independent and unofficial, not run
  by or for that publisher or any transport authority. The home page says the same before any city is chosen.
- **Admin:** `/admin`, kept out of search engines. A sign-in form, then every feed with its state in words and a
  mark whose shape differs by state, refreshed every 15 seconds. A feed's page edits its settings (a key left
  empty keeps the stored one; a key is never shown), tests the connection before or after saving, pauses and
  removes it, and shows its health report. The session token is kept in the tab's sessionStorage and sent in the
  Authorization header by the page itself, so it is gone when the tab closes and another site cannot use it; any
  401 clears it and asks for the sign-in again.

### Deployment

The server needs an always-on process and a persistent disk, so it cannot run on serverless functions. It runs as
a container with a mounted volume on a small VM, beside the web app's container; `compose.yaml` runs both, and
[DEPLOY.md](DEPLOY.md) says how.

- **Server image** (`Dockerfile`): built with Maven on JDK 17, run on the JRE 17 image as the jars and their
  dependencies on a class path, not one repackaged jar. Only the modules the server uses go in (no RocksDB or
  Postgres). The JVM is the container's first process, so SIGTERM reaches it and Spring closes the store.
- **Web image** (`web/Dockerfile`): Next.js's standalone output, a `server.js` with only the files it needs, run on
  Node 22. No `.env` file reaches the build, since standalone output copies them.
- **Volume:** one, at `/data`, with the store at `/data/rearview`. It holds everything RearView keeps except the
  master key, which comes from the environment.
- **Exposure:** only the web app is published, on the machine's loopback address for an HTTPS proxy; the server
  is reachable only over the project's own network. Both containers run as their own users, with read-only
  filesystems apart from `/tmp` and `/data`, no Linux capabilities, and base images pinned by digest.
- **Backups** stop the server for a moment and copy the volume. Tables never change once written, so a later
  version could copy the files the current manifest lists while the server runs.

CI builds both images, starts them, waits until both report healthy, and checks the API answers through the web
app and that the server publishes no port.

---

## Testing strategy

| Layer | How |
| --- | --- |
| Units | JUnit 5 tests for each format and component |
| Model-based | random operation sequences, seeded, run against Sediment and a `TreeMap` reference; results must match |
| Crash | the same sequences on `SimStorage`, crashing at random points; after reopening, every acknowledged synced write is present and nothing else is invented |
| Corruption | flipped bytes in WAL and SSTable files must be reported as corruption, never returned as data |
| Negative controls | deliberately planted bugs (skipping fsync, ignoring a checksum, dropping a tombstone too early) must make the tests above fail; this proves the tests can catch them |
| Soak | a 20-minute write stream on real disk each night, checked against a model, with a bound on disk use and a check that it does not grow over the run |

## Evaluation (Phase 9)

The same recorded workload, replayed as fast as each store takes it and at 100× feed speed through `PingStore`,
on Sediment, RocksDB (RocksJava, with Sediment's exact key layout) and Postgres (one row per ping, keyed by feed,
vehicle and time, with an index on route and time). The report gives ingest throughput, p50 and p99 latency for
each query type, Sediment's write amplification and stalls, disk use, recovery time after a crash,
and the hardware used. Where RocksDB is faster, the report says so and explains why. The results are in
[EVALUATION.md](EVALUATION.md).

`rearview-bench` does the replay. `workload` records a simulated city in the recorder's own format (by default
300 routes, about 5,500 buses, two morning hours polled every 10 s), so every store is given the very same
bytes; a real feed's recordings replay the same way. `replay` runs them through the same `Ingester` the server
uses into an empty store, times each snapshot's write, then asks random bus-track (one hour) and route (15
minutes) queries of the data just written. All three stores run equally durable: each write is in the store's
log when it returns but not forced to disk, as RearView runs Sediment (RocksDB's default writes; Postgres with
`synchronous_commit = off`). Postgres is used only in its own `rearview_bench` schema, at a URL from the
environment that must not hold a password. `compare` does both steps for several stores in turn, one recording
for all of them, and prints a single table. The on-demand `Benchmark` workflow runs it on one GitHub runner with
a Postgres service beside it, so all three stores are measured on the same machine, and puts the table and the
machine's description in the run's summary.

`recovery` measures crash recovery. A child JVM opens the store as RearView runs it, writes polls of 1,000 buses
and halts without closing, as a killed process would; the bench then times reopening the store, which replays
the write-ahead log, and reads every bus's track to count lost pings. It runs Sediment with its default 4 MB
memtable and with a 64 MB one, RocksDB's default write buffer, so the two engines can be compared on the same
amount of log. This is a crashed process, not a power cut: what the store had handed to the operating system
survives, so it shows recovery time and correctness of replay, not what an unsynced log can lose.

The same module holds JMH microbenchmarks, so a change to one inner loop can be measured on its own. `HotPaths`
times the engine's pieces on ping keys: Bloom filter hits and misses, a memtable add and get, a seek inside one
data block, and a ping's encode and decode. `EngineOps` times whole operations on a Sediment on disk holding an
hour of 1,000 buses: a 100-ping snapshot write, a point get that hits or misses, and a 15-minute bus track and
route window. A test runs each once and checks its answer, so a benchmark cannot quietly measure the wrong thing.

## Key decisions

| Decision | Chosen | Alternatives | Why |
| --- | --- | --- | --- |
| Storage structure | LSM tree | B+ tree | The workload is a steady stream of appends read back as time ranges |
| Engine language | Java 17 | Rust, C++ | The rest of the stack is Java and it is the language I know best; GC pauses are measured, not ignored |
| Compaction | Leveled | Size-tiered | Lower space and read amplification for range scans; more write amplification, which is measured |
| Expiry | Compaction filter | Delete jobs | Expiry adds no extra writes and the engine stays generic |
| Comparison | Same interface, three backends | Comparing published numbers | Same hardware, same workload, same code path |
| Crash testing | Simulated storage with seeds | Killing processes | Thousands of reproducible crashes per minute |

## Open questions (answered per feed by its health report and licence)

1. How many vehicles does the feed report, how often, and how many pings have a trip id?
2. Does the feed include trip updates, or only vehicle positions?
3. How current is the static schedule, and does it match the trip ids in the live feed?
4. What do the publisher's terms allow for storing the feed and publishing figures derived from it?
5. Which Indian cities publish a GTFS-Realtime feed at all? RearView's reach is set by this answer, which is
   checked for each city rather than assumed.
