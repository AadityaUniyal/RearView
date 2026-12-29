/**
 * The admin pages' side of the admin API: signing in, feeds, tests and health. The session token lives in this
 * tab's sessionStorage, so it is gone when the tab closes and is never sent by the browser on its own: every call
 * puts it in the Authorization header itself.
 */
import { ApiError, getJson, segment } from "./api";

export type KeyPlacement = "NONE" | "QUERY_PARAMETER" | "HEADER";

/** A feed as the API shows it: never its key, only whether it has one. */
export type FeedView = {
  id: string;
  number: number;
  slug: string;
  city: string;
  agency: string;
  staticGtfsUrl: string;
  liveUrl: string;
  keyPlacement: KeyPlacement;
  keyName: string;
  hasKey: boolean;
  pollIntervalSeconds: number;
  licenceNote: string;
  status: "ACTIVE" | "PAUSED";
  state: string;
  stateDetail: string;
  addedAt: string;
  changedAt: string;
};

export type TestView = {
  ok: boolean;
  message: string;
  warnings: string[];
  bytes: number;
  vehicles: number;
  withTrip: number;
  ageSeconds: number | null;
};

/** Shares are 0 to 1; times are seconds, and -1 where there was nothing to measure. */
export type FeedHealth = {
  snapshots: number;
  unparseable: number;
  differential: number;
  vehiclesMin: number;
  vehiclesMedian: number;
  vehiclesMax: number;
  distinctVehicles: number;
  pings: number;
  droppedEntities: number;
  badPositionShare: number;
  duplicateShare: number;
  tripShare: number;
  noTimestampShare: number;
  reports: number;
  reportIntervalMedian: number;
  reportIntervalP90: number;
  reportAgeMedian: number;
  reportAgeP90: number;
  futureReportShare: number;
  liveTrips: number;
  liveTripsInStaticGtfs: number;
  staticGtfsProblems: Record<string, number>;
  warnings: string[];
};

export type HealthPeriod = { from: string; to: string; complete: boolean; health: FeedHealth };

export type HealthView = { id: string; state: string; stateDetail: string; periods: HealthPeriod[] };

export type Session = { name: string; token: string };

const STORAGE_KEY = "rearview.admin.session";

type Store = Pick<Storage, "getItem" | "setItem" | "removeItem">;

export function loadSession(store: Store): Session | null {
  try {
    const value: unknown = JSON.parse(store.getItem(STORAGE_KEY) ?? "null");
    if (value && typeof value === "object" && "name" in value && "token" in value
        && typeof value.name === "string" && typeof value.token === "string" && value.token) {
      return { name: value.name, token: value.token };
    }
  } catch {
    // Something else wrote there; treat it as signed out.
  }
  return null;
}

export function saveSession(store: Store, session: Session): void {
  store.setItem(STORAGE_KEY, JSON.stringify(session));
}

export function clearSession(store: Store): void {
  store.removeItem(STORAGE_KEY);
}

/** True when the answer means the session is over and the admin must sign in again. */
export function signedOut(error: unknown): boolean {
  return error instanceof ApiError && error.status === 401;
}

function call<T>(token: string | null, path: string, method = "GET", body?: unknown, init: RequestInit = {},
    fetchImpl?: typeof fetch): Promise<T> {
  const headers: Record<string, string> = {};
  if (token) {
    headers.authorization = `Bearer ${token}`;
  }
  if (body !== undefined) {
    headers["content-type"] = "application/json";
  }
  return getJson<T>(path, { ...init, method, headers, body: body === undefined ? undefined : JSON.stringify(body) },
    fetchImpl);
}

export function signIn(name: string, password: string, fetchImpl?: typeof fetch): Promise<Session> {
  return call<Session>(null, "/api/admin/session", "POST", { name, password }, {}, fetchImpl);
}

export function signOut(token: string, fetchImpl?: typeof fetch): Promise<unknown> {
  return call(token, "/api/admin/session", "DELETE", undefined, {}, fetchImpl);
}

export async function feeds(token: string, init?: RequestInit, fetchImpl?: typeof fetch): Promise<FeedView[]> {
  return (await call<{ feeds: FeedView[] }>(token, "/api/admin/feeds", "GET", undefined, init, fetchImpl)).feeds;
}

export function feed(token: string, id: string, init?: RequestInit, fetchImpl?: typeof fetch): Promise<FeedView> {
  return call(token, `/api/admin/feeds/${segment(id)}`, "GET", undefined, init, fetchImpl);
}

export function addFeed(token: string, body: FeedRequest, fetchImpl?: typeof fetch): Promise<FeedView> {
  return call(token, "/api/admin/feeds", "POST", body, {}, fetchImpl);
}

export function editFeed(token: string, id: string, body: FeedRequest, fetchImpl?: typeof fetch): Promise<FeedView> {
  return call(token, `/api/admin/feeds/${segment(id)}`, "PUT", body, {}, fetchImpl);
}

export function setPaused(token: string, id: string, paused: boolean, fetchImpl?: typeof fetch): Promise<FeedView> {
  return call(token, `/api/admin/feeds/${segment(id)}/${paused ? "pause" : "resume"}`, "POST", undefined, {},
    fetchImpl);
}

export function removeFeed(token: string, id: string, fetchImpl?: typeof fetch): Promise<unknown> {
  return call(token, `/api/admin/feeds/${segment(id)}`, "DELETE", undefined, {}, fetchImpl);
}

/** Tests a feed as typed, before saving it, or, with no body, a saved feed with its stored key. */
export function testFeed(token: string, target: { draft: FeedRequest } | { id: string },
    fetchImpl?: typeof fetch): Promise<TestView> {
  return "draft" in target
    ? call(token, "/api/admin/feeds/test", "POST", target.draft, {}, fetchImpl)
    : call(token, `/api/admin/feeds/${segment(target.id)}/test`, "POST", undefined, {}, fetchImpl);
}

export function health(token: string, id: string, init?: RequestInit, fetchImpl?: typeof fetch):
    Promise<HealthView> {
  return call(token, `/api/admin/feeds/${segment(id)}/health`, "GET", undefined, init, fetchImpl);
}

/** The form as typed: every field a string, as inputs give them. */
export type FeedForm = {
  id: string;
  slug: string;
  city: string;
  agency: string;
  staticGtfsUrl: string;
  liveUrl: string;
  keyPlacement: KeyPlacement;
  keyName: string;
  pollIntervalSeconds: string;
  licenceNote: string;
  key: string;
};

export type FeedRequest = Omit<FeedForm, "pollIntervalSeconds" | "key"> & {
  pollIntervalSeconds: number | null;
  key?: string;
};

export function emptyForm(): FeedForm {
  return { id: "", slug: "", city: "", agency: "", staticGtfsUrl: "", liveUrl: "", keyPlacement: "NONE",
    keyName: "", pollIntervalSeconds: "30", licenceNote: "", key: "" };
}

/** A saved feed's settings in the form; the key field starts empty, as the key is never sent back. */
export function formFrom(view: FeedView): FeedForm {
  return { id: view.id, slug: view.slug, city: view.city, agency: view.agency, staticGtfsUrl: view.staticGtfsUrl,
    liveUrl: view.liveUrl, keyPlacement: view.keyPlacement, keyName: view.keyName,
    pollIntervalSeconds: String(view.pollIntervalSeconds), licenceNote: view.licenceNote, key: "" };
}

/**
 * What to send for the form. The key goes only when one is typed and the feed takes one: left empty on an edit,
 * the stored key stays. The server checks everything else and says what to fix.
 */
export function requestFor(form: FeedForm): FeedRequest {
  const seconds = form.pollIntervalSeconds.trim();
  const request: FeedRequest = {
    id: form.id.trim(),
    slug: form.slug.trim(),
    city: form.city.trim(),
    agency: form.agency.trim(),
    staticGtfsUrl: form.staticGtfsUrl.trim(),
    liveUrl: form.liveUrl.trim(),
    keyPlacement: form.keyPlacement,
    keyName: form.keyPlacement === "NONE" ? "" : form.keyName.trim(),
    pollIntervalSeconds: /^\d+$/.test(seconds) ? Number(seconds) : null,
    licenceNote: form.licenceNote.trim(),
  };
  if (form.keyPlacement !== "NONE" && form.key !== "") {
    request.key = form.key;
  }
  return request;
}

/** A short name for the URL, made from the city's name: "Navi Mumbai" → "navi-mumbai". */
export function suggestSlug(city: string): string {
  return city.normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "").slice(0, 40).replace(/-+$/g, "");
}

/** How a feed's state reads at a glance: always with its words, never by colour alone. */
export function stateTone(state: string): "good" | "warning" | "critical" | "neutral" {
  switch (state) {
    case "polling":
      return "good";
    case "loading timetable":
    case "needs a key":
      return "warning";
    case "failing":
      return "critical";
    default:
      return "neutral";
  }
}

const percent = (share: number) => `${(share * 100).toFixed(share > 0 && share < 0.1 ? 1 : 0)}%`;
const seconds = (value: number) => (value < 0 ? "–" : `${value} s`);

export type HealthRow = { label: string; value: string; note?: string };

/** A health report as rows to show, in the words the console report uses. */
export function healthRows(h: FeedHealth): HealthRow[] {
  const rows: HealthRow[] = [
    { label: "Snapshots", value: h.snapshots.toLocaleString("en-IN"),
      note: [h.unparseable > 0 ? `${h.unparseable} not GTFS-Realtime` : "",
        h.differential > 0 ? `${h.differential} differential` : ""].filter(Boolean).join(", ") || undefined },
    { label: "Buses per snapshot", value: `${h.vehiclesMedian} median`,
      note: `${h.vehiclesMin} to ${h.vehiclesMax}; ${h.distinctVehicles.toLocaleString("en-IN")} distinct` },
    { label: "Positions", value: h.pings.toLocaleString("en-IN"),
      note: h.droppedEntities > 0 ? `${h.droppedEntities.toLocaleString("en-IN")} vehicle entries dropped` : undefined },
    { label: "Bad positions", value: percent(h.badPositionShare) },
    { label: "Listed twice in a snapshot", value: percent(h.duplicateShare) },
    { label: "Name a trip", value: percent(h.tripShare), note: "a bus with no trip cannot be tied to a route" },
    { label: "No timestamp", value: percent(h.noTimestampShare) },
    { label: "Time between a bus's reports", value: `${seconds(h.reportIntervalMedian)} median`,
      note: `${seconds(h.reportIntervalP90)} for the slowest tenth` },
    { label: "Report age when first seen", value: `${seconds(h.reportAgeMedian)} median`,
      note: `${seconds(h.reportAgeP90)} for the oldest tenth` },
    { label: "Stamped in the future", value: percent(h.futureReportShare) },
    { label: "Live trip ids", value: h.liveTrips.toLocaleString("en-IN"),
      note: h.liveTripsInStaticGtfs < 0 ? "no timetable to check them against"
        : `${h.liveTripsInStaticGtfs.toLocaleString("en-IN")} in the timetable` },
  ];
  for (const [kind, count] of Object.entries(h.staticGtfsProblems).sort(([a], [b]) => a.localeCompare(b))) {
    rows.push({ label: `Timetable: ${kind}`, value: count.toLocaleString("en-IN"), note: "rows skipped" });
  }
  return rows;
}
