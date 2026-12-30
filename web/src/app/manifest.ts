import type { MetadataRoute } from "next";
import { APP_ICONS, iconPath } from "../lib/appIcons";

/**
 * What a phone needs to install RearView as an app: its name, the page it opens on, and the colours of its
 * splash screen and title bar. Next.js serves this as /manifest.webmanifest and links it from every page.
 *
 * The colours are the header's ink and the page's paper from globals.css, so the splash screen fades into the
 * first page instead of flashing white.
 */
export default function manifest(): MetadataRoute.Manifest {
  return {
    id: "/",
    name: "RearView",
    short_name: "RearView",
    description:
      "How reliable a city's buses have been, stop by stop and hour by hour, from the city's own live bus feed.",
    lang: "en",
    dir: "ltr",
    start_url: "/",
    scope: "/",
    display: "standalone",
    background_color: "#f7f6f2",
    theme_color: "#14213d",
    categories: ["travel", "navigation"],
    icons: APP_ICONS.map((icon) => ({
      src: iconPath(icon),
      sizes: `${icon.size}x${icon.size}`,
      type: "image/png",
      purpose: icon.purpose,
    })),
  };
}
