import { describe, expect, it } from "vitest";
import { apiBase, DEFAULT_API_URL, forward, MAX_BODY_BYTES, publicLocation, readLimited, upstreamUrl } from "./proxy";

type Sent = { url: string; init: RequestInit };

function server(answer: () => Response): { fetch: typeof fetch; sent: Sent[] } {
  const sent: Sent[] = [];
  const fake = (async (input: RequestInfo | URL, init?: RequestInit) => {
    sent.push({ url: String(input), init: init ?? {} });
    return answer();
  }) as typeof fetch;
  return { fetch: fake, sent };
}

const base = new URL("http://rearview-server:8080");

describe("apiBase", () => {
  it("defaults to a server on this machine", () => {
    expect(apiBase({}).href).toBe(DEFAULT_API_URL + "/");
    expect(apiBase({ REARVIEW_API_URL: "  " }).href).toBe(DEFAULT_API_URL + "/");
  });

  it("takes the server's address from the environment", () => {
    expect(apiBase({ REARVIEW_API_URL: "https://api.example.org/rearview" }).href)
      .toBe("https://api.example.org/rearview");
  });

  it("refuses an address that is not a plain http base URL", () => {
    expect(() => apiBase({ REARVIEW_API_URL: "not a url" })).toThrow("not a valid URL");
    expect(() => apiBase({ REARVIEW_API_URL: "file:///etc/passwd" })).toThrow("http:// or https://");
    expect(() => apiBase({ REARVIEW_API_URL: "http://user:secret@host" })).toThrow("plain base URL");
    expect(() => apiBase({ REARVIEW_API_URL: "http://host/?a=1" })).toThrow("plain base URL");
  });

  it("never repeats the address it refused, which may hold a secret", () => {
    expect(() => apiBase({ REARVIEW_API_URL: "http://user:hunter2@host" })).toThrow(/^(?!.*hunter2)/);
  });
});

describe("upstreamUrl", () => {
  it("keeps the path and query under the server's base", () => {
    expect(upstreamUrl("http://web/api/cities/dl/live?route=534", base)?.href)
      .toBe("http://rearview-server:8080/api/cities/dl/live?route=534");
    expect(upstreamUrl("http://web/api/cities", new URL("https://host/base/"))?.href)
      .toBe("https://host/base/api/cities");
  });

  it("keeps an encoded slash inside its id", () => {
    expect(upstreamUrl("http://web/api/cities/dl/routes/534%2FA/stops", base)?.pathname)
      .toBe("/api/cities/dl/routes/534%2FA/stops");
  });

  it("will not step outside /api", () => {
    expect(upstreamUrl("http://web/api/../actuator", base)).toBeNull();
    expect(upstreamUrl("http://web/api/%2e%2e/actuator", base)).toBeNull();
    expect(upstreamUrl("http://web/apix", base)).toBeNull();
  });
});

describe("publicLocation", () => {
  it("hides the server's own address", () => {
    expect(publicLocation("http://rearview-server:8080/api/admin/feeds/dl", base)).toBe("/api/admin/feeds/dl");
    expect(publicLocation("/api/admin/feeds/dl", base)).toBe("/api/admin/feeds/dl");
    expect(publicLocation("https://host/base/api/x?y=1", new URL("https://host/base"))).toBe("/api/x?y=1");
  });

  it("leaves other places alone", () => {
    expect(publicLocation("https://elsewhere.example/x", base)).toBe("https://elsewhere.example/x");
  });
});

describe("forward", () => {
  it("passes on only the headers the API uses", async () => {
    const { fetch, sent } = server(() => Response.json({ ok: true }));
    await forward(new Request("http://web/api/admin/session", {
      headers: { authorization: "Bearer t", accept: "application/json", cookie: "a=b", "x-other": "1" },
    }), base, fetch);
    const headers = new Headers(sent[0]?.init.headers);
    expect(headers.get("authorization")).toBe("Bearer t");
    expect(headers.get("accept")).toBe("application/json");
    expect(headers.get("cookie")).toBeNull();
    expect(headers.get("x-other")).toBeNull();
    expect(sent[0]?.init.redirect).toBe("manual");
  });

  it("sends the body of a write", async () => {
    const { fetch, sent } = server(() => new Response(null, { status: 201, headers: { location: "/api/admin/feeds/dl" } }));
    const answer = await forward(new Request("http://web/api/admin/feeds", {
      method: "POST", headers: { "content-type": "application/json" }, body: '{"id":"dl"}',
    }), base, fetch);
    expect(sent[0]?.init.method).toBe("POST");
    expect(new TextDecoder().decode(sent[0]?.init.body as ArrayBuffer)).toBe('{"id":"dl"}');
    expect(answer.status).toBe(201);
    expect(answer.headers.get("location")).toBe("/api/admin/feeds/dl");
  });

  it("refuses a body over the limit without asking the server", async () => {
    const { fetch, sent } = server(() => new Response(null, { status: 204 }));
    const big = "x".repeat(MAX_BODY_BYTES + 1);
    const declared = await forward(new Request("http://web/api/admin/session", {
      method: "POST", headers: { "content-type": "application/json" }, body: big,
    }), base, fetch);
    expect(declared.status).toBe(413);
    const encoded = new TextEncoder().encode(big);
    const streamed = new ReadableStream<Uint8Array>({
      start(controller) {
        for (let at = 0; at < encoded.length; at += 4096) {
          controller.enqueue(encoded.slice(at, at + 4096));
        }
        controller.close();
      },
    });
    const undeclared = await forward(new Request("http://web/api/admin/session", {
      method: "POST", body: streamed, duplex: "half",
    } as RequestInit), base, fetch);
    expect(undeclared.status).toBe(413);
    expect(sent).toHaveLength(0);
  });

  it("reads a body of exactly the limit", async () => {
    const body = await readLimited(new Request("http://web/api/x", { method: "POST", body: "y".repeat(MAX_BODY_BYTES) }));
    expect(body?.byteLength).toBe(MAX_BODY_BYTES);
  });

  it("passes back the status, body and the headers that matter", async () => {
    const { fetch } = server(() => new Response('{"error":"sign in first"}', {
      status: 401,
      headers: {
        "content-type": "application/json",
        "www-authenticate": 'Bearer realm="rearview"',
        "set-cookie": "s=1",
        server: "internal",
      },
    }));
    const answer = await forward(new Request("http://web/api/admin/feeds"), base, fetch);
    expect(answer.status).toBe(401);
    expect(await answer.json()).toEqual({ error: "sign in first" });
    expect(answer.headers.get("www-authenticate")).toBe('Bearer realm="rearview"');
    expect(answer.headers.get("set-cookie")).toBeNull();
    expect(answer.headers.get("server")).toBeNull();
  });

  it("answers 502 when the server cannot be reached", async () => {
    const down = (async () => {
      throw new TypeError("connect ECONNREFUSED rearview-server:8080");
    }) as typeof fetch;
    const answer = await forward(new Request("http://web/api/cities"), base, down);
    expect(answer.status).toBe(502);
    const body = await answer.text();
    expect(body).toContain("cannot be reached");
    expect(body).not.toContain("rearview-server");
  });

  it("answers 404 without asking the server for anything outside /api", async () => {
    const { fetch, sent } = server(() => Response.json({}));
    const answer = await forward(new Request("http://web/elsewhere"), base, fetch);
    expect(answer.status).toBe(404);
    expect(sent).toHaveLength(0);
  });

  it("sends no body back for HEAD or 204", async () => {
    const { fetch } = server(() => new Response(null, { status: 204 }));
    const answer = await forward(new Request("http://web/api/admin/session", { method: "DELETE" }), base, fetch);
    expect(answer.status).toBe(204);
    expect(answer.body).toBeNull();
  });
});
