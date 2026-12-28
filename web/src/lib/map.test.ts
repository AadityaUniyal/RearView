import { describe, expect, it } from "vitest";
import { DEFAULT_STYLE_URL, INDIA_BOUNDS, paddingBeside, styleUrl } from "./map";

describe("styleUrl", () => {
  it("uses OpenFreeMap when nothing is set", () => {
    expect(styleUrl(undefined)).toBe(DEFAULT_STYLE_URL);
    expect(styleUrl(" ")).toBe(DEFAULT_STYLE_URL);
  });

  it("takes another https style", () => {
    expect(styleUrl("https://tiles.example.org/style.json")).toBe("https://tiles.example.org/style.json");
  });

  it("allows plain http only on this machine", () => {
    expect(styleUrl("http://localhost:8081/style.json")).toBe("http://localhost:8081/style.json");
    expect(styleUrl("http://tiles.example.org/style.json")).toBe(DEFAULT_STYLE_URL);
  });

  it("falls back on anything that is not a web address", () => {
    expect(styleUrl("javascript:alert(1)")).toBe(DEFAULT_STYLE_URL);
    expect(styleUrl("not a url")).toBe(DEFAULT_STYLE_URL);
  });
});

describe("INDIA_BOUNDS", () => {
  it("holds Delhi, Chennai, Kolkata and Mumbai", () => {
    const [west, south, east, north] = INDIA_BOUNDS;
    for (const [lon, lat] of [[77.2, 28.6], [80.27, 13.08], [88.36, 22.57], [72.88, 19.08]] as const) {
      expect(lon).toBeGreaterThan(west);
      expect(lon).toBeLessThan(east);
      expect(lat).toBeGreaterThan(south);
      expect(lat).toBeLessThan(north);
    }
  });
});

describe("paddingBeside", () => {
  it("leaves an even margin on a bare map", () => {
    expect(paddingBeside(1200, 800, false)).toEqual({ top: 24, right: 24, bottom: 24, left: 24 });
  });

  it("keeps clear of a panel down the left side", () => {
    const padding = paddingBeside(1200, 800, true);
    expect(padding.left).toBe(392);
    expect(padding.left + padding.right).toBeLessThan(1200);
  });

  it("keeps clear of a panel along the bottom of a phone", () => {
    const padding = paddingBeside(375, 700, true);
    expect(padding.left).toBe(24);
    expect(padding.bottom).toBe(425);
    expect(padding.top + padding.bottom).toBeLessThan(700);
  });
});
