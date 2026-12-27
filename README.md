# RearView

[![CI](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml/badge.svg)](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml)

**How reliable is your Delhi bus, really?**

Delhi publishes where its buses are right now. RearView keeps that history and answers the question a live
tracker cannot: *if I reach my stop at 8:40 on a weekday, how long will I usually wait, and how bad is a bad
day?*

It is built on **Sediment**, an LSM-tree storage engine written from scratch for this project.

> Status: Sediment now compacts: leveled compaction with snapshot-aware garbage collection, a compaction filter, age-based rewrites and write stalls, all crash-, model- and soak-tested (Phase 4 done). Next: recording the live feed once the API key is in (Phase 1), and storing pings in Sediment (Phase 5). See the [roadmap](docs/ROADMAP.md).

## Two parts

| Part | What it is |
| --- | --- |
| **Sediment** (`sediment/`) | A key-value storage engine in Java with no dependencies outside the JDK: write-ahead log, memtable, SSTables with Bloom filters, leveled compaction, snapshots. Tested with seeded crash simulation and a reference model. |
| **RearView** (`rearview-*`, `web/`) | Records Delhi's live bus feed into Sediment and turns it into wait-time figures per route, stop, weekday and hour, with a map, replay and a live view of the engine at work. |

## Who it is for

Daily bus commuters deciding when to leave, and people who study or report on bus service in Delhi. It is not a
live arrival-time app. Details and the assumptions still to test: [docs/USERS.md](docs/USERS.md).

## Docs

- [Users and problem](docs/USERS.md)
- [Architecture and design](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Development workflow](docs/WORKFLOW.md)

## Data

Bus data comes from the Delhi [Open Transit Data](https://otd.delhi.gov.in/) portal. RearView is an independent
project. It is not affiliated with the Transport Department of Delhi, DTC or DIMTS, and its figures are not
official.
