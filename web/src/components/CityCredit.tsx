import { creditLines } from "../lib/cities";

/** Who publishes a city's data, as its licence asks, and that RearView is not theirs or any authority's. */
export default function CityCredit({ publisher, licenceNote }: { publisher: string; licenceNote: string }) {
  const { credit, unofficial } = creditLines(publisher, licenceNote);
  return (
    <footer className="credit">
      {credit && <p>{credit}</p>}
      <p>{unofficial}</p>
    </footer>
  );
}
