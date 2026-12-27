# Roadmap

Each checkbox is one small step and one commit. A step is done when its tests pass locally and in CI; then it is
committed and pushed to `main` (see [WORKFLOW.md](WORKFLOW.md)). Every phase ends with something that runs.

Phase 1 needs an Open Transit Data API key, which only the project owner can register for. Sediment
(Phases 2–4) does not depend on the feed, so it goes ahead while the key is pending.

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

## Phase 1: Data reconnaissance

- [ ] Register for the API key; read and record the portal's terms in `docs/DATA.md`
- [ ] `rearview-server` module with a poller that fetches the feed and logs its size and timestamp
- [ ] Recorder: save each raw snapshot to `recordings/` (compressed, git-ignored)
- [ ] Parse snapshots with the GTFS-Realtime bindings
- [ ] Feed report: vehicles per snapshot, seconds between a vehicle's pings, share with trip ids, duplicates
- [ ] Load the static GTFS and check how many live trip ids it matches
- [ ] Record at least 3 weekdays and write the findings into `docs/DATA.md`, answering the open questions in
      [ARCHITECTURE.md](ARCHITECTURE.md)

**Ends with:** real numbers for feed rate and quality, which set the targets in [USERS.md](USERS.md).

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
- [ ] Negative control: dropping tombstones early must make the model test fail
- [ ] Nightly soak run in CI

**Ends with:** a complete engine that holds its size steady under a long write stream.

## Phase 5: Ingest into storage

- [ ] `rearview-core` module: `Ping` and its binary encoding
- [ ] Key encoding for the four key spaces, with ordering tests
- [ ] `PingStore` interface
- [ ] `SedimentPingStore`
- [ ] Ingest: one atomic batch per snapshot, unchanged pings skipped
- [ ] Retention through a `CompactionFilter`
- [ ] Replay recorded snapshots into the store at a chosen speed
- [ ] `RocksDbPingStore` and `PostgresPingStore`, with the same tests

**Ends with:** the live feed stored continuously in Sediment.

## Phase 6: Reliability

- [ ] Static GTFS loader: routes, stops, trips, stop sequence
- [ ] Stop arrival detection within a distance threshold
- [ ] Headways per route, direction and stop
- [ ] Average and excess wait
- [ ] Hourly summaries with a watermark
- [ ] Late pings mark their hour for recomputation
- [ ] Check arrivals by hand against a replayed trip for 3 routes

**Ends with:** wait figures for real routes, checked by hand.

## Phase 7: REST API

- [ ] Spring Boot web layer and `/api/health`
- [ ] Routes and stops endpoints
- [ ] Reliability endpoint
- [ ] Vehicle track endpoint
- [ ] Live endpoint
- [ ] Engine stats endpoint
- [ ] API tests

## Phase 8: Web app

- [ ] Next.js app with the MapLibre map
- [ ] Route and stop picker
- [ ] Reliability heatmap
- [ ] Replay page
- [ ] Live context layer
- [ ] Under the hood page
- [ ] Footer credits Delhi Open Transit Data and states that RearView is unofficial

## Phase 9: Benchmarks and evaluation

- [ ] `rearview-bench` module with workload replay
- [ ] JMH microbenchmarks for the engine's hot paths
- [ ] Sediment vs RocksDB vs Postgres on the same recordings
- [ ] Crash recovery time
- [ ] `docs/EVALUATION.md` with results, hardware and what lost

## Phase 10: Deploy and validate with users

- [ ] Container image and volume layout
- [ ] Deploy the server and web app
- [ ] Monitoring of ingest lag and disk use
- [ ] Interviews from [USERS.md](USERS.md), with results recorded there
- [ ] Changes from the interviews

## Later: replication

Replicating ingest with Raft, so a node can die without losing pings, is a separate project built on Sediment.
