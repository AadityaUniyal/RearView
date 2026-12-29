import { describe, expect, it } from "vitest";
import {
  addFeed, clearSession, emptyForm, formFrom, healthRows, loadSession, requestFor, saveSession, signedOut,
  stateTone, suggestSlug, testFeed, type FeedHealth, type FeedView,
} from "./admin";
import { ApiError } from "./api";

function memoryStore() {
  const values = new Map<string, string>();
  return {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => void values.set(key, value),
    removeItem: (key: string) => void values.delete(key),
  };
}

const saved: FeedView = {
  id: "dtc-buses", number: 2, slug: "delhi", city: "Delhi", agency: "Delhi buses",
  staticGtfsUrl: "https://example.org/gtfs.zip", liveUrl: "https://example.org/vp.pb", keyPlacement: "QUERY_PARAMETER",
  keyName: "key", hasKey: true, pollIntervalSeconds: 10, licenceNote: "credit the publisher", status: "ACTIVE",
  state: "polling", stateDetail: "", addedAt: "2026-12-01T00:00:00Z", changedAt: "2026-12-01T00:00:00Z",
};

describe("the session", () => {
  it("is kept, read back and cleared", () => {
    const store = memoryStore();
    expect(loadSession(store)).toBeNull();
    saveSession(store, { name: "asha", token: "t0k3n" });
    expect(loadSession(store)).toEqual({ name: "asha", token: "t0k3n" });
    clearSession(store);
    expect(loadSession(store)).toBeNull();
  });

  it("is treated as signed out when what is stored is not a session", () => {
    const store = memoryStore();
    store.setItem("rearview.admin.session", "{not json");
    expect(loadSession(store)).toBeNull();
    store.setItem("rearview.admin.session", JSON.stringify({ name: "asha", token: "" }));
    expect(loadSession(store)).toBeNull();
  });

  it("ends on a 401 and on nothing else", () => {
    expect(signedOut(new ApiError(401, "sign in first"))).toBe(true);
    expect(signedOut(new ApiError(404, "not found"))).toBe(false);
    expect(signedOut(new Error("x"))).toBe(false);
  });
});

describe("the form", () => {
  it("starts with a key field left empty, so an edit keeps the stored key", () => {
    const form = formFrom(saved);
    expect(form.key).toBe("");
    expect(form.pollIntervalSeconds).toBe("10");
    expect("key" in requestFor(form)).toBe(false);
  });

  it("sends a typed key as typed, and none for a feed that takes no key", () => {
    expect(requestFor({ ...formFrom(saved), key: " k e y " }).key).toBe(" k e y ");
    const open = requestFor({ ...formFrom(saved), keyPlacement: "NONE", key: "left over" });
    expect("key" in open).toBe(false);
    expect(open.keyName).toBe("");
  });

  it("trims the fields and leaves a poll interval that is not a number for the server to refuse", () => {
    const request = requestFor({ ...emptyForm(), id: " a ", city: " Pune ", pollIntervalSeconds: "ten" });
    expect(request.id).toBe("a");
    expect(request.city).toBe("Pune");
    expect(request.pollIntervalSeconds).toBeNull();
    expect(requestFor({ ...emptyForm(), pollIntervalSeconds: " 15 " }).pollIntervalSeconds).toBe(15);
  });

  it("suggests a short name the server accepts", () => {
    expect(suggestSlug("Navi Mumbai")).toBe("navi-mumbai");
    expect(suggestSlug("  Bengaluru (BMTC) ")).toBe("bengaluru-bmtc");
    expect(suggestSlug("Thiruvananthapuram".repeat(3))).toHaveLength(40);
    expect(suggestSlug("a".repeat(39) + " b")).toBe("a".repeat(39));
  });
});

describe("calls", () => {
  it("send the token in the header and the feed as JSON", async () => {
    let seen: { url: string; init: RequestInit } | null = null;
    const fetchImpl = (async (url: string, init: RequestInit) => {
      seen = { url, init };
      return new Response(JSON.stringify(saved), { status: 201 });
    }) as unknown as typeof fetch;

    await addFeed("t0k3n", requestFor(formFrom(saved)), fetchImpl);
    expect(seen!.url).toBe("/api/admin/feeds");
    expect(seen!.init.method).toBe("POST");
    expect(seen!.init.headers).toMatchObject({ authorization: "Bearer t0k3n", "content-type": "application/json" });
    expect(JSON.parse(String(seen!.init.body)).slug).toBe("delhi");
  });

  it("test a saved feed by its id, with no body, so its stored key is used", async () => {
    let seen: { url: string; init: RequestInit } | null = null;
    const fetchImpl = (async (url: string, init: RequestInit) => {
      seen = { url, init };
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    }) as unknown as typeof fetch;

    await testFeed("t0k3n", { id: "a/b" }, fetchImpl);
    expect(seen!.url).toBe("/api/admin/feeds/a%2Fb/test");
    expect(seen!.init.body).toBeUndefined();
  });
});

describe("reading a feed", () => {
  it("gives each state a tone, never only a colour", () => {
    expect(stateTone("polling")).toBe("good");
    expect(stateTone("failing")).toBe("critical");
    expect(stateTone("needs a key")).toBe("warning");
    expect(stateTone("paused")).toBe("neutral");
  });

  it("writes a health report as rows, with a dash where nothing was measured", () => {
    const health: FeedHealth = {
      snapshots: 2880, unparseable: 3, differential: 0, vehiclesMin: 410, vehiclesMedian: 1200, vehiclesMax: 1350,
      distinctVehicles: 1500, pings: 3_400_000, droppedEntities: 0, badPositionShare: 0.002, duplicateShare: 0,
      tripShare: 0.93, noTimestampShare: 0, reports: 900_000, reportIntervalMedian: 10, reportIntervalP90: -1,
      reportAgeMedian: 12, reportAgeP90: 40, futureReportShare: 0, liveTrips: 5000, liveTripsInStaticGtfs: -1,
      staticGtfsProblems: { "stop_times: unknown stop": 4 }, warnings: [],
    };
    const rows = healthRows(health);
    const row = (label: string) => rows.find((r) => r.label === label);
    expect(row("Snapshots")).toEqual({ label: "Snapshots", value: "2,880", note: "3 not GTFS-Realtime" });
    expect(row("Positions")?.value).toBe("34,00,000");
    expect(row("Bad positions")?.value).toBe("0.2%");
    expect(row("Name a trip")?.value).toBe("93%");
    expect(row("Time between a bus's reports")?.note).toBe("– for the slowest tenth");
    expect(row("Live trip ids")?.note).toBe("no timetable to check them against");
    expect(row("Timetable: stop_times: unknown stop")?.value).toBe("4");
  });
});
