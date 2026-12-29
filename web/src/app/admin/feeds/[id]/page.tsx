import type { Metadata } from "next";
import AdminArea from "../../../../components/AdminArea";
import { fromSegment } from "../../../../lib/api";

type Props = { params: Promise<{ id: string }> };

// The feed's name stays off the tab title: it would need the session, which only the browser tab holds.
export const metadata: Metadata = { title: "Feed" };

export default async function FeedPage({ params }: Props) {
  return <AdminArea page="feed" id={fromSegment((await params).id)} />;
}
