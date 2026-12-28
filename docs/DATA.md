# Data

RearView stores the live bus feeds of the cities an admin adds. This file says what a feed must provide, how
each feed's licence is recorded, how snapshots are stored, and what the feed health report measures. Figures
for a real feed are added here once that feed runs (Phase 10 of the [roadmap](ROADMAP.md)).

## What a feed must provide

| Needed | Why |
| --- | --- |
| A static GTFS zip with `routes.txt`, `stops.txt`, `trips.txt` and `stop_times.txt` | Stops and timetables to detect arrivals against |
| A GTFS-Realtime feed of vehicle positions, as whole snapshots (`FULL_DATASET`) | Where each bus is; differential feeds are flagged in the health report |
| For each vehicle: a vehicle id or label, and a position | Pings without either are dropped and counted |
| Strongly wanted: the trip id, and the vehicle's own timestamp | Without a trip id a bus is placed on a trip only from the stops it passes and when, which fails where routes share a road; without a timestamp it is left out of the timing figures |

The feed is fetched over HTTP or HTTPS. Its key, if it needs one, goes in a query parameter or a header, as the
admin sets for that feed. Redirects are not followed, because one could carry the key to another host; the
admin updates the URL instead.

## Licences

Every publisher's licence is different, and RearView does not assume any of them. For each feed the admin
records:

- what the licence allows: storing the feed, keeping it for how long, and publishing figures derived from it;
- the credit line the publisher asks for;
- where the licence text is, and the date it was read.

A city is shown to users only once these are filled in (Phase 7), and its pages carry that credit line.
RearView states on every page that it is unofficial and not affiliated with any transport department or
operator.

## Known feeds

| City | Portal | Checked | Notes |
| --- | --- | --- | --- |
| Delhi | [Delhi Transport Stack](https://delhi.transportstack.in/) (formerly Open Transit Data) | 2026-12-28 | The bus GTFS-Realtime feed is listed as free and open, with an API key from registering and subscribing. Its page says cluster buses are included and DTC buses will follow. The licence and access instructions are PDFs that have not been read yet; nothing here says what they allow. |

Other Indian cities are added to this table only after their feed has been found and checked. None is assumed.

## Recordings

Raw snapshots are saved to `recordings/<feed id>/<yyyy-MM-dd>/<HH>.rvr`, one file per UTC hour, which git
ignores. Each snapshot is a frame:

```text
[magic "RVR1" u32][payload length u32][crc32c of payload u32][payload]
payload = gzip of [fetched at, ms since 1970 u64][snapshot length u32][snapshot bytes]
```

The reader stops at the first damaged frame and counts it, so a crash during a write loses only that snapshot.
Recordings are not fsynced. Whether recordings may be shared depends on the feed's licence, so they are never
committed.

## Feed health report

Produced from snapshots as they are polled, or from recordings with `report`:

| Figure | Meaning |
| --- | --- |
| vehicles per snapshot | distinct vehicles in one snapshot: min, median, max |
| bad positions | vehicle entities with an impossible position or exactly 0, 0 (a GPS unit with no fix) |
| listed twice in a snapshot | pings naming a vehicle already listed in the same snapshot |
| pings with a trip id | share that name a trip |
| seconds between reports | between a vehicle's consecutive distinct timestamps; gaps over 10 minutes count as a break in service |
| report age when first seen | from a report's timestamp to the first fetch that saw it: how stale the feed is, plus the polling interval |
| reports from the future | stamped more than 30 s after the fetch that saw them: vehicle clocks running fast |
| live trip ids found in the static GTFS | if low, the timetable is out of date or uses different ids |
| static GTFS problems | rows the reader skipped, by kind |

The report also gives plain warnings when a figure would limit what RearView can say for that city.

## Simulated feeds

`simulate` and `poll-simulated` run a made-up city with set fault rates: lost reports, vehicles listed twice,
vehicles without a trip id, reports without a GPS fix, and clock skew. These rates were chosen for testing.
They are not measurements of any real feed, and the simulator's figures must never be presented as one.
