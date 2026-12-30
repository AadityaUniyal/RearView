import type { NextConfig } from "next";
import { SECURITY_HEADERS } from "./src/lib/securityHeaders";

// One per build: the service worker is registered as /sw.js?v=<this>, so each release installs afresh.
const APP_VERSION = process.env.RV_VERSION || Date.now().toString(36);

const config: NextConfig = {
  env: { NEXT_PUBLIC_APP_VERSION: APP_VERSION },
  reactStrictMode: true,
  poweredByHeader: false,
  // A server.js with only the files it needs, for the container image (web/Dockerfile).
  output: "standalone",
  async headers() {
    return [{ source: "/:path*", headers: SECURITY_HEADERS }];
  },
};

export default config;
