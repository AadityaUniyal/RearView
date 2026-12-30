import { describe, expect, it } from "vitest";
import { fetchedLabel, recallFigures, rememberFigure, type Figure } from "./stopFigures";

function memoryStore(initial: Record<string, string> = {}) {
  const data = new Map(Object.entries(initial));
  return {
    getItem: (k: string) => data.get(k) ?? null,
    setItem: (k: string, v: string) => void data.set(k, v),
  };
}

const figure: Figure = {
  soonest: { routeName: "101", headsign: "Line 1 stop 16", averageWaitSeconds: 300 },
  hour: 8,
  day: "weekday",
  fetchedAt: Date.UTC(2026, 11, 30, 11, 10),
};

describe("stop figures", () => {
  it("gives back what was remembered", () => {
    const store = memoryStore();
    rememberFigure(store, "sim\u0000R1-S2", figure, ["sim\u0000R1-S2"]);
    expect(recallFigures(store)).toEqual({ "sim\u0000R1-S2": figure });
  });

  it("keeps an hour with nothing measured as a figure too", () => {
    const store = memoryStore();
    const none = { ...figure, soonest: null };
    rememberFigure(store, "a", none, ["a"]);
    expect(recallFigures(store).a).toEqual(none);
  });

  it("forgets the figures of stops that are no longer saved", () => {
    const store = memoryStore();
    rememberFigure(store, "a", figure, ["a", "b"]);
    rememberFigure(store, "b", figure, ["b"]);
    expect(Object.keys(recallFigures(store))).toEqual(["b"]);
  });

  it("leaves out whatever it cannot read", () => {
    const store = memoryStore({
      "rearview.stopFigures": JSON.stringify({ good: figure, bad: { ...figure, hour: 24 }, worse: "x" }),
    });
    expect(Object.keys(recallFigures(store))).toEqual(["good"]);
    expect(recallFigures(memoryStore({ "rearview.stopFigures": "not json" }))).toEqual({});
    expect(recallFigures(memoryStore({ "rearview.stopFigures": "[]" }))).toEqual({});
  });

  it("still works in a browser that will not store anything", () => {
    const store = { getItem: () => null, setItem: () => { throw new Error("quota"); } };
    expect(() => rememberFigure(store, "a", figure, ["a"])).not.toThrow();
  });

  it("says when a figure was fetched, with the date only if it was not today", () => {
    const zone = "Asia/Kolkata";
    expect(fetchedLabel(figure.fetchedAt, figure.fetchedAt + 60_000, zone)).toBe("16:40");
    expect(fetchedLabel(figure.fetchedAt, figure.fetchedAt + 86_400_000, zone)).toBe("30 Dec, 16:40");
  });
});
