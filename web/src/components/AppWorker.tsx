"use client";

import { useEffect, useState } from "react";

/**
 * Registers the service worker (public/sw.js) that lets the app open with no signal, and offers a new release
 * when one is waiting. Only in a production build: in development it would serve stale pages over the ones
 * being edited.
 *
 * Each build registers the worker under its own address, so the first visit after a release installs the new
 * worker, which then waits: a page already open keeps the version it started with, files and caches alike, until
 * its reader chooses to reload. Only then does the new worker take over and clear the old caches.
 */
export function AppWorker() {
  const [waiting, setWaiting] = useState<ServiceWorker | null>(null);

  useEffect(() => {
    if (process.env.NODE_ENV !== "production" || !("serviceWorker" in navigator)) return;
    const script = `/sw.js?v=${encodeURIComponent(process.env.NEXT_PUBLIC_APP_VERSION ?? "dev")}`;
    // An update only matters to a page an older worker already serves; the very first install has nothing to replace.
    const offer = (worker: ServiceWorker | null) => {
      if (worker && navigator.serviceWorker.controller) setWaiting(worker);
    };
    // Registering under a new address can start the install before register() resolves, so the worker already
    // installing is followed as well as any found later.
    const follow = (worker: ServiceWorker | null) => {
      if (!worker) return;
      if (worker.state === "installed") offer(worker);
      else worker.addEventListener("statechange", () => worker.state === "installed" && offer(worker));
    };
    navigator.serviceWorker
      .register(script, { scope: "/", updateViaCache: "none" })
      .then((registration) => {
        offer(registration.waiting);
        follow(registration.installing);
        registration.addEventListener("updatefound", () => follow(registration.installing));
      })
      // A page works the same without the worker, so a failed registration only costs the offline copy.
      .catch(() => {});
  }, []);

  if (!waiting) return null;
  return (
    <div className="update" role="status">
      <span>A new version of RearView is ready.</span>
      <button
        type="button"
        onClick={() => {
          navigator.serviceWorker.addEventListener("controllerchange", () => window.location.reload(), { once: true });
          waiting.postMessage({ type: "SKIP_WAITING" });
        }}
      >
        Reload
      </button>
    </div>
  );
}
