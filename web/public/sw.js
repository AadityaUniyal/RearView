/*
 * RearView's service worker. It keeps the app's pages and build files so the app opens with no signal.
 *
 * - Build files (/_next/static, hashed and never changed) and icons: from the cache, fetched once.
 * - Pages: from the network while there is one, kept for when there is none. A page never kept is answered,
 *   with no signal, by /offline, which is kept when the worker installs.
 * - Everything else goes to the network untouched: other sites (map tiles), the API, anything but GET, and
 *   above all the admin area (/admin and /api/admin), which is never read from or written to a cache.
 *
 * The version comes from the address it was registered under (/sw.js?v=...), one per build, so each release
 * installs afresh and clears the last release's caches once no page of it is open.
 */
const VERSION = new URL(self.location.href).searchParams.get("v") || "dev";
const PAGES = "rearview-pages-" + VERSION;
const STATIC = "rearview-static-" + VERSION;
const OWN_PREFIXES = ["rearview-pages-", "rearview-static-"];
const OFFLINE_PAGE = "/offline";

/** "static", "page", or null to leave the request to the network. */
function policyFor(request) {
  if (request.method !== "GET") return null;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return null;
  let path;
  try {
    // Decoded, lower case and with runs of slashes joined, so /%61dmin or //Admin is still the admin area.
    path = decodeURIComponent(url.pathname).toLowerCase().replace(/\/{2,}/g, "/");
  } catch {
    return null;
  }
  if (/^\/(api\/)?admin(\/|$)/.test(path)) return null;
  if (path.startsWith("/api/")) return null;
  // A soft navigation's data, not a page; when it fails Next.js loads the page itself, which is served below.
  if (request.headers.get("RSC") || url.searchParams.has("_rsc")) return null;
  if (path.startsWith("/_next/static/") || path.startsWith("/icons/") || path.startsWith("/maplibre/")) {
    return "static";
  }
  if (request.mode === "navigate") return "page";
  return null;
}

self.rearviewPolicy = policyFor;

self.addEventListener("fetch", (event) => {
  const how = policyFor(event.request);
  if (how === "static") event.respondWith(cacheFirst(event.request));
  else if (how === "page") event.respondWith(networkFirst(event.request));
});

self.addEventListener("install", (event) => {
  // If the offline page cannot be fetched the worker does not install, and the next visit tries again.
  event.waitUntil(
    (async () => {
      const page = await fetch(OFFLINE_PAGE);
      if (!page.ok) throw new Error("offline page: " + page.status);
      await (await caches.open(PAGES)).put(OFFLINE_PAGE, page.clone());
      // Its scripts and styles too, so it can list My stops with no signal.
      const files = new Set((await page.text()).match(/\/_next\/static\/[^"'\s)\\]+/g) || []);
      await (await caches.open(STATIC)).addAll([...files]);
    })(),
  );
});

// A new release waits behind open pages until a reader asks for it (AppWorker's "Reload").
self.addEventListener("message", (event) => {
  if (event.data && event.data.type === "SKIP_WAITING") self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    (async () => {
      for (const name of await caches.keys()) {
        const ours = OWN_PREFIXES.some((prefix) => name.startsWith(prefix));
        if (ours && name !== PAGES && name !== STATIC) await caches.delete(name);
      }
      await self.clients.claim();
    })(),
  );
});

async function cacheFirst(request) {
  const cache = await caches.open(STATIC);
  const hit = await cache.match(request);
  if (hit) return hit;
  const response = await fetch(request);
  if (response.ok) await cache.put(request, response.clone());
  return response;
}

async function networkFirst(request) {
  const cache = await caches.open(PAGES);
  try {
    const response = await fetch(request);
    // A redirected answer cannot stand in for a navigation later, so only direct ones are kept.
    if (response.ok && !response.redirected) await cache.put(request, response.clone());
    return response;
  } catch (error) {
    const hit = (await cache.match(request)) || (await cache.match(OFFLINE_PAGE));
    if (hit) return hit;
    throw error;
  }
}
