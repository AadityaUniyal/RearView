"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { ApiError, segment } from "../lib/api";
import {
  addFeed, editFeed, emptyForm, feed as loadFeed, formFrom, removeFeed, requestFor, setPaused, signedOut,
  suggestSlug, testFeed, type FeedForm, type FeedView, type KeyPlacement, type Session, type TestView,
} from "../lib/admin";
import FeedHealthReport from "./FeedHealthReport";
import StatePill from "./StatePill";

type Props = { session: Session; ended: () => void; id: string | null };

/** Adding a feed, or a saved feed's settings, its test, its pause switch and its health. */
export default function FeedEditor({ session, ended, id }: Props) {
  const router = useRouter();
  const [saved, setSaved] = useState<FeedView | null>(null);
  const [form, setForm] = useState<FeedForm>(emptyForm);
  const [slugTouched, setSlugTouched] = useState(id !== null);
  const [busy, setBusy] = useState<string | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const [test, setTest] = useState<{ view: TestView; asSaved: boolean } | null>(null);
  const [missing, setMissing] = useState(false);

  useEffect(() => {
    if (id === null) {
      return;
    }
    const abort = new AbortController();
    loadFeed(session.token, id, { signal: abort.signal })
      .then((view) => {
        setSaved(view);
        setForm(formFrom(view));
      })
      .catch((e: unknown) => {
        if (abort.signal.aborted) {
          return;
        }
        if (signedOut(e)) {
          ended();
        } else if (e instanceof ApiError && e.status === 404) {
          setMissing(true);
        } else {
          setProblem(e instanceof ApiError ? e.message : "the feed could not be loaded");
        }
      });
    return () => abort.abort();
  }, [id, session.token, ended]);

  /** Runs one request at a time, showing what the server said if it refused. */
  const run = async (what: string, action: () => Promise<void>) => {
    setBusy(what);
    setProblem(null);
    setDone(null);
    try {
      await action();
    } catch (e) {
      if (signedOut(e)) {
        ended();
      } else {
        setProblem(e instanceof ApiError ? e.message : "the request could not be sent");
      }
    } finally {
      setBusy(null);
    }
  };

  const set = (field: keyof FeedForm) => (value: string) => {
    setForm((f) => {
      const next = { ...f, [field]: value };
      if (field === "city" && !slugTouched) {
        next.slug = suggestSlug(value);
      }
      return next;
    });
    if (field === "slug") {
      setSlugTouched(true);
    }
  };

  const takesKey = form.keyPlacement !== "NONE";
  // A saved key is not sent back, so with none typed the saved feed is tested, with its stored settings and key.
  const testsSaved = saved !== null && takesKey && saved.hasKey && form.key === "";

  const save = (event: FormEvent) => {
    event.preventDefault();
    void run("save", async () => {
      const request = requestFor(form);
      if (saved === null) {
        const added = await addFeed(session.token, request);
        router.push(`/admin/feeds/${segment(added.id)}`);
        return;
      }
      const view = await editFeed(session.token, saved.id, request);
      setSaved(view);
      setForm(formFrom(view));
      setDone("Saved. The feed starts again with these settings.");
    });
  };

  const runTest = () => void run("test", async () => {
    const view = testsSaved
      ? await testFeed(session.token, { id: saved.id })
      : await testFeed(session.token, { draft: requestFor(form) });
    setTest({ view, asSaved: testsSaved });
  });

  const togglePause = () => void run("pause", async () => {
    if (saved) {
      setSaved(await setPaused(session.token, saved.id, saved.status === "ACTIVE"));
    }
  });

  const remove = () => {
    if (saved && window.confirm(`Remove the feed for ${saved.city}? It stops being polled and /city/${saved.slug} `
        + "is no longer served. The positions already stored stay, under a feed number no other feed will get.")) {
      void run("remove", async () => {
        await removeFeed(session.token, saved.id);
        router.push("/admin");
      });
    }
  };

  if (missing) {
    return (
      <>
        <h1>No such feed</h1>
        <p className="notice">No feed has the id {id}. It may have been removed.</p>
      </>
    );
  }
  if (id !== null && saved === null) {
    return problem ? <p className="form-problem" role="alert">{problem}</p> : <p className="muted">Loading the feed…</p>;
  }

  return (
    <>
      <h1>{saved ? saved.city : "Add a feed"}</h1>
      {saved && (
        <div className="feed-status">
          <StatePill state={saved.state} />
          {saved.stateDetail && <span className="muted small">{saved.stateDetail}</span>}
          <div className="feed-actions">
            <button type="button" onClick={togglePause} disabled={busy !== null}>
              {saved.status === "ACTIVE" ? "Pause polling" : "Resume polling"}
            </button>
            <button type="button" className="danger" onClick={remove} disabled={busy !== null}>
              Remove feed
            </button>
          </div>
        </div>
      )}

      <form className="feed-form" onSubmit={save}>
        <fieldset>
          <legend>The city</legend>
          <Field label="City" help="As people know it, shown on the city's pages.">
            {(fieldId) => <input id={fieldId} value={form.city} onChange={(e) => set("city")(e.target.value)} required />}
          </Field>
          <Field label="Short name" help="The city's address: /city/short-name. Lower-case letters, digits and hyphens.">
            {(fieldId) => (
              <input id={fieldId} value={form.slug} onChange={(e) => set("slug")(e.target.value)} required
                pattern="[a-z0-9]+(-[a-z0-9]+)*" maxLength={40} spellCheck={false} />
            )}
          </Field>
          <Field label="Publisher" help="Who runs the buses or publishes the feed.">
            {(fieldId) => <input id={fieldId} value={form.agency} onChange={(e) => set("agency")(e.target.value)} required />}
          </Field>
          <Field label="Feed id" help={saved ? "Fixed once the feed is saved." : "Your own name for this feed, used only here."}>
            {(fieldId) => (
              <input id={fieldId} value={form.id} onChange={(e) => set("id")(e.target.value)} required
                readOnly={saved !== null} spellCheck={false} />
            )}
          </Field>
        </fieldset>

        <fieldset>
          <legend>Where the data comes from</legend>
          <Field label="Timetable (static GTFS) URL" help="A zip of the publisher's timetable. It is fetched with no key.">
            {(fieldId) => (
              <input id={fieldId} type="url" value={form.staticGtfsUrl} required spellCheck={false}
                onChange={(e) => set("staticGtfsUrl")(e.target.value)} />
            )}
          </Field>
          <Field label="Live positions (GTFS-Realtime) URL" help="Vehicle positions, fetched every few seconds.">
            {(fieldId) => (
              <input id={fieldId} type="url" value={form.liveUrl} required spellCheck={false}
                onChange={(e) => set("liveUrl")(e.target.value)} />
            )}
          </Field>
          <Field label="Ask for positions every" help="Seconds between fetches. Keep within what the publisher allows.">
            {(fieldId) => (
              <span className="with-unit">
                <input id={fieldId} inputMode="numeric" value={form.pollIntervalSeconds} required
                  onChange={(e) => set("pollIntervalSeconds")(e.target.value)} />
                <span>seconds</span>
              </span>
            )}
          </Field>
          <Field label="The live feed's key" help="Many publishers give a key to whoever registers with them.">
            {(fieldId) => (
              <select id={fieldId} value={form.keyPlacement}
                onChange={(e) => set("keyPlacement")(e.target.value as KeyPlacement)}>
                <option value="NONE">No key needed</option>
                <option value="QUERY_PARAMETER">Sent in the URL as a parameter</option>
                <option value="HEADER">Sent in a request header</option>
              </select>
            )}
          </Field>
          {takesKey && (
            <>
              <Field label={form.keyPlacement === "HEADER" ? "Header name" : "Parameter name"}
                help={form.keyPlacement === "HEADER" ? "For example x-api-key." : "For example key."}>
                {(fieldId) => (
                  <input id={fieldId} value={form.keyName} onChange={(e) => set("keyName")(e.target.value)} required
                    spellCheck={false} />
                )}
              </Field>
              <Field label="Key"
                help={saved?.hasKey ? "A key is stored. Leave this empty to keep it, or type a new one to replace it."
                  : "Stored encrypted. It is never shown again, here or anywhere."}>
                {(fieldId) => (
                  <input id={fieldId} type="password" value={form.key} onChange={(e) => set("key")(e.target.value)}
                    autoComplete="off" spellCheck={false} required={!saved?.hasKey} />
                )}
              </Field>
            </>
          )}
        </fieldset>

        <fieldset>
          <legend>Licence</legend>
          <Field label="Credit and terms"
            help="What the publisher's licence asks RearView to show, such as the credit line. It appears on the city's pages.">
            {(fieldId) => (
              <textarea id={fieldId} rows={3} value={form.licenceNote} required
                onChange={(e) => set("licenceNote")(e.target.value)} />
            )}
          </Field>
        </fieldset>

        {problem && (
          <p className="form-problem" role="alert">
            {problem}
          </p>
        )}
        {done && <p className="notice" role="status">{done}</p>}

        <div className="form-actions">
          <button type="button" onClick={runTest} disabled={busy !== null}>
            {busy === "test" ? "Testing…" : testsSaved ? "Test the saved feed" : "Test connection"}
          </button>
          <button type="submit" className="primary" disabled={busy !== null}>
            {busy === "save" ? "Saving…" : saved ? "Save changes" : "Add feed"}
          </button>
        </div>
        {test && <TestResult result={test.view} asSaved={test.asSaved} />}
      </form>

      {saved && <FeedHealthReport session={session} ended={ended} id={saved.id} />}
    </>
  );
}

function Field({ label, help, children }: { label: string; help: string; children: (id: string) => ReactNode }) {
  const fieldId = `field-${label.toLowerCase().replace(/[^a-z0-9]+/g, "-")}`;
  return (
    <div className="field">
      <label htmlFor={fieldId}>{label}</label>
      {children(fieldId)}
      <span className="field-help">{help}</span>
    </div>
  );
}

function TestResult({ result, asSaved }: { result: TestView; asSaved: boolean }) {
  return (
    <div className={`test-result ${result.ok ? "good" : "critical"}`} role="status">
      <p>
        <strong>{result.ok ? "✓ RearView can use this feed." : "✗ RearView cannot use this feed yet:"}</strong>{" "}
        {!result.ok && result.message}
      </p>
      {result.ok && (
        <p className="small">
          {result.vehicles} usable bus positions in {(result.bytes / 1000).toFixed(1)} kB; {result.withTrip} of them
          name a trip{result.ageSeconds !== null && `; the snapshot was ${result.ageSeconds} s old`}.
        </p>
      )}
      {result.warnings.length > 0 && (
        <ul className="warnings">
          {result.warnings.map((w) => (
            <li key={w}>
              <span aria-hidden="true">▲</span> {w}
            </li>
          ))}
        </ul>
      )}
      {asSaved && <p className="small muted">Tested as saved, with the stored key. Save first to test your changes.</p>}
    </div>
  );
}
