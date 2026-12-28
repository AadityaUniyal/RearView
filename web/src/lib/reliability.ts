/** Turning the reliability endpoint's cells into a weekday × hour heatmap. */

export const WEEKDAYS = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"] as const;
export type Weekday = (typeof WEEKDAYS)[number];

export type Cell = {
  weekday: Weekday;
  hour: number;
  hours: number;
  arrivals: number;
  averageWaitSeconds: number | null;
  scheduledWaitSeconds: number | null;
  excessWaitSeconds: number | null;
  worstWeekWaitSeconds: number | null;
  longestGapSeconds: number | null;
};

export type Reliability = {
  city: string;
  routeId: string;
  stopId: string;
  timezone: string;
  weeks: number;
  /** null, with no directions, before any hour is finished */
  from: string | null;
  to: string | null;
  directions: { directionId: number | null; cells: Cell[] }[];
};

/** The weeks a person can choose to look back over; the server allows 1 to 26. */
export const WEEK_CHOICES = [1, 4, 12, 26] as const;

export type Measure = "typical" | "worst";

/**
 * Wait bands in minutes. Under 5 is a bus you barely wait for; past 30 the stop is hardly served. Banded rather
 * than continuous, so a cell's shade can be read back off the key. Five bands, because one blue cannot keep six
 * steps far enough apart to tell at a glance.
 */
export const BANDS = [5, 10, 20, 30] as const;

/**
 * One blue, light to dark: a longer wait is a darker cell. Checked as an ordinal ramp: lightness rises at every
 * step by a visible amount, and the lightest still stands out from the white card (2:1).
 */
export const BAND_COLOURS = ["#84b9f3", "#519ced", "#257de0", "#1b64be", "#0e3d7e"] as const;

export function cellsFor(view: Reliability, directionId: number | null): Cell[] {
  return view.directions.find((d) => d.directionId === directionId)?.cells ?? [];
}

/** The cells by weekday (0 = Monday) and hour, with null where no hour was finished. */
export function grid(cells: Cell[]): (Cell | null)[][] {
  const out: (Cell | null)[][] = WEEKDAYS.map(() => Array.from({ length: 24 }, () => null));
  for (const cell of cells) {
    const day = WEEKDAYS.indexOf(cell.weekday);
    if (day >= 0 && cell.hour >= 0 && cell.hour < 24) {
      out[day]![cell.hour] = cell;
    }
  }
  return out;
}

export function measured(cell: Cell | null, measure: Measure): number | null {
  if (!cell) {
    return null;
  }
  return measure === "typical" ? cell.averageWaitSeconds : cell.worstWeekWaitSeconds;
}

/** Which band a wait falls in, 0 for the shortest; null when there is no wait to show. */
export function band(seconds: number | null): number | null {
  if (seconds === null || !Number.isFinite(seconds) || seconds < 0) {
    return null;
  }
  const minutes = seconds / 60;
  const index = BANDS.findIndex((limit) => minutes < limit);
  return index === -1 ? BANDS.length : index;
}

/** A cell's fill; null for one with nothing measured, which is drawn as an outline instead of a shade. */
export function colour(seconds: number | null): string | null {
  const index = band(seconds);
  return index === null ? null : BAND_COLOURS[index]!;
}

/** The key's words for each band: "under 5 min", "5–10 min", …, "30 min or more". */
export function bandLabels(): string[] {
  const labels: string[] = [`under ${BANDS[0]} min`];
  for (let i = 1; i < BANDS.length; i++) {
    labels.push(`${BANDS[i - 1]}–${BANDS[i]} min`);
  }
  labels.push(`${BANDS[BANDS.length - 1]} min or more`);
  return labels;
}

/** A wait as people say it: "under 1 min", "7 min", "1 h 5 min". */
export function formatWait(seconds: number | null): string {
  if (seconds === null || !Number.isFinite(seconds)) {
    return "not measured";
  }
  const minutes = Math.round(seconds / 60);
  if (minutes < 1) {
    return "under 1 min";
  }
  if (minutes < 60) {
    return `${minutes} min`;
  }
  const rest = minutes % 60;
  return rest === 0 ? `${minutes / 60} h` : `${Math.floor(minutes / 60)} h ${rest} min`;
}

/** How much longer than the timetable promised, or shorter: "4 min longer than timetabled". */
export function formatExcess(seconds: number | null): string {
  if (seconds === null || !Number.isFinite(seconds)) {
    return "no timetable to compare with";
  }
  const minutes = Math.round(seconds / 60);
  if (minutes === 0) {
    return "as timetabled";
  }
  return minutes > 0 ? `${formatWait(seconds)} longer than timetabled` : `${formatWait(-seconds)} shorter than timetabled`;
}

export function weekdayName(weekday: Weekday, length: "short" | "long" = "long"): string {
  const name = weekday.charAt(0) + weekday.slice(1).toLowerCase();
  return length === "short" ? name.slice(0, 3) : name;
}

export function hourRange(hour: number): string {
  const pad = (h: number) => String(h % 24).padStart(2, "0") + ":00";
  return `${pad(hour)}–${pad(hour + 1)}`;
}

/** The period covered, as dates in the city's own zone: "1 Dec – 29 Dec 2026". */
export function period(view: Reliability): string | null {
  if (!view.from || !view.to) {
    return null;
  }
  const day = new Intl.DateTimeFormat("en-IN", { day: "numeric", month: "short", timeZone: view.timezone });
  const dayYear = new Intl.DateTimeFormat("en-IN", { day: "numeric", month: "short", year: "numeric",
    timeZone: view.timezone });
  // The end is the start of the next hour, so step back a moment to name the last day covered.
  const last = new Date(Date.parse(view.to) - 1);
  return `${day.format(new Date(view.from))} – ${dayYear.format(last)}`;
}

/** The cell with the longest typical wait, for a one-line summary; ties go to the earlier one in the week. */
export function worstCell(cells: Cell[]): Cell | null {
  let worst: Cell | null = null;
  for (const cell of cells) {
    if (cell.averageWaitSeconds !== null && (worst === null || cell.averageWaitSeconds > worst.averageWaitSeconds!)) {
      worst = cell;
    }
  }
  return worst;
}
