import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { APP_ICONS, iconPath } from "../lib/appIcons";
import manifest from "./manifest";

const css = readFileSync(new URL("./globals.css", import.meta.url), "utf8");

function token(name: string): string {
  const found = css.match(new RegExp(`--${name}:\\s*(#[0-9a-fA-F]{3,8})`));
  if (!found?.[1]) throw new Error(`no --${name} in globals.css`);
  return found[1].toLowerCase();
}

describe("manifest", () => {
  const m = manifest();

  it("opens full screen on the home page", () => {
    expect(m.name).toBe("RearView");
    expect(m.display).toBe("standalone");
    expect(m.start_url).toBe("/");
    expect(m.scope).toBe("/");
  });

  it("keeps a short name that fits under a home-screen icon", () => {
    expect(m.short_name!.length).toBeLessThanOrEqual(12);
  });

  it("meets what Chrome asks of an app before offering to install it", () => {
    expect(m.name || m.short_name).toBeTruthy();
    expect(["standalone", "fullscreen", "minimal-ui"]).toContain(m.display);
    const start = new URL(m.start_url!, "https://rearview.example");
    expect(start.pathname.startsWith(m.scope!)).toBe(true);
    const pngs = (m.icons ?? []).filter((i) => i.type === "image/png");
    const any = pngs.filter((i) => (i.purpose ?? "any") === "any").map((i) => i.sizes);
    expect(any).toEqual(expect.arrayContaining(["192x192", "512x512"]));
    expect(pngs.some((i) => i.purpose === "maskable")).toBe(true);
  });

  it("lists only icons the app draws, each at its own size", () => {
    const drawn = new Map(APP_ICONS.map((icon) => [iconPath(icon), icon]));
    for (const icon of m.icons ?? []) {
      const source = drawn.get(icon.src);
      expect(source, icon.src).toBeDefined();
      expect(icon.sizes).toBe(`${source!.size}x${source!.size}`);
    }
  });

  it("takes its colours from the page, so the splash screen matches it", () => {
    expect(m.theme_color).toBe(token("ink"));
    expect(m.background_color).toBe(token("paper"));
  });
});
