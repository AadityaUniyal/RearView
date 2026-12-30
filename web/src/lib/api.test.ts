import { describe, expect, it } from "vitest";
import { ApiError, cities, errorMessage, fromSegment, getJson, searchStops, segment, stopRoutes, stopWaits } from "./api";

function answering(status: number, body: unknown): typeof fetch {
  return (async () => new Response(body === undefined ? "not json" : JSON.stringify(body), { status })) as typeof fetch;
}

describe("errorMessage", () => {
  it("uses the server's own words", () => {
    expect(errorMessage(404, { error: "no such route" })).toBe("no such route");
  });

  it("says something plain when the server gave nothing", () => {
    expect(errorMessage(502, null)).toBe("the RearView server cannot be reached");
    expect(errorMessage(404, "<html>")).toBe("not found");
    expect(errorMessage(500, { error: 3 })).toBe("the server answered 500");
  });
});

describe("getJson", () => {
  it("returns the body of a good answer", async () => {
    expect(await getJson("/api/health", {}, answering(200, { ok: 1 }))).toEqual({ ok: 1 });
  });

  it("throws the server's message with its status", async () => {
    const failure = getJson("/api/cities/x/routes", {}, answering(404, { error: "no such city" }));
    await expect(failure).rejects.toEqual(new ApiError(404, "no such city"));
  });

  it("copes with an answer that is not JSON", async () => {
    await expect(getJson("/api/cities", {}, answering(502, undefined))).rejects.toMatchObject({ status: 502 });
  });

  it("turns a network failure into a message, but lets a cancel through", async () => {
    const offline = (async () => {
      throw new TypeError("Failed to fetch");
    }) as typeof fetch;
    await expect(getJson("/api/cities", {}, offline)).rejects.toMatchObject({ status: 0 });
    const cancelled = (async () => {
      throw new DOMException("stopped", "AbortError");
    }) as typeof fetch;
    await expect(getJson("/api/cities", {}, cancelled)).rejects.toMatchObject({ name: "AbortError" });
  });

  it("only asks this app's own API", async () => {
    await expect(getJson("https://elsewhere.example/api/x", {}, answering(200, {}))).rejects.toThrow("/api/");
  });
});

describe("cities", () => {
  it("unwraps the list", async () => {
    const list = await cities({}, answering(200, { cities: [{ slug: "pune" }] }));
    expect(list.map((c) => c.slug)).toEqual(["pune"]);
  });
});

describe("stopRoutes", () => {
  it("asks for the stop's routes with each id in its own segment", async () => {
    let asked = "";
    const spy = (async (url: string) => {
      asked = url;
      return new Response(JSON.stringify({ city: "delhi", stop: { id: "a/b" }, routes: [] }), { status: 200 });
    }) as unknown as typeof fetch;
    const answer = await stopRoutes("delhi", "a/b", {}, spy);
    expect(asked).toBe("/api/cities/delhi/stops/a%2Fb/routes");
    expect(answer.routes).toEqual([]);
  });
});

describe("searchStops", () => {
  it("sends what was typed as a query, encoded", async () => {
    let asked = "";
    const spy = (async (url: string) => {
      asked = url;
      return new Response(JSON.stringify({ city: "delhi", query: "x", total: 1, stops: [{ id: "s" }] }),
        { status: 200 });
    }) as unknown as typeof fetch;
    const found = await searchStops("delhi", "गेट & 2", 8, {}, spy);
    expect(asked).toBe(`/api/cities/delhi/stops?q=${encodeURIComponent("गेट")}+%26+2&limit=8`);
    expect(found).toEqual({ total: 1, stops: [{ id: "s" }] });
  });
});

describe("stopWaits", () => {
  it("asks for one hour and day type at a stop", async () => {
    let asked = "";
    const spy = (async (url: string) => {
      asked = url;
      return new Response(JSON.stringify({ routes: [] }), { status: 200 });
    }) as unknown as typeof fetch;
    await stopWaits("delhi", "a b", 8, "weekend", 4, {}, spy);
    expect(asked).toBe("/api/cities/delhi/stops/a%20b/waits?hour=8&day=weekend&weeks=4");
  });
});

describe("segment", () => {
  it("keeps an id inside one path segment", () => {
    expect(segment("night bus")).toBe("night%20bus");
    expect(segment("../admin")).toBe("..%2Fadmin");
    expect(segment("a?b#c")).toBe("a%3Fb%23c");
  });
});

describe("fromSegment", () => {
  it("undoes segment", () => {
    for (const id of ["night bus", "a/b", "534A", "रूट 5", "50%"]) {
      expect(fromSegment(segment(id))).toBe(id);
    }
  });

  it("takes a segment that is not valid encoding as it is", () => {
    expect(fromSegment("50%")).toBe("50%");
    expect(fromSegment("%E0%A4")).toBe("%E0%A4");
  });
});
