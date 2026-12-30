import type { Metadata } from "next";
import StopView from "../../../../../components/StopView";
import { fromSegment, segment } from "../../../../../lib/api";
import type { StopRoutes } from "../../../../../lib/stop";
import { serverJson } from "../../../../../lib/server";

type Props = { params: Promise<{ slug: string; stop: string }> };

/** The stop's name, for the tab and for shared links; its id when the server cannot say. */
export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { slug, stop } = await params;
  const id = fromSegment(stop);
  const answer = await serverJson<StopRoutes>(`/api/cities/${segment(fromSegment(slug))}/stops/${segment(id)}/routes`);
  return { title: answer?.stop.name ?? id };
}

export default async function StopPage({ params }: Props) {
  const { slug, stop } = await params;
  return <StopView city={fromSegment(slug)} stopId={fromSegment(stop)} />;
}
