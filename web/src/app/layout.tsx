import type { Metadata, Viewport } from "next";
import Link from "next/link";
import { AppWorker } from "../components/AppWorker";
import "./globals.css";

export const metadata: Metadata = {
  title: { default: "RearView", template: "%s · RearView" },
  description:
    "How reliable a city's buses have been, stop by stop and hour by hour, from the city's own live bus feed.",
};

export const viewport: Viewport = {
  themeColor: "#14213d",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body>
        <header className="top">
          <Link href="/" className="brand">
            RearView
          </Link>
          <span className="tagline">How reliable have the buses been?</span>
          <Link href="/under-the-hood" className="top-link">
            Under the hood
          </Link>
        </header>
        <main className="page">{children}</main>
        <AppWorker />
      </body>
    </html>
  );
}
