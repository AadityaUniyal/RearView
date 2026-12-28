import type { Metadata } from "next";
import { Suspense } from "react";
import RouteView from "../../../../../components/RouteView";
import { fromSegment, segment, type Route } from "../../../../../lib/api";
import { serverJson } from "../../../../../lib/server";

type Props = { params: Promise<{ slug: string; route: string }> };

/** "Route 534" by the number people know it by; its id when the server cannot say. */
export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { slug, route } = await params;
  const id = fromSegment(route);
  const answer = await serverJson<{ routes: Route[] }>(`/api/cities/${segment(fromSegment(slug))}/routes`);
  return { title: `Route ${answer?.routes.find((r) => r.id === id)?.name ?? id}` };
}

export default async function RoutePage({ params }: Props) {
  const { slug, route } = await params;
  // The chosen direction and stop live in the address, which the page reads in the browser.
  return (
    <Suspense>
      <RouteView city={fromSegment(slug)} routeId={fromSegment(route)} />
    </Suspense>
  );
}
