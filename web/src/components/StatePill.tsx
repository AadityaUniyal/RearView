import { stateTone } from "../lib/admin";

const MARKS = { good: "●", warning: "▲", critical: "■", neutral: "○" } as const;

/** A feed's state in its own words, with a mark whose shape, not only its colour, says how it is doing. */
export default function StatePill({ state }: { state: string }) {
  const tone = stateTone(state);
  return (
    <span className={`state-pill ${tone}`}>
      <span aria-hidden="true">{MARKS[tone]}</span> {state}
    </span>
  );
}
