# Roadmap

Each checkbox is one small step and one commit. A step is done when its tests pass locally and in CI; then it is
committed and pushed to `main` (see [WORKFLOW.md](WORKFLOW.md)). Every phase ends with something that runs.

RearView works with any city's GTFS and GTFS-Realtime feeds. An admin adds each feed, with its key and licence,
through the web app, so building RearView needs no key: a simulator generates feeds, faults included, from a
static GTFS. Real feeds are added when RearView is deployed (Phase 10), and RearView claims only the cities it
has feeds for.

## Phase 0: Foundations

- [x] Ignore build output, secrets and recorded data
- [x] Describe the problem and target users ([USERS.md](USERS.md))
- [x] Design the engine and the application ([ARCHITECTURE.md](ARCHITECTURE.md))
- [x] Plan the phases (this file)
- [x] Write the development workflow ([WORKFLOW.md](WORKFLOW.md))
- [x] README
- [x] Maven parent and the `sediment` module, with unsigned byte comparison and its tests
- [x] CI: build and test on every push

**Ends with:** a green CI badge on an empty but real engine module.

## Phase 1: Feeds

- [x] `rearview-server` module with a `Feed` record: id, city, agency, static GTFS URL, live feed URL, how the
      key is sent, licence note, status
- [x] Parse GTFS-Realtime vehicle positions with the official bindings
- [x] Read a static GTFS zip: routes, stops, trips and stop times
- [x] Feed simulator: GTFS-Realtime snapshots generated from a static GTFS, with seeded gaps, duplicates,
      missing trip ids and clock skew, and the true arrival times it used
- [x] Poller per feed, with its own interval, timeout, backoff and request limit
- [x] Recorder: save each raw snapshot to `recordings/<feed>/` (compressed, git-ignored)
- [x] Feed health report: vehicles per snapshot, seconds between a vehicle's pings, share with trip ids,
      duplicates, and how many live trip ids the static GTFS matches
- [x] `docs/DATA.md`: what a feed must provide, and how each feed's licence is recorded

**Ends with:** a pipeline that polls, records and grades any GTFS-Realtime feed, tested on simulated feeds.

## Phase 2: Sediment, part 1 (write-ahead log and memtable)

- [x] `Storage` interface and `DiskStorage`
- [x] `SimStorage` with tracking of synced bytes and a seeded `crash()`
- [x] Varint and fixed-width encoding helpers
- [x] WAL writer: framed records with CRC32C
- [x] WAL reader: stops cleanly at a torn or corrupt tail
- [x] Tests: torn tail at every byte offset of the last record
- [x] Internal keys (user key, sequence, type) and their ordering
- [x] Memtable on a skip list, with tombstones
- [x] `WriteBatch` and its encoding
- [x] `Sediment.open`, `put`, `get`, `delete`, `write`, `close`, backed by WAL and memtable
- [x] Recovery: replay the WAL on open
- [x] `SyncMode` options
- [x] Model-based test against `TreeMap`, seeded
- [x] Crash test: random crashes on `SimStorage`, then check the durability contract
- [x] Negative control: skipping fsync must make the crash test fail

**Ends with:** a durable in-memory key-value store whose crash behaviour is tested.

## Phase 3: Sediment, part 2 (SSTables and manifest)

- [x] Lock file, so only one process can open a database directory at a time
- [x] Data block builder with prefix compression and restart points
- [x] Data block reader with binary search over restart points
- [x] Block checksums and a corruption error
- [x] Bloom filter, with a test of its false-positive rate
- [x] SSTable writer: blocks, filter, index, footer
- [x] SSTable reader: point lookup and iterator
- [x] Manifest: version edits, `CURRENT`, atomic replacement
- [x] `get` across memtables and SSTables
- [x] Flush the immutable memtable to a level-0 SSTable in the background
- [x] Delete WAL files once their data is flushed
- [x] Merging iterator and `scan` with snapshots
- [x] Recovery from manifest plus WAL
- [x] Crash tests extended to crashes during flush
- [x] Corruption tests: flipped bytes are reported, never returned

**Ends with:** data larger than memory, persisted in sorted files.

## Phase 4: Sediment, part 3 (compaction)

- [x] Level targets and the choice of what to compact
- [x] Level 0 to level 1 compaction
- [x] Compaction between deeper levels
- [x] Drop versions no snapshot needs; drop tombstones only at the bottom level
- [x] `CompactionFilter` hook
- [x] Rewrite files left untouched too long, so dropped versions and filtered data in quiet levels are reclaimed
- [x] Write stalls when level 0 is too full
- [x] Metrics: write and space amplification, files and bytes per level
- [x] Crash tests extended to crashes during compaction
- [x] Negative control: dropping tombstones early must make the model test fail
- [x] Nightly soak run in CI

**Ends with:** a complete engine that holds its size steady under a long write stream.

## Phase 5: Ingest into storage

- [x] `rearview-core` module: `Ping` and its binary encoding
- [x] Key encoding for the four key spaces, each starting with the feed id, with ordering tests
- [x] `PingStore` interface
- [x] `SedimentPingStore`
- [x] Ingest: one atomic batch per snapshot, unchanged pings skipped
- [x] Retention per feed through a `CompactionFilter`
- [x] Replay recorded or simulated snapshots into the store at a chosen speed
- [x] `RocksDbPingStore` and `PostgresPingStore`, with the same tests

**Ends with:** several simulated feeds stored continuously in Sediment, side by side.

## Phase 6: Reliability

- [x] Static GTFS: service calendars, and reloading when the publisher updates it
- [x] Stop arrival detection within a distance threshold
- [x] Headways per route, direction and stop
- [x] Average and excess wait
- [x] Hourly summaries with a watermark
- [x] Late pings mark their hour for recomputation
- [x] Check detected arrivals against the simulator's true arrival times
- [x] Fill stops passed between pings by interpolating along the route, measured with the same check
- [x] Tie buses that give no trip to a scheduled trip by their stop visits, measured with the same check

**Ends with:** wait figures whose error against known arrivals is measured.

## Phase 7: REST API

- [x] Spring Boot web layer and `/api/health`
- [x] Routes and stops endpoints
- [x] Reliability endpoint
- [x] Vehicle track endpoint
- [x] Live endpoint
- [x] Engine stats endpoint
- [x] Every public endpoint scoped to a city
- [x] Admin sign-in: the first admin is created at first start, passwords use a slow hash, sessions expire
- [x] Feed admin API: add, edit, test, pause and remove a feed, with validation
- [x] Feed keys encrypted at rest with a master key from the environment, never returned by the API or logged
- [x] API tests, including that every admin endpoint refuses a request without a session
- [x] Live reliability for admin-added feeds: detect arrivals and finish each hour's summaries as pings come in,
  recompute hours that late pings change, and advance the watermark, so the reliability endpoint fills in

## Phase 8: Web app

- [x] Next.js app with the MapLibre map
- [x] City picker
- [x] Route and stop picker
- [x] Reliability heatmap
- [x] Replay page
- [x] Live context layer
- [x] Under the hood page
- [x] Admin pages: feed list, add and edit form with a connection test, feed health report
- [x] Each city's pages credit its feed's publisher as the licence asks, and state that RearView is unofficial

## Phase 9: Benchmarks and evaluation

- [x] `rearview-bench` module with workload replay
- [x] JMH microbenchmarks for the engine's hot paths
- [x] Sediment vs RocksDB vs Postgres on the same recordings
- [x] Crash recovery time
- [x] `docs/EVALUATION.md` with results, hardware and what lost
- [x] Block cache for Sediment
- [x] Measure the block cache against the numbers above
- [x] Block cache counters on the Under the hood page

## Phase 10: Deploy and validate with users

- [x] Container image and volume layout
- [x] Security review of the admin sign-in and key storage
- [x] Both images build, start and answer on ARM as well as x86, checked in CI
- [ ] HTTPS in front of the web app, with its certificate obtained and renewed on its own
- [ ] A step-by-step guide to running RearView on an Oracle Cloud Always Free VM with a DuckDNS name
- [ ] Deploy the server and web app
- [ ] Monitoring of ingest lag per feed and disk use
- [ ] Add the first real feed through the admin pages and record its health report in `docs/DATA.md`
- [ ] Check arrivals by hand against a replayed trip for 3 routes of that feed
- [ ] Interviews from [USERS.md](USERS.md), with results recorded there
- [ ] Changes from the interviews

## Phase 11: Stop-first answers

The app is built around one screen: a commuter's stop, and how long they usually wait there. Why and how are in
[APP.md](APP.md).

- [x] Stops endpoint for a whole city, with search by stop name
- [x] Endpoint for the routes that serve a stop
- [x] Endpoint for a stop's usual waits in one hour of a weekday or weekend, every route in one answer
- [x] Stop search box on the city page
- [x] Stop page: every route at the stop, with the usual wait for a chosen arrival time and weekday or weekend
- [x] "If I arrive at" time picker on the stop page, kept in the page's URL so a link can be shared
- [x] Save a stop to "My stops" in the browser, with no account
- [x] "My stops" on the home page, each with its wait for the current time of day
- [x] Mobile layout for the city, route and stop pages: one column, tap targets of at least 44 pixels

**Ends with:** a commuter goes from the home page to their stop's 8:40 weekday wait in two taps.

## Phase 12: Installable app

- [x] Web app manifest with name, colours and start page
- [x] App icons, including a maskable icon
- [x] Service worker that serves the app's pages and assets from cache, and never caches the admin area
- [x] Saved stops' figures cached for offline use, with the time they were fetched shown
- [x] Offline page for anything not in the cache
- [x] Install button on Android, and "Add to Home Screen" instructions for iPhone
- [x] A new version is offered on the next visit, without breaking a page already open
- [x] Web tests that check the manifest and that the service worker skips the admin area
- [x] Lighthouse in CI on the home and stop pages, with performance and accessibility budgets

**Ends with:** RearView installs on an Android phone, opens full screen, and shows saved stops with no signal.

## Phase 13: Built for India

- [ ] All page text moved into one messages file
- [ ] Hindi translation, with a language switch kept in the browser
- [ ] Low-data mode: on when the browser asks to save data, the map stays off until asked for
- [ ] JavaScript size budget for each page, checked in CI
- [ ] Accessibility audit with axe in the web tests, and the fixes it finds
- [ ] Large-text and high-contrast check of the stop page

**Ends with:** the stop page works in Hindi on a slow connection within its size budget.

## Phase 14: Stops near me

- [ ] Compact stop list for a city, downloaded once and cached
- [ ] Nearest stops found in the browser from the phone's location, which is never sent to the server
- [ ] `Permissions-Policy` allows location for RearView's own pages only, recorded in [SECURITY.md](SECURITY.md)
- [ ] A clear message when location is refused or unavailable, with stop search offered instead

**Ends with:** a commuter standing at a stop sees it at the top of the list without typing.

## Phase 15: Play Store

- [ ] Digital Asset Links file served from `/.well-known/assetlinks.json`
- [ ] Trusted Web Activity project made with Bubblewrap, with its signing key kept out of the repository
- [ ] Store listing text and screenshots, stating that RearView is unofficial
- [ ] Release on the Play Store (the project owner creates the Play Console account and accepts its terms)

**Ends with:** RearView can be installed from the Play Store, running the same code as the website.

## Phase 16: Prove it

- [ ] Anonymous daily counts of visits, installs and saved stops, kept on RearView's own server, with no cookies
      or IDs
- [ ] Feedback link on every page
- [ ] Usability test with 5 commuters, with results recorded in [APP.md](APP.md)
- [ ] Changes from the usability test

**Ends with:** measured answers to the questions in [APP.md](APP.md#how-we-will-know-it-worked).

## Later: replication

Replicating ingest with Raft, so a node can die without losing pings, is a separate project built on Sediment.
