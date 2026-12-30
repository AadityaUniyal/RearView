"use client";

import { useEffect } from "react";

/**
 * Registers the service worker (public/sw.js) that lets the app open with no signal. Only in a production
 * build: in development it would serve stale pages over the ones being edited.
 */
export function AppWorker() {
  useEffect(() => {
    if (process.env.NODE_ENV !== "production" || !("serviceWorker" in navigator)) return;
    const script = `/sw.js?v=${encodeURIComponent(process.env.NEXT_PUBLIC_APP_VERSION ?? "dev")}`;
    // A page works the same without the worker, so a failed registration only costs the offline copy.
    navigator.serviceWorker.register(script, { scope: "/", updateViaCache: "none" }).catch(() => {});
  }, []);
  return null;
}
