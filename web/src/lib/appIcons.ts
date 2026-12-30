/**
 * The app's icons: which sizes exist, and how much of each the mark may take.
 *
 * The mark is a route as the map draws it: a line through three stops, the middle one the orange dot of the
 * header's brand. It is drawn at build time (see appIconImage.tsx), so there are no image files to keep in step.
 */

/** "rounded": a rounded square on a clear ground; "full": fills the square, for iPhone, which rounds it itself;
 * "maskable": fills the square with the mark kept inside the circle Android may cut it to. */
export type IconShape = "rounded" | "full" | "maskable";

export interface AppIcon {
  /** Served at /icons/{file}. */
  file: string;
  size: number;
  shape: IconShape;
  purpose: "any" | "maskable";
}

/** The icons the manifest lists. Chrome for Android wants at least a 192 and a 512 pixel icon to install. */
export const APP_ICONS: readonly AppIcon[] = [
  { file: "icon-192.png", size: 192, shape: "rounded", purpose: "any" },
  { file: "icon-512.png", size: 512, shape: "rounded", purpose: "any" },
  { file: "maskable-512.png", size: 512, shape: "maskable", purpose: "maskable" },
];

export const ICON_COLOURS = {
  ground: "#14213d",
  line: "#ffffff",
  stop: "#e07a1f",
} as const;

/**
 * A maskable icon may be cut to any shape that holds the circle at its centre whose diameter is 80% of the
 * icon's width (the "safe zone"), so all of the mark must lie inside it.
 */
export const SAFE_ZONE = 0.8;

/** The mark's height as a share of its width: the middle stop is the tallest thing in it. */
export const MARK_ASPECT = 0.34;

/** How wide the mark is, in pixels, on an icon of this size and shape. */
export function markWidth(size: number, shape: IconShape): number {
  return Math.round(size * (shape === "maskable" ? 0.64 : 0.76));
}

export function iconPath(icon: AppIcon): string {
  return `/icons/${icon.file}`;
}

export function findIcon(file: string): AppIcon | undefined {
  return APP_ICONS.find((icon) => icon.file === file);
}
