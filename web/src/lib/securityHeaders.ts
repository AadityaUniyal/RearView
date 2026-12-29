/**
 * Headers sent with every page. The admin pages hold a session token, so no other site may frame them to trick a
 * click (clickjacking); the rest narrow what a page could be made to do if something ever slipped into it.
 *
 * A full Content-Security-Policy for scripts is not set: Next.js puts inline scripts in each page, and a policy
 * that allows them would add little. HSTS belongs to whatever terminates HTTPS in front of the app.
 */
export const SECURITY_HEADERS: { key: string; value: string }[] = [
  {
    key: "Content-Security-Policy",
    value: "frame-ancestors 'none'; base-uri 'self'; object-src 'none'; form-action 'self'",
  },
  // For browsers that do not read frame-ancestors.
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  // Map tile and style requests to another site carry this site's origin, never a page's path and query.
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=(), usb=()" },
];
