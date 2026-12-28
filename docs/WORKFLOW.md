# Development workflow

## One step, one commit, one push

RearView is developed on `main`, in small steps taken from [ROADMAP.md](ROADMAP.md).

1. Pick the next unchecked step in the current phase.
2. Write the code and its tests together. A step without a test is not finished, except for documentation.
3. Run the build locally: `mvn -q verify`.
4. Commit only when it passes, then push to `main`.
5. Tick the step in [ROADMAP.md](ROADMAP.md) in the same commit.
6. If CI fails after a push, the next commit fixes it before any new work starts.

`main` must always build. Never push a commit that is known to fail.

## What makes a good commit here

- **Small and real:** one step, one idea. A reviewer should understand it from the diff alone.
- **Never padding:** no empty commits, whitespace-only commits or splitting one change in two to raise the
  count. Reviewers notice, and it makes the real history harder to trust.
- **Real dates:** commits keep the time they were made. History is never backdated or rewritten after a push.
- **Message:** one imperative sentence that says what changed, in plain words. Add a short body when the reason
  is not obvious from the diff.

```text
Stop WAL recovery cleanly at a torn final record

A crash can leave half a record at the end of the log. Recovery now truncates the file at the
last record whose checksum matches, instead of failing to open.
```

## Authorship

Every commit is authored and committed as `AadityaUniyal <aaditya.uniyal22@gmail.com>`. Check before the
first commit on a new machine:

```bash
git config user.name
git config user.email
```

## Secrets and data

- Feed keys are entered by an admin on the web app and stored encrypted. The master key that encrypts them is
  read from the `REARVIEW_MASTER_KEY` environment variable or a local `.env` file, which git ignores. Never put a
  feed key or the master key in code, tests, logs, recordings or commit messages. Development and tests use the
  feed simulator, which needs no key.
- Recorded feed snapshots and local databases live under `recordings/` and `data/`, which are ignored by git.
  What can be published depends on each feed's licence, recorded with the feed and summarised in `docs/DATA.md`.

## Tests

| Kind | When it runs |
| --- | --- |
| Unit, model-based, crash and corruption tests | every `mvn verify` and every push |
| `PostgresPingStore` against a real Postgres | every push (a CI service container); locally when `REARVIEW_TEST_POSTGRES_URL` is set |
| Long soak runs | nightly in CI |
| Benchmarks | by hand, with results and hardware written to `docs/EVALUATION.md` |

To run the Postgres tests locally, point the variable at a database you can throw away, for example
`jdbc:postgresql://localhost:5432/rearview_test?user=rearview`. Each test makes its own schema and drops it after.
Use a local user that needs no password, rather than putting a password in the URL.

Seeded tests print their seed when they fail. A failure is reproduced by rerunning with that seed, then the seed
is added to the regular tests so the bug cannot return.

## Tools

- Java 17, Maven 3.9
- Node.js 22 for `web/`
- GitHub Actions for CI
