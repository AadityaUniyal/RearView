import { apiBase, forward } from "../../../lib/proxy";

// Every answer comes from the RearView server as it is now; nothing here is cached or built ahead.
export const dynamic = "force-dynamic";

function handle(request: Request): Promise<Response> {
  return forward(request, apiBase());
}

export const GET = handle;
export const HEAD = handle;
export const POST = handle;
export const PUT = handle;
export const DELETE = handle;
