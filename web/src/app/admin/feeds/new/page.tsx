import type { Metadata } from "next";
import AdminArea from "../../../../components/AdminArea";

export const metadata: Metadata = { title: "Add a feed" };

export default function NewFeedPage() {
  return <AdminArea page="feed" id={null} />;
}
