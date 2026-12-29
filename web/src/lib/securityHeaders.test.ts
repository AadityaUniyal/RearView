import { describe, expect, it } from "vitest";
import { SECURITY_HEADERS } from "./securityHeaders";

function header(name: string): string | undefined {
  return SECURITY_HEADERS.find((h) => h.key.toLowerCase() === name.toLowerCase())?.value;
}

describe("security headers", () => {
  it("let no other site frame a page", () => {
    expect(header("Content-Security-Policy")).toContain("frame-ancestors 'none'");
    expect(header("X-Frame-Options")).toBe("DENY");
  });

  it("stop type sniffing and keep paths out of other sites' referrers", () => {
    expect(header("X-Content-Type-Options")).toBe("nosniff");
    expect(header("Referrer-Policy")).toBe("strict-origin-when-cross-origin");
  });

  it("never restrict scripts, which Next.js puts inline", () => {
    expect(header("Content-Security-Policy")).not.toMatch(/script-src|default-src/);
  });
});
