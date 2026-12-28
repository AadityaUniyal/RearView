# Who RearView is for

Every statement about users below is a **hypothesis** until the interviews in Phase 10 of the
[roadmap](ROADMAP.md) confirm or reject it. Results of those interviews get recorded at the end of this file,
including the ones that go against the idea.

## The problem

Some Indian cities publish the live position of their buses as a GTFS-Realtime feed; Delhi does through the
[Delhi Transport Stack](https://delhi.transportstack.in/) portal (formerly Open Transit Data). RearView takes any
such feed, added by an admin. A live feed only answers *"where is the bus now?"*. Each poll replaces the last one, so the history needed to answer *"how reliable is this bus, usually?"*
is thrown away unless someone keeps it.

RearView keeps it, and turns it into answers about reliability.

## Primary user: the daily bus commuter

- **Who:** someone who takes the same Delhi bus route at roughly the same time most days, for example a student
  travelling to a college campus or a worker on a fixed shift.
- **The question they have:** *"If I reach my stop at 8:40 on a weekday, how long will I usually wait, and how
  bad is a bad day?"*
- **What they do today:** guess from experience, or check a live tracker such as the
  [Chartr](https://chartr.in/products/transport-stack/) app when they are already at the stop. A live tracker
  helps in the moment, but it cannot tell them the best time to leave home.
- **What RearView gives them:** for a route and stop, the typical and worst-case wait by hour of day and weekday,
  built from what the buses actually did.

## Secondary user: researchers, journalists and civic groups

- **Who:** people studying or reporting on bus service quality in Delhi.
- **The question they have:** *"Which routes and corridors are unreliable, at which hours, and is it getting
  better or worse?"*
- **What they do today:** collect the feed themselves for a study period. A
  [2021 study of Delhi bus reliability](https://www.sjsutst.polsl.pl/archives/2021/vol111/169_SJSUTST111_2021_Tarar_Mukherjee_Rao.htm)
  worked this way. That gives a one-off snapshot, not an archive that keeps growing.
- **What RearView gives them:** a continuously updated, queryable history, with the method for every number
  written down.

## Who RearView is not for

- **Anyone who wants a live arrival time.** That problem already has good answers (Chartr and others).
  RearView shows live positions only as context, never as its main feature.
- **Transit operators who need official performance figures.** RearView is an independent project built on
  public data. It is not affiliated with the Delhi Transport Department, DTC or DIMTS, and its numbers are not
  official.

## What success means

| For | Measure | Target, to be set after the Phase 1 data reconnaissance |
| --- | --- | --- |
| Data | Share of active buses whose pings are kept with no gaps longer than 2 poll intervals | to be set |
| Product | Routes with enough history (at least 4 weeks) to show a reliable wait estimate | to be set |
| Commuters | Interviewed commuters who say a wait estimate would change when they leave home | at least 3 of 5 |
| Engine | Sustained ingest rate compared with the feed's own rate | at least 100× headroom |

## Interview plan (Phase 10)

1. Talk to 5 people who ride the same Delhi bus route at least 3 days a week.
2. Ask about the last time a bus made them late, what they did about it, and what they check before leaving.
3. Only then show RearView's view for their own route and stop, and ask what decision, if any, it would change.
4. Talk to at least one person who works with transport data, and ask what is missing from the data they have.

## Interview results

None yet.
