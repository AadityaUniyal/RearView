import type { NextConfig } from "next";
import { SECURITY_HEADERS } from "./src/lib/securityHeaders";

const config: NextConfig = {
  reactStrictMode: true,
  poweredByHeader: false,
  // A server.js with only the files it needs, for the container image (web/Dockerfile).
  output: "standalone",
  async headers() {
    return [{ source: "/:path*", headers: SECURITY_HEADERS }];
  },
};

export default config;
