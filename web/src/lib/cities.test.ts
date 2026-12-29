import { describe, expect, it } from "vitest";
import type { City } from "./api";
import { boundsOf, centreOf, cityPoints, creditLines, matching, routeCount } from "./cities";

function city(slug: string, name: string, bounds: City["bounds"] = null, routes = 3): City {
  return { slug, name, timezone: "Asia/Kolkata", routes, bounds, publisher: "", licenceNote: "" };
}

const delhi = city("delhi", "Delhi", { west: 76.8, south: 28.4, east: 77.4, north: 28.9 }, 600);
const bengaluru = city("bengaluru", "Bengaluru", { west: 77.4, south: 12.8, east: 77.8, north: 13.2 });
const unplaced = city("new-city", "New City");

describe("matching", () => {
  it("finds a city by any part of its name or short name, in any case", () => {
    expect(matching([delhi, bengaluru], "DEL")).toEqual([delhi]);
    expect(matching([delhi, bengaluru], "galu")).toEqual([bengaluru]);
    expect(matching([delhi, bengaluru], "bengalūru")).toEqual([bengaluru]);
  });

  it("shows every city until something is typed", () => {
    expect(matching([delhi, bengaluru], "  ")).toEqual([delhi, bengaluru]);
  });
});

describe("places", () => {
  it("reads a city's corners and centre", () => {
    expect(boundsOf(delhi)).toEqual([76.8, 28.4, 77.4, 28.9]);
    expect(centreOf(delhi)?.[0]).toBeCloseTo(77.1);
    expect(centreOf(delhi)?.[1]).toBeCloseTo(28.65);
  });

  it("puts on the map only cities that have a place", () => {
    expect(boundsOf(unplaced)).toBeNull();
    const points = cityPoints([delhi, unplaced, bengaluru]);
    expect(points.features.map((f) => f.properties.slug)).toEqual(["delhi", "bengaluru"]);
  });
});

describe("routeCount", () => {
  it("counts routes the Indian way", () => {
    expect(routeCount(1)).toBe("1 route");
    expect(routeCount(3)).toBe("3 routes");
    expect(routeCount(123456)).toBe("1,23,456 routes");
  });
});

describe("creditLines", () => {
  it("credits the publisher with its licence's words, then says RearView is not theirs", () => {
    expect(creditLines("Example Transport", "Licensed under the open data licence; attribution required."))
      .toEqual({
        credit: "Bus data from Example Transport. Licensed under the open data licence; attribution required.",
        unofficial: "RearView is an independent, unofficial project. It is not run by or for Example Transport or any "
          + "transport authority.",
      });
  });

  it("still says it is unofficial when there is no publisher to credit", () => {
    expect(creditLines(" ", "")).toEqual({
      credit: null,
      unofficial: "RearView is an independent, unofficial project, not run by or for any transport authority.",
    });
    expect(creditLines("", "Some note").credit).toBe("Some note");
  });
});
