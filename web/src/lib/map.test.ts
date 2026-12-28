import { describe, expect, it } from "vitest";
import { DEFAULT_STYLE_URL, INDIA_BOUNDS, styleUrl } from "./map";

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
