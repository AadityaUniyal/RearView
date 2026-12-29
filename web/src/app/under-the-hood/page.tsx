import type { Metadata } from "next";
import Link from "next/link";
import EngineStatsView from "../../components/EngineStatsView";

export const metadata: Metadata = {
  title: "Under the hood",
  description: "How RearView keeps every bus position it hears: Sediment, a log-structured storage engine.",
};

export default function UnderTheHoodPage() {
  return (
    <article className="doc">
      <Link href="/" className="back">
        Cities
      </Link>
      <h1>Under the hood</h1>
      <p className="lead">
        Every few seconds RearView asks each city&apos;s feed where its buses are and keeps every answer. That is a
        steady stream of small writes, far more than are ever read back, which is what a log-structured merge tree
        is built for. RearView keeps them in <strong>Sediment</strong>, a storage engine
        written for it from scratch in Java with nothing but the JDK.
      </p>
      <ol className="steps">
        <li>
          A position is appended to a log on disk first. Positions are not forced to disk one by one, so a crash can
          lose the last few seconds of them, but the engine always recovers every write up to some point, in order.
        </li>
        <li>It goes into a sorted table in memory. When that fills, it is written out whole as a file in level 0.</li>
        <li>
          In the background, compaction merges files into deeper, larger levels and drops copies of a key that
          nothing can read any more.
        </li>
        <li>
          Each file carries a Bloom filter, so a lookup can skip most files without reading them, and an index of
          its blocks, so it reads one block of the rest.
        </li>
      </ol>
      <p>These are the engine&apos;s own counters for this server.</p>
      <EngineStatsView />
    </article>
  );
}
