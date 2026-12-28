import type { Metadata } from "next";
import CityView from "../../../components/CityView";
import { fromSegment, type City } from "../../../lib/api";
import { serverJson } from "../../../lib/server";

type Props = { params: Promise<{ slug: string }> };

/** The city's name for the tab and for shared links; its short name when the server cannot say. */
export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const slug = fromSegment((await params).slug);
  const answer = await serverJson<{ cities: City[] }>("/api/cities");
  if (answer === null) {
    return { title: slug };
  }
  return { title: answer.cities.find((c) => c.slug === slug)?.name ?? "No such city" };
}

export default async function CityPage({ params }: Props) {
  const { slug } = await params;
  return <CityView slug={fromSegment(slug)} />;
}
