import { describe, expect, it } from "vitest";
import { MAX_SAVED, isSaved, loadStops, toggleStop, type SavedStop } from "./myStops";

function memory(initial?: string) {
  const data = new Map<string, string>(initial === undefined ? [] : [["rearview.myStops", initial]]);
  return {
    getItem: (k: string) => data.get(k) ?? null,
    setItem: (k: string, v: string) => void data.set(k, v),
  };
}

const stop = (stopId: string, city = "delhi"): SavedStop => ({ city, stopId, name: `Stop ${stopId}` });

describe("loadStops", () => {
  it("is empty when nothing was saved, or what was kept cannot be read", () => {
    expect(loadStops(memory())).toEqual([]);
    expect(loadStops(memory("not json"))).toEqual([]);
    expect(loadStops(memory("{\"city\":\"delhi\"}"))).toEqual([]);
  });

  it("keeps only well-formed stops", () => {
    const kept = JSON.stringify([stop("a"), { city: "delhi" }, { city: "", stopId: "b", name: "B" }, 7, stop("c")]);
    expect(loadStops(memory(kept)).map((s) => s.stopId)).toEqual(["a", "c"]);
  });
});

describe("toggleStop", () => {
  it("saves a stop at the front, and forgets it the second time", () => {
    const store = memory();
    toggleStop(store, stop("a"));
    const both = toggleStop(store, stop("b"));
    expect(both.map((s) => s.stopId)).toEqual(["b", "a"]);
    expect(loadStops(store)).toEqual(both);
    expect(isSaved(both, "delhi", "a")).toBe(true);
    const one = toggleStop(store, stop("a"));
    expect(one.map((s) => s.stopId)).toEqual(["b"]);
    expect(isSaved(loadStops(store), "delhi", "a")).toBe(false);
  });

  it("tells the same stop id in two cities apart", () => {
    const store = memory();
    toggleStop(store, stop("1", "delhi"));
    const both = toggleStop(store, stop("1", "pune"));
    expect(both).toHaveLength(2);
    expect(isSaved(both, "pune", "1")).toBe(true);
  });

  it("drops the stop saved longest ago past the limit", () => {
    const store = memory();
    for (let i = 0; i <= MAX_SAVED; i++) {
      toggleStop(store, stop(String(i)));
    }
    const kept = loadStops(store);
    expect(kept).toHaveLength(MAX_SAVED);
    expect(kept[0]!.stopId).toBe(String(MAX_SAVED));
    expect(isSaved(kept, "delhi", "0")).toBe(false);
  });

  it("still answers when the browser will not store anything", () => {
    const refusing = { getItem: () => null, setItem: () => {
      throw new DOMException("full", "QuotaExceededError");
    } };
    expect(toggleStop(refusing, stop("a")).map((s) => s.stopId)).toEqual(["a"]);
  });
});
