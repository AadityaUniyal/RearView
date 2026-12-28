# RearView

[![CI](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml/badge.svg)](https://github.com/AadityaUniyal/RearView/actions/workflows/ci.yml)

**How reliable is your bus, really?**

Cities like Delhi publish where their buses are right now. RearView keeps that history and answers the question a live
tracker cannot: *if I reach my stop at 8:40 on a weekday, how long will I usually wait, and how bad is a bad
day?*

It is built on **Sediment**, an LSM-tree storage engine written from scratch for this project.

> Status: Sediment now compacts: leveled compaction with snapshot-aware garbage collection, a compaction filter, age-based rewrites and write stalls, all crash-, model- and soak-tested (Phase 4 done). Next: feeds for any city, added by an admin, with a simulator for development (Phase 1). See the [roadmap](docs/ROADMAP.md).

## Two parts

| Part | What it is |
| --- | --- |
| **Sediment** (`sediment/`) | A key-value storage engine in Java with no dependencies outside the JDK: write-ahead log, memtable, SSTables with Bloom filters, leveled compaction, snapshots. Tested with seeded crash simulation and a reference model. |
| **RearView** (`rearview-*`, `web/`) | Records the live bus feeds of the cities an admin adds into Sediment and turns it into wait-time figures per route, stop, weekday and hour, with a map, replay and a live view of the engine at work. |

## Who it is for

Daily bus commuters deciding when to leave, and people who study or report on bus service in their city. It is not a
live arrival-time app. Details and the assumptions still to test: [docs/USERS.md](docs/USERS.md).

## Docs

- [Users and problem](docs/USERS.md)
- [Architecture and design](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Development workflow](docs/WORKFLOW.md)

## Data

Bus data comes from each city's own published feeds, added by an admin and used under each publisher's licence;
for Delhi that is the [Delhi Transport Stack](https://delhi.transportstack.in/) portal. RearView is an
independent project. It is not affiliated with any transport department or bus operator, including the Transport
Department of Delhi, DTC or DIMTS, and its figures are not official.
