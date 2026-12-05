import { useEffect, useState, type FormEvent } from "react";

export type RepositoryView = { repository: string; lastDelivery: string | null; lastReview: string | null; pending: number };
export type AuditEntry = { reviewer: string; action: string; at: string };
export type InboxEntry = { runId: string; repository: string; branch: string | null; severities: string[] };

function date(value: string | null) {
  return value ? new Date(value).toLocaleString() : "None yet";
}

export function WorkspaceTools({ api, repositories, reviewerToken, setReviewerToken, watch, filterRepo }: {
  api: string;
  repositories: RepositoryView[];
  reviewerToken: string;
  setReviewerToken: (token: string) => void;
  watch: (id: string) => void;
  filterRepo: (repo: string) => void;
}) {
  const [view, setView] = useState<"setup" | "repositories" | null>(null);
  const [repository, setRepository] = useState("");
  const [file, setFile] = useState<File | null>(null);
  const [busy, setBusy] = useState(false);
  const [feedback, setFeedback] = useState("");
  const [failed, setFailed] = useState(false);
  const [reviewer, setReviewer] = useState("");
  const [setup, setSetup] = useState<{ githubMode: string; reviewProvider: string }>();
  useEffect(() => {
    if (view !== "setup") return;
    const controller = new AbortController();
    fetch(`${api}/api/workspace/setup`, { signal: controller.signal })
      .then((response) => response.ok ? response.json() : undefined).then(setSetup).catch(() => {});
    return () => controller.abort();
  }, [api, view]);

  async function post(path: string, patch?: string) {
    if (busy) return;
    setBusy(true);
    setFeedback("");
    setFailed(false);
    try {
      const headers = new Headers();
      if (reviewerToken.trim()) headers.set("Authorization", `Bearer ${reviewerToken.trim()}`);
      if (patch !== undefined) headers.set("Content-Type", "text/plain; charset=UTF-8");
      const response = await fetch(`${api}/api/${path}`, { method: "POST", headers, body: patch });
      if (!response.ok) {
        const errors: Record<number, string> = {
          400: "Check the repository name or upload a valid unified diff.",
          401: "Enter a valid reviewer token above.",
          413: "Choose a patch that is 512 KiB or smaller."
        };
        throw new Error(errors[response.status] ?? `The request failed (HTTP ${response.status}).`);
      }
      const result = await response.json();
      if (result.runId) {
        setFeedback("Review queued. Follow it in the live pipeline.");
        watch(result.runId);
      } else if (result.reviewer) {
        setReviewer(result.reviewer);
        setFeedback(`Signed in as ${result.reviewer}.`);
      } else {
        setFailed(!result.connected);
        setFeedback(result.message + (result.lastDelivery ? ` Last delivery ${date(result.lastDelivery)}.` : ""));
      }
    } catch (error) {
      setFailed(true);
      setFeedback(error instanceof Error ? error.message : "The review API is unavailable.");
    } finally {
      setBusy(false);
    }
  }

  async function submitPatch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!file || busy) return;
    if (file.size > 512 * 1024) {
      setFailed(true);
      setFeedback("Choose a patch that is 512 KiB or smaller.");
      return;
    }
    try {
      const text = new TextDecoder("utf-8", { fatal: true }).decode(await file.arrayBuffer());
      await post(`patch-reviews?title=${encodeURIComponent(file.name)}`, text);
    } catch {
      setFailed(true);
      setFeedback("Choose a UTF-8 text patch.");
    }
  }

  return <>
    <nav className="workspace-tools-nav" aria-label="Workspace tools">
      <button type="button" className="btn" aria-expanded={view === "setup"}
        onClick={() => setView(view === "setup" ? null : "setup")}>Get started</button>
      <button type="button" className="btn" aria-expanded={view === "repositories"}
        onClick={() => setView(view === "repositories" ? null : "repositories")}>Repositories</button>
    </nav>
    {view === "setup" && <section className="panel workspace-tools" aria-label="MergeLens setup">
      <div className="panel-head"><h2>Get started</h2>
        {setup && <span className="pill">{setup.githubMode} · {setup.reviewProvider}</span>}
      </div>
      <div className="workspace-credentials">
        <label>Reviewer token
          <input type="password" value={reviewerToken} autoComplete="off"
            onChange={(event) => { setReviewerToken(event.target.value); setReviewer(""); }} />
        </label>
        <button className="btn" type="button" disabled={busy} onClick={() => void post("workspace/session")}>
          {reviewer ? `Signed in as ${reviewer}` : "Sign in"}
        </button>
      </div>
      <div className="workspace-cards">
        <section>
          <h3>Try the demo</h3>
          <p>Review a bundled example with the local agents.</p>
          <button className="btn primary" type="button" disabled={busy} onClick={() => void post("patch-reviews/sample")}>Run sample review</button>
        </section>
        <form onSubmit={(event) => void submitPatch(event)}>
          <h3>Review a patch</h3>
          <label>Unified diff <input type="file" accept=".diff,.patch,.txt,text/plain" onChange={(event) => setFile(event.target.files?.[0] ?? null)} /></label>
          <button className="btn" disabled={busy || !file}>Run patch review</button>
        </form>
        <form onSubmit={(event) => { event.preventDefault(); void post(`workspace/github-test?repo=${encodeURIComponent(repository.trim())}`); }}>
          <h3>Connect GitHub</h3>
          <p>Install your GitHub App, configure its webhook, then test a repository.</p>
          <label>GitHub repository <input value={repository} placeholder="owner/repo" onChange={(event) => setRepository(event.target.value)} required /></label>
          <button className="btn" disabled={busy || !repository.trim()}>Test GitHub connection</button>
        </form>
      </div>
      {feedback && <p className={failed ? "banner" : "sub"} role={failed ? "alert" : "status"}>{feedback}</p>}
    </section>}
    {view === "repositories" && <section className="panel workspace-tools" aria-label="Repositories">
      <div className="panel-head"><h2>Repositories</h2></div>
      {repositories.length === 0 ? <p className="sub">Run a review or connect a repository to see it here.</p> : <ul className="repository-list">
        {repositories.map((item) => <li key={item.repository}>
          <button type="button" className="btn" onClick={() => filterRepo(item.repository)}>{item.repository}</button>
          <span>{item.pending} awaiting approval</span>
          <span>Last webhook · {date(item.lastDelivery)}</span>
          <span>Last review · {date(item.lastReview)}</span>
        </li>)}
      </ul>}
    </section>}
  </>;
}

export function DraftLinks({ api, id, runId, revision }: { api: string; id: string; runId: string; revision: number }) {
  const [audit, setAudit] = useState<AuditEntry[]>([]);
  const [auditFailed, setAuditFailed] = useState(false);
  const [copied, setCopied] = useState(false);
  const url = new URL(window.location.pathname, window.location.origin);
  url.searchParams.set("run", runId);
  url.searchParams.set("draft", id);

  useEffect(() => {
    const controller = new AbortController();
    setAuditFailed(false);
    fetch(`${api}/api/drafts/${id}/audit`, { signal: controller.signal })
      .then((response) => {
        if (!response.ok) throw new Error();
        return response.json() as Promise<AuditEntry[]>;
      }).then((entries) => { if (!controller.signal.aborted) setAudit(entries); })
      .catch(() => { if (!controller.signal.aborted) setAuditFailed(true); });
    return () => controller.abort();
  }, [api, id, revision]);

  return <div className="draft-links">
    <a className="btn" href={url.toString()}>Draft link</a>
    {navigator.clipboard && <button type="button" className="btn"
      onClick={() => void navigator.clipboard.writeText(url.toString()).then(() => setCopied(true)).catch(() => setCopied(false))}>
      {copied ? "Link copied" : "Copy link"}
    </button>}
    <a className="btn" href={`${api}/api/drafts/${id}/export?format=markdown`}>Download Markdown</a>
    <a className="btn" href={`${api}/api/drafts/${id}/export?format=json`}>Download JSON</a>
    {auditFailed && <p className="sub">Decision history is unavailable.</p>}
    {audit.length > 0 && <details>
      <summary>Decision history</summary>
      <ul>{audit.map((entry) => <li key={`${entry.at}-${entry.action}`}>
        {entry.reviewer} · {entry.action.toLowerCase()} · {date(entry.at)}
      </li>)}</ul>
    </details>}
  </div>;
}
