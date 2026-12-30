import type { Metadata } from "next";
import Link from "next/link";
import MyStops from "../../components/MyStops";

export const metadata: Metadata = {
  title: "No connection",
  robots: { index: false },
};

/**
 * What the service worker shows for a page it has not kept, when there is no signal. It is built ahead and kept
 * when the app is installed, and it still lists My stops with their last figures, as those live in this browser.
 */
export default function OfflinePage() {
  return (
    <article className="doc">
      <Link href="/" className="back">
        Cities
      </Link>
      <h1>No connection</h1>
      <p className="lead">
        This page has not been opened on this phone before, so there is no copy of it to show. It will load when the
        connection comes back.
      </p>
      <MyStops cities={null} />
    </article>
  );
}
