"use client";

import { useEffect, useState } from "react";
import { isSaved, loadStops, toggleStop, type SavedStop } from "../lib/myStops";

/** The browser's localStorage, or null where it is switched off and even reading it throws. */
function browserStore(): Storage | null {
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

/** Saves the stop to "My stops" in this browser, or forgets it. Nothing is sent anywhere. */
export default function SaveStopButton({ stop }: { stop: SavedStop }) {
  // Unknown until the page is in the browser, so the server's page and the first render agree.
  const [saved, setSaved] = useState<boolean | null>(null);

  useEffect(() => {
    const store = browserStore();
    setSaved(store ? isSaved(loadStops(store), stop.city, stop.stopId) : null);
  }, [stop.city, stop.stopId]);

  if (saved === null) {
    return null;
  }
  return (
    <button type="button" className="save-stop" aria-pressed={saved} onClick={() => {
      const store = browserStore();
      if (store) {
        setSaved(isSaved(toggleStop(store, stop), stop.city, stop.stopId));
      }
    }}>
      {saved ? "★ In My stops" : "☆ Save to My stops"}
    </button>
  );
}
