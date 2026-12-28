import type { Metadata } from "next";
import { Suspense } from "react";
import ReplayView from "../../../../../../components/ReplayView";
import { fromSegment, segment, type Route } from "../../../../../../lib/api";
import { serverJson } from "../../../../../../lib/server";

type Props = { params: Promise<{ slug: string; route: string }> };

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { slug, route } = await params;
  const id = fromSegment(route);
  const answer = await serverJson<{ routes: Route[] }>(`/api/cities/${segment(fromSegment(slug))}/routes`);
  return { title: `Replay route ${answer?.routes.find((r) => r.id === id)?.name ?? id}` };
}

export default async function ReplayPage({ params }: Props) {
  const { slug, route } = await params;
  // The chosen day and hour live in the address, which the page reads in the browser.
  return (
    <Suspense>
      <ReplayView city={fromSegment(slug)} routeId={fromSegment(route)} />
    </Suspense>
  );
}
