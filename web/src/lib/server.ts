import { apiBase, upstreamUrl } from "./proxy";

/**
 * Reads the API from the web app's own server, for page titles. It asks the same address the proxy would, gives
 * up after two seconds, and answers null rather than failing the page.
 */
export async function serverJson<T>(path: string): Promise<T | null> {
  try {
    const url = upstreamUrl(`http://web${path}`, apiBase());
    if (url === null) {
      return null;
    }
    const answer = await fetch(url, { cache: "no-store", signal: AbortSignal.timeout(2000) });
    return answer.ok ? ((await answer.json()) as T) : null;
  } catch {
    return null;
  }
}
