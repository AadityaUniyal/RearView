import type { Metadata } from "next";
import CityView from "../../../components/CityView";
import type { City } from "../../../lib/api";
import { apiBase, upstreamUrl } from "../../../lib/proxy";

type Props = { params: Promise<{ slug: string }> };

/** The city's name for the tab and for shared links; its short name when the server cannot say. */
export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { slug } = await params;
  try {
    // The same address the proxy would use, so a server under a path prefix is asked at the right place.
    const url = upstreamUrl("http://web/api/cities", apiBase());
    const answer = await fetch(url!, { cache: "no-store", signal: AbortSignal.timeout(2000) });
    const { cities } = (await answer.json()) as { cities: City[] };
    const city = cities.find((c) => c.slug === slug);
    return { title: city ? city.name : "No such city" };
  } catch {
    return { title: slug };
  }
}

export default async function CityPage({ params }: Props) {
  const { slug } = await params;
  return <CityView slug={slug} />;
}
