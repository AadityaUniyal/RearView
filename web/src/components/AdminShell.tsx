"use client";

import Link from "next/link";
import { useCallback, useEffect, useState, type FormEvent, type ReactNode } from "react";
import { ApiError } from "../lib/api";
import { clearSession, loadSession, saveSession, signIn, signOut, type Session } from "../lib/admin";

type Props = {
  /** The page, given the session and a way to end it when the server says it is over. */
  children: (session: Session, ended: () => void) => ReactNode;
};

/** Every admin page: a sign-in form until there is a session, then the page under a bar that says who is in. */
export default function AdminShell({ children }: Props) {
  const [session, setSession] = useState<Session | null>(null);
  const [ready, setReady] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    setSession(loadSession(sessionStorage));
    setReady(true);
  }, []);

  const ended = useCallback(() => {
    clearSession(sessionStorage);
    setSession(null);
    setNotice("Your session ended. Sign in again to carry on.");
  }, []);

  const leave = async () => {
    if (session) {
      // Signed out here whatever the server says: the token is forgotten either way.
      await signOut(session.token).catch(() => undefined);
    }
    clearSession(sessionStorage);
    setSession(null);
    setNotice("Signed out.");
  };

  if (!ready) {
    return null;
  }
  return (
    <article className="doc admin">
      {session ? (
        <>
          <div className="admin-bar">
            <Link href="/admin">Feeds</Link>
            <span className="muted small">
              Signed in as <strong>{session.name}</strong>
            </span>
            <button type="button" className="link-button" onClick={leave}>
              Sign out
            </button>
          </div>
          {children(session, ended)}
        </>
      ) : (
        <SignInForm
          notice={notice}
          onSignedIn={(s) => {
            saveSession(sessionStorage, s);
            setNotice(null);
            setSession(s);
          }}
        />
      )}
    </article>
  );
}

function SignInForm({ notice, onSignedIn }: { notice: string | null; onSignedIn: (session: Session) => void }) {
  const [name, setName] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setProblem(null);
    try {
      const session = await signIn(name.trim(), password);
      onSignedIn({ name: session.name, token: session.token });
    } catch (e) {
      setProblem(e instanceof ApiError ? e.message : "the sign-in could not be sent");
    } finally {
      // Not kept in the page once it has been tried.
      setPassword("");
      setBusy(false);
    }
  };

  return (
    <form className="sign-in" onSubmit={submit}>
      <h1>Admin</h1>
      <p className="lead">Sign in to add and look after the cities&apos; feeds.</p>
      {notice && <p className="notice">{notice}</p>}
      <div className="field">
        <label htmlFor="admin-name">Name</label>
        <input id="admin-name" value={name} onChange={(e) => setName(e.target.value)} autoComplete="username" required
          autoCapitalize="none" spellCheck={false} />
      </div>
      <div className="field">
        <label htmlFor="admin-password">Password</label>
        <input id="admin-password" type="password" value={password} onChange={(e) => setPassword(e.target.value)}
          autoComplete="current-password" required />
      </div>
      {problem && (
        <p className="form-problem" role="alert">
          {problem}
        </p>
      )}
      <button type="submit" className="primary" disabled={busy}>
        {busy ? "Signing in…" : "Sign in"}
      </button>
    </form>
  );
}
