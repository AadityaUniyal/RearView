# Running RearView with Docker

RearView runs on one machine as two containers, with one volume for everything it stores. You need Docker Engine
with the compose plugin. Run every command from the repository's root.

This covers the containers, their data and HTTPS in front of them. Without HTTPS the web app stays on the
machine's own loopback address, as `compose.yaml` keeps it.

## What runs

| Container | Built from | Runs | Reachable at |
| --- | --- | --- | --- |
| `server` | [`Dockerfile`](../Dockerfile) | The Java server: polling, the REST API and the Sediment store | Port 8080, only inside the project's own network. Nothing outside reaches it. |
| `web` | [`web/Dockerfile`](../web/Dockerfile) | The Next.js web app, which passes `/api/...` on to the server | `127.0.0.1:3000` on the machine, for an HTTPS proxy on the same machine |

Both run as users of their own, not root. Their filesystems are read-only apart from `/tmp` and the server's
`/data`. They have no Linux capabilities and cannot gain privileges. The base images (Maven with JDK 17 to build,
the JRE 17 and Node 22 images to run) are pinned by digest, so a rebuild uses the same bases until the digests in
the Dockerfiles are changed. Each container reports its own health: the server's `/api/health`, and the web app's
home page.

## The volume

The volume `rearview_rearview-data` is mounted at `/data` in the server container.

| Path | What is there |
| --- | --- |
| `/data/rearview/` | The Sediment store: its write-ahead log (`*.log`), tables (`*.sst`), `MANIFEST-*`, `CURRENT` and `LOCK`. It holds every ping, arrival and hourly figure, the feeds admins added, their keys sealed with the master key, and admins' password hashes. |

The master key is not in the volume, by design: a copy of the volume gives away no feed key. Only one process can
open the store at a time; a second gets a clear error from its `LOCK` file.

## First start

1. **Make the master key**, which encrypts feed keys in the store. This adds a line to `.env` beside
   `compose.yaml`; git ignores that file, and the images never contain it. Keep a copy of the line somewhere safe:
   without it, stored feed keys cannot be read and have to be entered again.

   ```bash
   docker compose run --rm -T server new-master-key >> .env
   ```

2. **Create the first admin**, in a terminal, before the server starts. The password is read at the console,
   twice, and never from an argument.

   ```bash
   docker compose run --rm server create-admin --store /data/rearview --name NAME
   ```

   In Git Bash on Windows, put `MSYS_NO_PATHCONV=1` in front of it, or Git Bash rewrites `/data/rearview` as a
   Windows path.

3. **Start both containers** and wait until they report healthy:

   ```bash
   docker compose up -d --wait
   docker compose ps
   ```

4. Open `http://127.0.0.1:3000` on that machine, sign in at `/admin`, and add the city's feeds.

## Settings

| Setting | Where | What it does |
| --- | --- | --- |
| `REARVIEW_MASTER_KEY` | `.env` or the shell | Encrypts feed keys. Without it the server runs, but feeds that need a key wait. |
| `REARVIEW_WEB_PORT` | `.env` or the shell | The port the web app is published on, on `127.0.0.1`. The default is 3000. |
| `NEXT_PUBLIC_MAP_STYLE_URL` | `.env` or the shell, then `docker compose build web` | Another map style. It is built into the pages, so it needs a rebuild. |
| `REARVIEW_DOMAIN` | `.env` | The site's name, such as `rearview.duckdns.org`, for the HTTPS proxy. |

## HTTPS

On a machine the internet can reach, the `https` profile adds a third container, `proxy`: Caddy, with
[`deploy/Caddyfile`](../deploy/Caddyfile). It answers on ports 80 and 443 for `REARVIEW_DOMAIN`, gets a certificate
for it from Let's Encrypt and renews it on its own, sends plain HTTP on to HTTPS, adds HSTS, and passes every
request to the web app. The web app and the server stay where they were: the server unreachable from outside, the
web app on the loopback address.

1. Point the name at the machine's public address (a DNS `A` record), and let ports 80 and 443 in through the
   cloud's firewall and the machine's own. Let's Encrypt checks the name over port 80 or 443 before it signs.
2. Put the name in `.env`:

   ```bash
   echo "REARVIEW_DOMAIN=rearview.duckdns.org" >> .env
   ```

3. Start everything with the profile, and from then on use it with every `up`:

   ```bash
   docker compose --profile https up -d --build --wait
   docker compose logs proxy
   ```

   The log says when the certificate was obtained. The certificate and its account key are kept in the
   `rearview_caddy-data` volume, so restarts do not ask for a new one.

[ORACLE.md](ORACLE.md) walks through all of this on an Oracle Cloud Always Free machine with a free DuckDNS name.

CI starts the proxy with `REARVIEW_DOMAIN=localhost`, for which Caddy signs its own certificate, and checks that the
API answers over HTTPS, HSTS is sent and plain HTTP is sent on to HTTPS.

## Day to day

**Logs:**

```bash
docker compose logs -f server
```

**Update to a new version.** The server stops for a few seconds. When polling starts again within 5 minutes of
the feed's last snapshot, no hour loses its figures. Leave out `--profile https` on a machine without the proxy.

```bash
git pull
docker compose --profile https up -d --build --wait
```

**Back up.** Stop the server so the store is not being written, copy the volume into `backups/`, then start it
again:

```bash
mkdir -p backups
docker compose stop server
docker run --rm --user 0 -v rearview_rearview-data:/data:ro -v "$PWD/backups:/backup" --entrypoint tar \
    rearview-server czf /backup/rearview-$(date +%F).tgz -C /data rearview
docker compose start server
```

**Restore** into an empty volume, with both containers stopped:

```bash
docker compose down
docker volume rm rearview_rearview-data
docker volume create rearview_rearview-data
docker run --rm --user 0 -v rearview_rearview-data:/data -v "$PWD/backups:/backup:ro" --entrypoint tar \
    rearview-server xzpf /backup/rearview-YYYY-MM-DD.tgz -C /data
docker compose up -d --wait
```

The backup holds password hashes and sealed feed keys, so store it as carefully as the machine itself. The master
key is not in it; keep that apart.

**Stop:** `docker compose down` stops and removes the containers and keeps the volume. Never add `-v` unless you
mean to delete every stored ping.

## What the machine must still do

These are listed in [SECURITY.md](SECURITY.md#what-the-deployment-must-do): serve the web app over HTTPS with HSTS
(the `https` profile does), keep the server off the public internet (`compose.yaml` already does), keep the master
key out of the volume, and on a cloud machine, require tokens for the metadata service.
