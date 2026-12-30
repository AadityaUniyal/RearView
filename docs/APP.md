# RearView as an app

How RearView goes from a website to something a commuter keeps on their phone, and how we will know it worked.
The steps are Phases 11 to 16 in [ROADMAP.md](ROADMAP.md).

## Who it is for, and what the app must do

The commuter in [USERS.md](USERS.md) asks one question, at a stop they already know: *"If I reach my stop at
8:40 on a weekday, how long will I usually wait?"* The website answers it, but only after picking a city, a route
and a stop on a map. An app should answer it in a couple of taps, every day, from the home screen.

What that means for the app:

- **Stop first, not route first.** A commuter thinks "my stop", then "which buses". Today the API only knows a
  stop within a route; the app needs a city-wide stop list, search by name, and the routes that serve a stop.
- **Their stops, kept on the phone.** Saved stops live in the browser's storage. No accounts, no sign-in, nothing
  about the commuter sent to the server. This matches the product: open, free, and admin-run.
- **Cheap phones and costly data.** Many commuters use low-end Android phones on prepaid data. The app has to
  be small, work on slow links, and show the last figures it saw when there is no signal at the stop.
- **Their language.** Hindi first, with the text kept in one place so other languages can follow.
- **Honest about what it is.** RearView shows how buses *have* run. It is not a live arrival app, and the app
  must not look like one.

## How: an installable web app first

| Option | What it costs | What it gives | Verdict |
|---|---|---|---|
| **Progressive web app** (the Next.js app, plus a manifest and a service worker) | Small changes to the app we have | Install from the browser to the home screen, full screen, offline figures, one codebase, no store review, updates on the next visit | **First** |
| **Play Store listing as a Trusted Web Activity** (the same PWA wrapped with Bubblewrap) | A signing key, a `.well-known/assetlinks.json` file, a Play Console account | People who only look in the Play Store find it; same code as the PWA | **Later**, once the PWA has real users |
| React Native or Flutter app | A second codebase, store reviews, and the map stack again | Native feel, push notifications without the web's limits | No: nothing RearView needs is out of the web's reach |
| Native Android (Kotlin) | A third language and codebase | The most control | No, for the same reason |

Why the PWA wins here:

- Most phones in India run Android, and Chrome on Android offers to install a PWA from the page itself. iPhone
  users can add it from Safari's share menu.
- The service worker can keep the last figures for saved stops, which covers the stop with no signal.
- Every phone gets the new version on its next visit. There is no store review in the way of a fix.
- The work stays in one Next.js app that already has tests, CI and a container image.

What a PWA needs that we do not have yet:

- **HTTPS on a real domain.** Browsers install PWAs only from HTTPS origins (localhost is the exception for
  testing). That is the deploy step in Phase 10, so **Phase 10's deploy comes before the app phases go live.**
  The app work can be built and tested on localhost before that.
- A manifest with icons, a service worker, and an offline page.

What the PWA cannot do well, and why that is fine for now:

- Push notifications work on Android but are limited on iOS. RearView's question is "how long do I usually
  wait", which does not need a push.
- No Play Store presence until Phase 15.

## Things to get right

- **Never cache the admin area.** The service worker serves only public pages and public `/api/cities/...`
  reads. `/admin` and `/api/admin/...` always go to the network, and their answers already carry
  `Cache-Control: no-store`.
- **Location stays on the phone.** "Stops near me" downloads the city's stop list once and finds the nearest
  stops in the browser. The position is never sent to the server. The `Permissions-Policy` header changes from
  `geolocation=()` to `geolocation=(self)` in that step, and [SECURITY.md](SECURITY.md) records why.
- **Usage counts without tracking.** Counting installs and weekly visits must not need cookies, IDs or a
  third-party analytics script. A daily count of anonymous events, kept on our own server, is enough.
- **Show the age of offline figures.** When the app shows cached figures, it says when they were fetched.

## How we will know it worked

Set before building, measured after:

| Measure | Target | How it is measured |
|---|---|---|
| A commuter finds their stop's 8:40 weekday wait | 4 of 5 people, in under 60 seconds, with no help | Usability test with 5 commuters (Phase 16) |
| The app installs | Chrome for Android offers to install it | A web test that checks the manifest and the service worker (Phase 12), and a check on a real phone |
| Speed on a cheap phone | Lighthouse performance 90 or more on its mobile profile for the home and stop pages | Lighthouse in CI |
| Data per visit | The stop page under 200 KB of JavaScript, gzipped, with the map off | Bundle size check in CI (Phase 13) |
| Accessibility | No serious or critical axe findings; Lighthouse accessibility 95 or more | axe in the web tests, Lighthouse in CI |
| People come back | Weekly returning visits, and saved stops per install, rising over the first month | Anonymous counts (Phase 16) |
| Answers are trusted | At least 3 of 5 interviewed commuters say the wait figure matches their experience | Interviews in [USERS.md](USERS.md) |

The usability and interview numbers come from real people, so they are recorded only when the tests have been
run. No figure in this table is filled in yet.

## Order of work

1. **Phase 11: stop-first answers.** The screens and endpoints the app is built around. Useful on the website
   straight away.
2. **Phase 12: installable app.** Manifest, icons, service worker, offline page, install prompt, update flow,
   and a Lighthouse check in CI. (Lighthouse no longer has a PWA category, so installability is checked by our
   own tests and on a phone.)
3. **Phase 13: built for India.** Hindi, a low-data mode, a JavaScript budget, and an accessibility audit.
4. **Phase 14: stops near me.** Location handled on the phone.
5. **Phase 15: Play Store.** The same PWA as a Trusted Web Activity. Creating the Play Console account, paying
   its fee and accepting Google's terms are for the project owner to do; Google's current rules for new
   accounts (such as a closed test before release) are checked at that point.
6. **Phase 16: prove it.** Usability tests, anonymous usage counts, a feedback link, and changes from what they
   show.
