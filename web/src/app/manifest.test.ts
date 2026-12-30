import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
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

  it("takes its colours from the page, so the splash screen matches it", () => {
    expect(m.theme_color).toBe(token("ink"));
    expect(m.background_color).toBe(token("paper"));
  });
});
