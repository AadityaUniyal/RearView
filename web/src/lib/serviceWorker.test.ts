import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { fileURLToPath } from "node:url";
import { runInNewContext } from "node:vm";
import { describe, expect, it } from "vitest";

const ORIGIN = "https://rearview.example";

type Policy = (request: { url: string; method: string; mode: string; headers: Headers }) => string | null;

/** Runs public/sw.js as a browser would, with just enough of a worker's global scope to load it. */
function loadPolicy(): Policy {
  const self = { location: new URL(`${ORIGIN}/sw.js?v=test`), addEventListener() {} } as Record<string, unknown>;
  const code = readFileSync(new URL("../../public/sw.js", import.meta.url), "utf8");
  runInNewContext(code, { self, URL, caches: {}, fetch });
  return self.rearviewPolicy as Policy;
}

const policy = loadPolicy();

function ask(path: string, { method = "GET", mode = "navigate", headers = {} } = {}) {
  const url = path.startsWith("http") ? path : ORIGIN + path;
  return policy({ url, method, mode, headers: new Headers(headers) });
}

/** Every admin page the app has, as an address: each page.tsx under src/app/admin, a sample value in each [slot]. */
function adminPages(): string[] {
  const app = fileURLToPath(new URL("../app", import.meta.url));
  const pages: string[] = [];
  const walk = (dir: string) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      if (entry.isDirectory()) walk(join(dir, entry.name));
      else if (entry.name === "page.tsx") pages.push("/" + relative(app, dir).replaceAll("\\", "/"));
    }
  };
  walk(join(app, "admin"));
  return pages.map((p) => p.replace(/\[[^\]]+\]/g, "dl"));
}

/** Every admin endpoint the server maps, read from its controllers, with a sample value in each {slot}. */
function adminEndpoints(): string[] {
  const api = new URL("../../../rearview-server/src/main/java/io/github/aadityauniyal/rearview/api/", import.meta.url);
  const dir = fileURLToPath(api);
  const paths = new Set<string>();
  for (const file of readdirSync(dir).filter((f) => f.startsWith("Admin") && f.endsWith(".java"))) {
    for (const [, path = ""] of readFileSync(join(dir, file), "utf8").matchAll(/Mapping\("([^"]+)"\)/g)) {
      paths.add(path.replace(/\{[^}]+\}/g, "dl"));
    }
  }
  return [...paths];
}

describe("service worker", () => {
  it("never caches any admin page the app has", () => {
    const pages = adminPages();
    expect(pages).toEqual(expect.arrayContaining(["/admin", "/admin/feeds/new", "/admin/feeds/dl"]));
    for (const page of pages) expect(ask(page), page).toBeNull();
  });

  it("never caches any admin endpoint the server has", () => {
    const endpoints = adminEndpoints();
    expect(endpoints.length).toBeGreaterThan(5);
    for (const endpoint of endpoints) {
      expect(endpoint.startsWith("/api/admin/")).toBe(true);
      expect(ask(endpoint, { mode: "cors" }), endpoint).toBeNull();
    }
  });

  it("never caches the admin area, however its address is written", () => {
    for (const path of [
      "/admin",
      "/admin/",
      "/admin/feeds/dl",
      "/ADMIN/feeds",
      "/%61dmin",
      "//admin",
      "/api/admin/feeds",
      "/api/%61dmin/feeds/dl/health",
    ]) {
      expect(ask(path), path).toBeNull();
      expect(ask(path, { mode: "cors" }), path).toBeNull();
    }
  });

  it("does not take a page that only starts like admin for the admin area", () => {
    expect(ask("/administrative-areas")).toBe("page");
  });

  it("leaves the API, other sites, writes and soft-navigation data to the network", () => {
    expect(ask("/api/cities", { mode: "cors" })).toBeNull();
    expect(ask("https://tiles.openfreemap.org/planet/1/2/3.pbf", { mode: "cors" })).toBeNull();
    expect(ask("/city/sim", { method: "POST" })).toBeNull();
    expect(ask("/city/sim?_rsc=abc", { mode: "cors" })).toBeNull();
    expect(ask("/city/sim", { mode: "cors", headers: { RSC: "1" } })).toBeNull();
    expect(ask("/%E0%A4%A")).toBeNull();
  });

  it("keeps build files and icons, and pages for when there is no signal", () => {
    expect(ask("/_next/static/chunks/app.js", { mode: "no-cors" })).toBe("static");
    expect(ask("/icons/icon-192.png", { mode: "no-cors" })).toBe("static");
    expect(ask("/maplibre/maplibre-gl-worker.mjs", { mode: "cors" })).toBe("static");
    expect(ask("/")).toBe("page");
    expect(ask("/city/sim/stop/R1-S2?at=08%3A40&day=weekday")).toBe("page");
  });
});
