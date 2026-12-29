"use client";

import AdminShell from "./AdminShell";
import FeedEditor from "./FeedEditor";
import FeedList from "./FeedList";

/** The admin pages, which all need the session kept in this tab: the feed list, or one feed (null: a new one). */
export default function AdminArea(props: { page: "feeds" } | { page: "feed"; id: string | null }) {
  return (
    <AdminShell>
      {(session, ended) =>
        props.page === "feeds" ? (
          <FeedList session={session} ended={ended} />
        ) : (
          <FeedEditor key={props.id ?? "new"} session={session} ended={ended} id={props.id} />
        )
      }
    </AdminShell>
  );
}
