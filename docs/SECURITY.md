# Security

This is the review made before RearView was first deployed (Phase 10). It covers the admin sign-in, sessions, the
feed keys and the master key, the URLs the server fetches, and the web app in front of it. It records what was
checked, what was found and fixed, and the risks that remain and why they were accepted. It is one person's review
of their own code. No outside audit or penetration test has been done.

To report a problem, open an issue on GitHub that says only that you have found one, without the details, and
ask for a private way to send them.

## What it protects, and from whom

| Asset | Why it matters |
| --- | --- |
| Feed keys | Each belongs to a publisher's account. A leaked key can be misused in that account's name. |
| Admin accounts and sessions | An admin can add, change, pause and remove feeds, and make the server fetch URLs. |
| The server's machine and network | The server fetches URLs that admins give it, so its network is reachable through it. |
| The data and its figures | Wrong or missing figures mislead commuters, and some hours cannot be recorded again. |
| The server staying up | Polling must not stop: a missed hour of a live feed is lost for good. |

| Who | Can do |
| --- | --- |
| Anyone on the internet | Read the public API and pages, and try to sign in. |
| Someone with a stolen admin session | What an admin can do, for at most 12 hours. |
| Someone with a copy of the store's files | Read the pings and figures, and the sealed feed keys and password hashes. |
| A feed's publisher, or someone in its path | Send the server any bytes in answer to a fetch. |

The machine, its operating system and whoever runs it are trusted.

## What was checked

| Area | Checked | Result |
| --- | --- | --- |
| Passwords | PBKDF2-HMAC-SHA-256 with 600,000 rounds and a salt of their own; length 12 to 256; read at the console, never from an argument; cleared from memory after use | Sound |
| Sign-in | Same work for names with and without accounts; lock after five failures per name; failure messages | Two fixes (1, 2) |
| Sessions | 256-bit random tokens; only SHA-256 hashes held; 30 minute idle and 12 hour limits; sign-out | Sound |
| Admin guard | Every path under `/api/admin` but sign-in needs a session, before any controller, including paths that do not exist and encoded slashes; a test sends every admin route as the route table lists it | Sound; answers now never cached (5) |
| Feed keys | AES-256-GCM with a fresh 96-bit nonce per write; the feed's id bound in as associated data; a master key fingerprint to tell a wrong master key from damage; never returned by the API; scrubbed from error messages | Sound |
| Master key | From the environment or a git-ignored `.env`, never stored with the data; 32 random bytes; never printed | Sound |
| URLs the server fetches | Who can set them, where they may point, redirects, response sizes | Fixed (3) |
| Request bodies | Size limits on the server and in the web app | Fixed (4) |
| Web app proxy | Only `/api/...` is passed on; only the headers the API reads cross, in either direction; the server's address never reaches the browser | Sound; body limit added (4) |
| Admin pages | Token kept in the tab's `sessionStorage` and sent by the page, not as a cookie, so another site cannot use it; no HTML from data is rendered as HTML | Sound; framing forbidden (5) |
| Publishers' bytes | Live responses capped at 32 MB and parsed by Google's protobuf library; timetable zips capped at 256 MB, with each file's unpacked size limited | Sound |

## What was found and fixed

1. **A flood of sign-ins could take the server's CPU.** A password check is slow on purpose, a fraction of a second
   of CPU, and anyone could ask for as many at once as the server has threads, starving polling and the
   API. At most two now run at once; a sign-in that cannot start one within two seconds is answered 429 and is
   not counted as a failure. *Commit 48c3237.*
2. **Long made-up names could fill memory.** Every failed name was remembered by the throttle, whatever its length.
   A name no account could have is now refused at once and never remembered. The lock is also checked again once
   a password check starts, so guesses sent side by side cannot all slip past it. *Commit 48c3237.*
3. **A stolen admin session could make the server reach its own network.** A feed's URL could name a private
   address, such as a database beside the server or a cloud's metadata service, which hands out the machine's
   credentials. Timetable fetches also followed redirects without any check. Now every request, and each redirect
   a timetable fetch follows, goes only to a host whose every address is public. *Commit 21e50ee.*
4. **Request bodies had no size limit,** on the server or in the web app's proxy, so one request could make either
   hold as much as it was sent. Both now refuse a body over 64 KB with 413, whether or not its length is declared.
   *Commit eca1f2d.*
5. **Pages could be framed by other sites, and admin answers could be cached.** Every page now forbids framing and
   sends `nosniff`, a referrer policy and a permissions policy. Every admin answer is `Cache-Control: no-store`.
   *Commit ff54b1d.*

Each fix has tests that fail without it.

## Risks that remain

- **A known admin name can be kept locked out.** The lock is per name, so someone who knows an admin's name can
  fail five times and keep failing once every 15 minutes. Locking by address instead would lock out everyone
  behind the same network, and the server sees only the web app's address. An admin locked out this way can still
  be helped at the console: `create-admin` adds another account to a stopped server's store.
- **DNS rebinding.** The host check resolves a name, and the HTTP client resolves it again to connect, so a name
  whose answer changes in between could reach a private address. On a cloud machine, require tokens for the
  metadata service and block it from the server's process, so this cannot reach credentials.
- **No script policy in the browser.** Next.js puts scripts inline in each page, so a Content-Security-Policy that
  restricts scripts needs a nonce on every page. Pages render data only as text, so there is no known way in,
  but if one appeared, script could read the admin token from `sessionStorage`. Sessions end after 30 minutes
  unused, which limits the damage.
- **Admin accounts cannot yet be changed in the app.** There is no password change, account removal or list of
  sessions to end. Until there is, those are done at the console and by restarting the server, which ends every
  session.
- **Feed keys sent in the query string** reach the publisher's own logs. That is the publisher's choice of how
  the key is sent, not RearView's.
- **A copy of the store's files** gives away the password hashes, which are slow to guess but not impossible for
  a weak password, and every ping. It gives no feed key without the master key, which is kept elsewhere.
- **Dependencies were not audited here.** Turn on GitHub's Dependabot alerts for the repository so known
  vulnerabilities in Spring, protobuf, RocksDB's and Postgres's drivers and the web app's packages are reported.

## What the deployment must do

These are outside the code and are part of the deployment step:

- Serve everything over HTTPS, and set HSTS where HTTPS ends. Passwords and tokens cross the network.
- Keep the RearView server off the public internet, and let only the web app reach it.
- Keep the master key in the server's environment, not in the store's directory, with a copy somewhere safe.
- On a cloud machine, require tokens for the metadata service and block it from the server's process.
- Keep `rearview.feeds.allowPrivateHosts` unset.
