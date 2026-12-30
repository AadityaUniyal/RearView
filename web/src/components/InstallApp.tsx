"use client";

import { useEffect, useState } from "react";
import { isInstalledApp, isIphone } from "../lib/install";

/** Chrome's install offer; not yet in TypeScript's DOM types. */
type InstallOffer = Event & { prompt(): Promise<void>; userChoice: Promise<{ outcome: "accepted" | "dismissed" }> };

type Way = { kind: "none" } | { kind: "button"; offer: InstallOffer } | { kind: "iphone" };

/**
 * How to put RearView on the home screen: a button where the browser offers to install it (Chrome on Android),
 * the Share menu's steps on an iPhone, and nothing once it is installed or where neither applies.
 */
export default function InstallApp() {
  const [way, setWay] = useState<Way>({ kind: "none" });

  useEffect(() => {
    const iosStandalone = (navigator as Navigator & { standalone?: boolean }).standalone;
    if (isInstalledApp(window.matchMedia("(display-mode: standalone)").matches, iosStandalone)) return;
    if (isIphone(navigator.userAgent, navigator.platform, navigator.maxTouchPoints)) {
      setWay({ kind: "iphone" });
      return;
    }
    const onOffer = (event: Event) => {
      event.preventDefault(); // Offered here, beside My stops, rather than as the browser's own banner.
      setWay({ kind: "button", offer: event as InstallOffer });
    };
    const onInstalled = () => setWay({ kind: "none" });
    window.addEventListener("beforeinstallprompt", onOffer);
    window.addEventListener("appinstalled", onInstalled);
    return () => {
      window.removeEventListener("beforeinstallprompt", onOffer);
      window.removeEventListener("appinstalled", onInstalled);
    };
  }, []);

  if (way.kind === "none") return null;
  return (
    <section className="install" aria-labelledby="install">
      <h2 id="install">Keep RearView on your phone</h2>
      {way.kind === "button" ? (
        <>
          <p className="muted small">Opens full screen, and shows My stops with no signal.</p>
          <button
            type="button"
            className="action"
            onClick={async () => {
              await way.offer.prompt();
              await way.offer.userChoice;
              setWay({ kind: "none" }); // An offer can be used once; the browser makes a new one if it wants.
            }}
          >
            Install RearView
          </button>
        </>
      ) : (
        <p className="muted small">
          In Safari, tap <strong>Share</strong>, then <strong>Add to Home Screen</strong>. It opens full screen, and
          shows My stops with no signal.
        </p>
      )}
    </section>
  );
}
