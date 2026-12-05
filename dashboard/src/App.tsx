import { useEffect, useRef, useState, type CSSProperties } from "react";
import { HBars, LiveTrend, type Bar, type Sample } from "./charts";
import { AGENTS, Pipeline } from "./Pipeline";
import { DraftLinks, WorkspaceTools, type InboxEntry, type RepositoryView } from "./WorkspaceTools";
import { DiffViewer, PostingRecovery, ReviewChanges, type DraftContext, type DiffTarget } from "./ReviewContext";

function useCountUp(target: number, duration = 700) {
  const [value, setValue] = useState(target);
  const from = useRef(target);
  useEffect(() => {
    const start = from.current;
    if (start === target) return;
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      from.current = target;
      setValue(target);
      return;
    }
    const began = performance.now();
    let frame = 0;
    const tick = (now: number) => {
      const progress = Math.min(1, (now - began) / duration);
      const eased = 1 - Math.pow(1 - progress, 3);
      setValue(Math.round(start + (target - start) * eased));
      if (progress < 1) {
        frame = requestAnimationFrame(tick);
      } else {
        from.current = target;
      }
    };
    frame = requestAnimationFrame(tick);
    return () => {
      cancelAnimationFrame(frame);
      from.current = target;
    };
  }, [target, duration]);
  return value;
}

function Metric({ label, value, tone, delay, icon }: { label: string; value: number; tone: string; delay: number; icon: string }) {
  const shown = useCountUp(value);
  return (
    <article className={`metric rise ${tone}`} style={{ animationDelay: `${delay}ms` }}>
      <div>
        <span>{label}</span>
        <strong>{shown}</strong>
      </div>
      <span className="metric-icon" aria-hidden="true">{icon}</span>
      <i className="metric-bar" aria-hidden="true" />
    </article>
  );
}

const API = import.meta.env.VITE_API_URL ?? "";

type Draft = {
  id: string;
  summary: string;
  recommendation: string;
  status: string;
  body: string;
  runId: string;
  postError: string | null;
  githubReviewId?: number | null;
  fencingToken: number;
  postingPhase?: string | null;
  postingAttempts?: number;
  postingNextAttemptAt?: string | null;
};

type Finding = {
  id: string;
  agent: string;
  file: string;
  lineStart: number | null;
  severity: string;
  category: string;
  message: string;
  confidence: number;
  verification: string | null;
};

type Evidence = { id: string; findingId: string; snippet: string };
type FindingOption = { id: string; message: string };
type FindingChoice = { included: boolean; message: string };
type ReviewPreview = {
  recommendation: string;
  body: string;
  inlineComments: { path: string; line: number; body: string }[];
};

type RunSummary = {
  runId: string;
  repo: string;
  prNumber: number;
  title: string;
  headSha: string;
  status: string;
  tokensUsed: number;
  reducedConfidence: boolean;
  unfinishedAgents: string | null;
};

type TaskView = { agent: string; chunkIndex: number; status: string; steps: number };
type ToolView = { agent: string; tool: string; sideEffect: boolean; resultPreview: string; at: string };
type RunProgress = { run: RunSummary; tasks: TaskView[]; tools: ToolView[]; draftId: string | null; finished: boolean };

const ACTIVE = new Set(["PLANNING", "RUNNING", "VERIFYING", "AGGREGATING"]);

const TEAM = AGENTS;

const STEPS = [
  { title: "Open a pull request", detail: "GitHub sends the diff, or a person comments @review-bot." },
  { title: "Five agents read it", detail: "Security, performance, design, test, and the verifier work in parallel." },
  { title: "A person decides", detail: "Approve, edit, or dismiss the draft on this page. Nothing posts before that." },
  { title: "One review is posted", detail: "Only the poster talks to GitHub, and only after approval." }
];

const HELP_SEEN_KEY = "reviewbot.helpSeen";

function label(value: string) {
  return value
    .toLowerCase()
    .replaceAll("_", " ")
    .replace(/\b\w/g, (letter) => letter.toUpperCase());
}

let sampleSeq = 0;

function tally(nextDrafts: Draft[], nextRuns: RunSummary[]): Sample {
  sampleSeq += 1;
  return {
    id: sampleSeq,
    t: new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" }),
    waiting: nextDrafts.filter((draft) => draft.status === "PENDING_APPROVAL").length,
    working: nextRuns.filter((run) => ACTIVE.has(run.status)).length,
    posted: nextDrafts.filter((draft) => draft.status === "POSTED").length,
    reduced: nextRuns.filter((run) => run.reducedConfidence).length
  };
}

function countBars(values: string[], colors: Record<string, string>): Bar[] {
  const names = [...new Set([...Object.keys(colors), ...values])];
  const rows = names
    .map((name) => ({
      name: label(name),
      value: values.filter((value) => value === name).length,
      color: colors[name] ?? "#5c6776"
    }))
    .filter((row) => row.value > 0);
  return rows.length > 0 ? rows : [{ name: "None yet", value: 0, color: "#c5ccd6" }];
}

function tone(value: string) {
  if (["COMPLETED", "POSTED", "FINALIZED", "APPROVED", "PASS"].includes(value)) return "good";
  if (["FAILED", "TIMED_OUT", "POST_FAILED", "FAIL", "DISMISSED", "SUPERSEDED", "PARTIAL", "CRITICAL"].includes(value)) return "bad";
  if (["WARN", "HIGH", "MEDIUM"].includes(value)) return "wait";
  if (["RUNNING", "PENDING", "PENDING_APPROVAL", "RETRYING", "VERIFYING", "PLANNING", "AGGREGATING"].includes(value)) return "wait";
  return "neutral";
}

function reviewLink(name: "run" | "draft") {
  const id = new URLSearchParams(window.location.search).get(name);
  return id && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(id) ? id : null;
}

export function App() {
  const [drafts, setDrafts] = useState<Draft[]>([]);
  const [queueMode, setQueueMode] = useState<"drafts" | "runs">("drafts");
  const [pendingOnly, setPendingOnly] = useState(false);
  const [findingFilter, setFindingFilter] = useState<"all" | "included" | "excluded">("all");
  const [repositories, setRepositories] = useState<RepositoryView[]>([]);
  const [inbox, setInbox] = useState<Record<string, InboxEntry>>({});
  const [repoFilter, setRepoFilter] = useState("");
  const [branchFilter, setBranchFilter] = useState("");
  const [severityFilter, setSeverityFilter] = useState("");
  const [reviewStatusFilter, setReviewStatusFilter] = useState("");
  const [queueOpen, setQueueOpen] = useState(false);
  const [query, setQuery] = useState("");
  const draftPanel = useRef<HTMLElement>(null);
  const previewPanel = useRef<HTMLElement>(null);
  const reviewerTokenInput = useRef<HTMLInputElement>(null);
  const [runs, setRuns] = useState<RunSummary[]>([]);
  const [selected, setSelected] = useState<string | null>(null);
  const [findings, setFindings] = useState<Finding[]>([]);
  const [evidence, setEvidence] = useState<Evidence[]>([]);
  const [findingOptions, setFindingOptions] = useState<FindingOption[]>([]);
  const [findingChoices, setFindingChoices] = useState<Record<string, FindingChoice>>({});
  const [detailsId, setDetailsId] = useState<string | null>(null);
  const [revision, setRevision] = useState<number>();
  const [context, setContext] = useState<DraftContext | null>(null);
  const [contextStatus, setContextStatus] = useState<"loading" | "ready" | "failed">("loading");
  const [diffTarget, setDiffTarget] = useState<DiffTarget | null>(null);
  const [streamEpoch, setStreamEpoch] = useState(0);
  const [preview, setPreview] = useState<{ key: string; review: ReviewPreview } | null>(null);
  const detailRequest = useRef(0);
  const [watching, setWatching] = useState<string | null>(() => reviewLink("run"));
  const [progress, setProgress] = useState<RunProgress | null>(null);
  const [editing, setEditing] = useState(false);
  const [reviewerToken, setReviewerToken] = useState("");
  const [needsReviewerToken, setNeedsReviewerToken] = useState(false);
  const [sendingDecision, setSendingDecision] = useState(false);
  const [editedBody, setEditedBody] = useState("");
  const [error, setError] = useState("");
  const [offline, setOffline] = useState(false);
  const [history, setHistory] = useState<Sample[]>([]);
  const [runFindings, setRunFindings] = useState<Finding[]>([]);
  const [showHelp, setShowHelp] = useState(() => {
    try {
      return window.localStorage.getItem(HELP_SEEN_KEY) !== "true";
    } catch {
      return true;
    }
  });

  function watch(id: string) {
    setProgress(null);
    setWatching(id);
    setStreamEpoch((value) => value + 1);
    void load();
    requestAnimationFrame(() => document.getElementById("pipeline-overview")?.scrollIntoView({ block: "start" }));
  }

  function dismissHelp() {
    setShowHelp(false);
    try {
      window.localStorage.setItem(HELP_SEEN_KEY, "true");
    } catch {
      // Private browsing or storage disabled; the panel just reopens next time.
    }
  }

  async function load() {
    try {
      const [draftResponse, runResponse] = await Promise.all([fetch(`${API}/api/drafts`), fetch(`${API}/api/runs`)]);
      if (!draftResponse.ok || !runResponse.ok) {
        setOffline(true);
        setError(`The review API answered ${draftResponse.status}/${runResponse.status}.`);
        return;
      }
      const nextDrafts = await draftResponse.json() as Draft[];
      const nextRuns = await runResponse.json() as RunSummary[];
      setDrafts(nextDrafts);
      setRuns(nextRuns);
      void Promise.all([fetch(`${API}/api/repositories`), fetch(`${API}/api/workspace/inbox`)])
        .then(async ([repoResponse, inboxResponse]) => {
          if (repoResponse.ok) setRepositories(await repoResponse.json());
          if (inboxResponse.ok) {
            const rows = await inboxResponse.json() as InboxEntry[];
            setInbox(Object.fromEntries(rows.map((entry) => [entry.runId, entry])));
          }
        }).catch(() => {});

      setWatching((current) => current ?? nextRuns[0]?.runId ?? null);
      setHistory((previous) => [...previous, tally(nextDrafts, nextRuns)].slice(-16));
      setOffline(false);
      setError("");
    } catch {
      setOffline(true);
      setError("The review API is not reachable. The dashboard proxies /api to port 8083.");
    }
  }

  useEffect(() => {
    void load();
    const linkedDraft = reviewLink("draft");
    if (linkedDraft) void open(linkedDraft);
    const timer = window.setInterval(() => void load(), 8000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    if (!watching) return;
    const source = new EventSource(`${API}/api/runs/${watching}/progress`);
    source.addEventListener("progress", (event) => {
      const next = JSON.parse((event as MessageEvent).data) as RunProgress;
      setProgress(next);
      if (next.finished) {
        source.close();
        void load();
      }
    });
    source.addEventListener("missing", () => {
      setError("That run no longer exists.");
      source.close();
    });
    source.onerror = () => source.close();
    return () => source.close();
  }, [watching, streamEpoch]);

  const liveDraftId = progress?.draftId ?? null;
  useEffect(() => {
    if (!liveDraftId) {
      setRunFindings([]);
      return;
    }
    let cancelled = false;
    fetch(`${API}/api/drafts/${liveDraftId}`)
      .then((response) => (response.ok ? response.json() : null))
      .then((body) => {
        if (!cancelled && body) setRunFindings(body.findings as Finding[]);
      })
      .catch(() => {
        if (!cancelled) setRunFindings([]);
      });
    return () => {
      cancelled = true;
    };
  }, [liveDraftId, progress?.finished, streamEpoch]);

  async function open(id: string, moveFocus = true) {
    const request = ++detailRequest.current;
    setSelected(id);
    setQueueOpen(false);
    setFindingFilter("all");
    setEditing(false);
    setDetailsId(null);
    setDiffTarget(null);
    setPreview(null);
    try {
      const response = await fetch(`${API}/api/drafts/${id}`);
      if (!response.ok) throw new Error("Could not load the draft");
      const body = await response.json();
      if (request !== detailRequest.current) return;
      const options = (body.findingOptions ?? []) as FindingOption[];
      setFindings(body.findings);
      setEvidence(body.evidence);
      setFindingOptions(options);
      setFindingChoices(Object.fromEntries(options.map(({ id, message }) => [id, { included: true, message }])));
      setRevision(body.draft.fencingToken);
      setDrafts(previous => previous.some((draft) => draft.id === id) ? previous : [body.draft as Draft, ...previous]);
      setDetailsId(id);
      if (moveFocus) requestAnimationFrame(() => {
        draftPanel.current?.focus({ preventScroll: true });
        draftPanel.current?.scrollIntoView({ block: "start" });
      });
    } catch {
      if (request === detailRequest.current) setError("Could not load the draft.");
    }
  }

  const selection = findingOptions.filter(({ id }) => findingChoices[id]?.included)
    .map(({ id, message }) => ({
      id,
      message: findingChoices[id].message === message ? undefined : findingChoices[id].message
    }));
  const previewKey = JSON.stringify([selected, revision, selection]);
  const currentPreview = preview?.key === previewKey ? preview.review : null;
  const selectingFindings = detailsId === selected && findingOptions.length > 0;
  const validSelection = selection.every(({ message }) => message === undefined || message.trim() !== "");

  function chooseFinding(id: string, change: Partial<FindingChoice>) {
    setFindingChoices(previous => ({ ...previous, [id]: { ...previous[id], ...change } }));
    setPreview(null);
  }

  async function act(path: "approve" | "dismiss" | "edit" | "preview" | `retry/${string}`) {
    if (!selected || sendingDecision || !readyForDecision) return;
    if ((path === "preview" || (path === "approve" && selectingFindings)) &&
      (!validSelection || (path === "approve" && !currentPreview))) return;
    const request = detailRequest.current;
    setSendingDecision(true);
    try {
      const payload = path === "edit" ? { body: editedBody }
        : path === "preview" || (path === "approve" && selectingFindings) ? { findings: selection } : {};
      const headers = new Headers({ "Content-Type": "application/json" });
      if (reviewerToken.trim()) headers.set("Authorization", `Bearer ${reviewerToken.trim()}`);
      const response = await fetch(`${API}/api/drafts/${selected}/${path}`, {
        method: "POST",
        headers,
        body: JSON.stringify({ ...payload, revision })
      });
      if (response.status === 401) {
        setNeedsReviewerToken(true);
        setError("Enter the reviewer token and try again.");
        requestAnimationFrame(() => reviewerTokenInput.current?.focus());
        return;
      }
      if (!response.ok) {
        if (response.status === 409) {
          setEditing(false);
          await load();
          if (request === detailRequest.current) await open(selected, false);
        }
        setError(response.status === 409 ? "The draft changed. Review the latest version before trying again."
          : `Could not ${path} this draft (${response.status}).`);
        return;
      }
      if (path === "preview") {
        const review = await response.json() as ReviewPreview;
        setPreview({ key: previewKey, review });
        if (request === detailRequest.current) {
          requestAnimationFrame(() => {
            previewPanel.current?.focus({ preventScroll: true });
            previewPanel.current?.scrollIntoView({ block: "start" });
          });
        }
        setNeedsReviewerToken(false);
        setError("");
        return;
      }
      setEditing(false);
      setNeedsReviewerToken(false);
      if (path.startsWith("retry/") && current && request === detailRequest.current) {
        setDrafts((previous) => previous.map((draft) => draft.id === selected ? { ...draft, status: "RETRYING" } : draft));
        setProgress(null);
        setWatching(current.runId);
        setStreamEpoch((value) => value + 1);
      }
      await load();
      if (request === detailRequest.current) await open(selected, false);
    } catch {
      setError("Could not reach the review API. Refresh the draft before retrying.");
    } finally {
      setSendingDecision(false);
    }
  }

  const current = drafts.find((draft) => draft.id === selected);
  const readyForDecision = current?.status === "PENDING_APPROVAL" && detailsId === selected && revision === current.fencingToken;
  const draftRevision = current?.fencingToken;
  const draftStatus = current?.status;

  useEffect(() => {
    if (selected && detailsId === selected && draftStatus === "PENDING_APPROVAL" && draftRevision !== revision) {
      void open(selected, false);
    }
  }, [selected, detailsId, draftStatus, draftRevision, revision]);

  useEffect(() => {
    if (!selected) return;
    const controller = new AbortController();
    setContext(null);
    setContextStatus("loading");
    fetch(`${API}/api/drafts/${selected}/context`, { signal: controller.signal })
      .then((response) => {
        if (!response.ok) throw new Error("Could not load review context");
        return response.json() as Promise<DraftContext>;
      })
      .then((body) => {
        if (controller.signal.aborted) return;
        setContext(body);
        setContextStatus("ready");
      })
      .catch(() => {
        if (!controller.signal.aborted) setContextStatus("failed");
      });
    return () => controller.abort();
  }, [selected, draftRevision, draftStatus]);

  const currentRun = runs.find((run) => run.runId === current?.runId) ?? (progress?.run.runId === current?.runId ? progress?.run : undefined);
  const watchedRun = runs.find((run) => run.runId === watching) ?? (progress && progress.run.runId === watching ? progress.run : runs[0]);
  const watchedDraft = drafts.find((draft) => draft.runId === watchedRun?.runId);
  const search = query.trim().toLowerCase();
  const queueItems = queueMode === "runs"
    ? runs.map((run) => ({ id: run.runId, run, runId: run.runId, title: run.title, status: run.status }))
    : drafts.map((draft) => {
      const run = runs.find((item) => item.runId === draft.runId);
      return { id: draft.id, run, runId: draft.runId, title: run?.title || draft.summary, status: draft.status };
    });
  const filteredQueue = queueItems.filter(({ run, runId, title, status }) => {
    const entry = inbox[runId];
    return (queueMode !== "drafts" || !pendingOnly || status === "PENDING_APPROVAL") &&
      (!repoFilter || (entry?.repository ?? run?.repo) === repoFilter) &&
      (!branchFilter || entry?.branch === branchFilter) &&
      (!reviewStatusFilter || status === reviewStatusFilter) &&
      (!severityFilter || entry?.severities.includes(severityFilter)) &&
      [title, label(status), entry?.repository ?? run?.repo, entry?.branch, run && `#${run.prNumber} ${run.prNumber}`]
        .some(value => value?.toLowerCase().includes(search));
  });
  const branches = [...new Set(Object.values(inbox)
    .filter((entry) => !repoFilter || entry.repository === repoFilter)
    .flatMap((entry) => entry.branch ? [entry.branch] : []))].sort();
  const isLocalDraft = (currentRun?.prNumber ?? 0) < 0 || inbox[current?.runId ?? ""]?.repository === "Local patches";
  const decided = current ? current.status !== "PENDING_APPROVAL" : true;
  const pending = drafts.filter((draft) => draft.status === "PENDING_APPROVAL").length;
  const nextDraft = drafts.find((draft) => draft.status === "PENDING_APPROVAL");
  const canSelectFindings = selectingFindings && !decided && !editing;
  const visibleFindings = canSelectFindings && findingFilter !== "all"
    ? findings.filter(({ id }) => findingChoices[id]?.included === (findingFilter === "included"))
    : findings;
  const posted = drafts.filter((draft) => draft.status === "POSTED").length;
  const active = runs.filter((run) => ACTIVE.has(run.status)).length;
  const reduced = runs.filter((run) => run.reducedConfidence).length;
  const recommendations = countBars(drafts.map((draft) => draft.recommendation), {
    FAIL: "#b42318",
    WARN: "#d3920c",
    PASS: "#0d7a45"
  });
  const severities = countBars(findings.map((finding) => finding.severity), {
    CRITICAL: "#8f1d18",
    HIGH: "#b42318",
    MEDIUM: "#d3920c",
    LOW: "#5c6776",
    INFO: "#8b95a3"
  });

  return (
    <div className="app">
      <aside className={`sidebar${queueOpen ? " is-open" : ""}`} aria-label="Review navigation">
        <div className="sidebar-top">
          <div className="brand">
            <span className="mark" aria-hidden="true">R</span>
            <div>
              <strong>MergeLens</strong>
              <span>Approval desk</span>
            </div>
          </div>
          <button type="button" className="queue-toggle" aria-controls="queue-browser" aria-expanded={queueOpen}
            onClick={() => setQueueOpen(value => !value)}>{queueOpen ? "Close queue" : "Browse queue"}</button>
        </div>

        <div className="queue-browser" id="queue-browser">
          <div className="queue-switch" role="group" aria-label="Queue view">
            <button type="button" aria-pressed={queueMode === "drafts"} onClick={() => { setQueueMode("drafts"); setReviewStatusFilter(""); }}>
              Drafts <span>{drafts.length}</span>
            </button>
            <button type="button" aria-pressed={queueMode === "runs"} onClick={() => { setQueueMode("runs"); setReviewStatusFilter(""); }}>
              Runs <span>{runs.length}</span>
            </button>
          </div>
          <input type="search" className="queue-search" aria-label="Search the queue" placeholder="Search title or branch…"
            value={query} onChange={(event) => setQuery(event.target.value)} />
          <div className="queue-selects">
            <select value={repoFilter} aria-label="Repository" onChange={(event) => { setRepoFilter(event.target.value); setBranchFilter(""); }}>
              <option value="">All repositories</option>
              {repositories.map(({ repository }) => <option key={repository}>{repository}</option>)}
            </select>
            {branches.length > 0 && <select value={branchFilter} aria-label="Branch" onChange={(event) => setBranchFilter(event.target.value)}>
              <option value="">All branches</option>
              {branches.map((branch) => <option key={branch}>{branch}</option>)}
            </select>}
            <select value={reviewStatusFilter} aria-label="Review status" onChange={(event) => setReviewStatusFilter(event.target.value)}>
              <option value="">All statuses</option>
              {[...new Set(queueItems.map((item) => item.status))].sort().map((status) =>
                <option key={status} value={status}>{label(status)}</option>)}
            </select>
            <select value={severityFilter} aria-label="Finding severity" onChange={(event) => setSeverityFilter(event.target.value)}>
              <option value="">All severities</option>
              {["CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO"].map((severity) =>
                <option key={severity} value={severity}>{label(severity)}</option>)}
            </select>
          </div>
          {queueMode === "drafts" && (
            <label className="queue-filter">
              <input type="checkbox" checked={pendingOnly} onChange={(event) => setPendingOnly(event.target.checked)} />
              Awaiting approval only
            </label>
          )}
          <ul className="queue" aria-label={queueMode === "drafts" ? "Review drafts" : "Review runs"}>
            {filteredQueue.map((item) => {
              const isActive = (queueMode === "drafts" ? selected : watching) === item.id;
              return (
                <li key={item.id}>
                  <button type="button" className={isActive ? "active" : ""} aria-pressed={isActive}
                    onClick={() => {
                      if (queueMode === "drafts") {
                        void open(item.id);
                      } else {
                        if (watching !== item.id) {
                          setProgress(null);
                          setWatching(item.id);
                        }
                        setQueueOpen(false);
                        requestAnimationFrame(() => document.getElementById("pipeline-overview")?.scrollIntoView({ block: "start" }));
                      }
                    }}>
                    <strong>{item.title || "Untitled pull request"}</strong>
                    <span className="queue-item-meta">
                      {item.run && item.run.prNumber > 0 && <span className="queue-reference">#{item.run.prNumber}</span>}
                      <span className={`pill ${tone(item.status)}`}>{label(item.status)}</span>
                    </span>
                    {(item.run || inbox[item.runId]) && <span className="meta">
                      {inbox[item.runId]?.repository ?? item.run?.repo}{inbox[item.runId]?.branch && ` · ${inbox[item.runId].branch}`}
                    </span>}
                  </button>
                </li>
              );
            })}
          </ul>
          {filteredQueue.length === 0 && (
            <p className="empty-note">{search ? "No matches." : queueMode === "runs" ? "No runs yet."
              : pendingOnly ? "No drafts awaiting approval." : "No review drafts yet."}</p>
          )}
        </div>
      </aside>

      <main className="workspace">
        <header className="topbar workspace-hero">
          <div className="hero-context">
            <h1>Review workspace</h1>
            {watchedRun && <p className="hero-repo">{watchedRun.repo}</p>}
          </div>
          <div className="top-actions">
            <span className={`api-pill ${offline ? "down" : "up"}`}>
              <i />
              {offline ? "API offline" : "API connected"}
            </span>
            <button type="button" className="btn" aria-expanded={showHelp} onClick={() => setShowHelp((value) => !value)}>
              How it works
            </button>
            <button type="button" className="btn" onClick={() => void load()}>Refresh</button>
            {nextDraft && (
              <button type="button" className="btn hero-review" onClick={() => void open(nextDraft.id)}>
                Review next draft <span aria-hidden="true">↗</span>
              </button>
            )}
          </div>
        </header>

        <WorkspaceTools api={API} repositories={repositories} reviewerToken={reviewerToken} setReviewerToken={setReviewerToken}
          watch={watch} filterRepo={(repo) => { setRepoFilter(repo); setBranchFilter(""); setQueueOpen(true); }} />

        {showHelp && (
          <section className="help-panel" aria-label="How a review moves through the system">
            <ol className="howto">
              {STEPS.map((step, index) => (
                <li key={step.title}>
                  <span className="step-no">{index + 1}</span>
                  <div>
                    <strong>{step.title}</strong>
                    <span>{step.detail}</span>
                  </div>
                </li>
              ))}
            </ol>
            <button type="button" className="help-dismiss" onClick={dismissHelp} aria-label="Hide this explanation">
              Got it
            </button>
          </section>
        )}

        {error && <p className="banner" role="alert">{error}</p>}

        <section className="metrics" aria-label="Queue summary">
          <Metric label="Awaiting approval" value={pending} tone="m-blue" delay={0} icon="◷" />
          <Metric label="Active runs" value={active} tone="m-amber" delay={60} icon="↗" />
          <Metric label="Posted" value={posted} tone="m-green" delay={120} icon="✓" />
          <Metric label="Reduced confidence" value={reduced} tone="m-red" delay={180} icon="!" />
        </section>

        <div className="overview" id="pipeline-overview">
          <Pipeline
            run={progress && !progress.finished ? progress.run : watchedRun ?? progress?.run ?? null}
            repo={watchedRun ? (watchedRun.prNumber < 0 ? watchedRun.repo : `${watchedRun.repo} #${watchedRun.prNumber}`) : null}
            tasks={progress?.tasks ?? []}
            findings={runFindings}
            tools={progress?.tools ?? []}
          />

          <aside className="overview-rail" aria-label="Review summary">
            {watchedRun && (
              <section className="panel run-brief" aria-labelledby="current-run-heading">
                <div className="panel-head">
                  <p className="eyebrow">Selected run</p>
                  <span className={`pill ${tone(watchedRun.status)}`}>{label(watchedRun.status)}</span>
                </div>
                <h2 id="current-run-heading">{watchedRun.title || "Untitled pull request"}</h2>
                <p className="run-repo">{watchedRun.repo} {watchedRun.prNumber > 0 && <strong>#{watchedRun.prNumber}</strong>}</p>
                <dl className="run-facts">
                  <div><dt>Commit</dt><dd><code>{watchedRun.headSha.slice(0, 8)}</code></dd></div>
                  <div><dt>Tokens</dt><dd>{watchedRun.tokensUsed.toLocaleString()}</dd></div>
                </dl>
                {watchedDraft && (
                  <button type="button" className="btn primary" onClick={() => void open(watchedDraft.id)}>
                    {watchedDraft.status === "PENDING_APPROVAL" ? "Review draft" : "Open draft"}
                  </button>
                )}
              </section>
            )}
            <section className="panel" aria-labelledby="queue-history-heading">
              <div className="panel-head">
                <h2 id="queue-history-heading">Queue history</h2>
                <span className="chart-period" title="Sampled every 8 seconds">{history.length} samples</span>
              </div>
              <LiveTrend samples={history} />
            </section>
            <section className="panel recommendation-panel" aria-labelledby="recommendations-heading">
              <div className="panel-head"><h2 id="recommendations-heading">Draft recommendations</h2></div>
              <HBars rows={recommendations} label="Draft recommendations" />
              {detailsId === selected && findings.length > 0 && (
                <>
                  <h3 className="eyebrow">Selected draft severity</h3>
                  <HBars rows={severities} label="Finding severity" />
                </>
              )}
            </section>
          </aside>
        </div>

        {current && (
          <article className="panel draft-panel" ref={draftPanel} tabIndex={-1} aria-labelledby="draft-heading">
            <div className="panel-head">
              <div>
                <p className="eyebrow">{isLocalDraft ? "Patch review" : currentRun ? `Review draft · PR #${currentRun.prNumber}` : "Review draft"}</p>
                <h2 id="draft-heading">{currentRun?.title || "Review draft"}</h2>
                <p className="sub">{current.summary}</p>
                {current.status === "SUPERSEDED" && (
                  <p className="sub">A newer commit replaced this draft. Open the latest run to review it.</p>
                )}

              </div>
              <div className="pills">
                <span className={`pill ${tone(current.recommendation)}`}>{label(current.recommendation)}</span>
                <span className={`pill ${tone(current.status)}`}>{label(current.status)}</span>
              </div>
            </div>
            <DraftLinks key={current.id} api={API} id={current.id} runId={current.runId} revision={current.fencingToken} />
            <PostingRecovery phase={current.postingPhase} attempts={current.postingAttempts}
              nextAttempt={current.postingNextAttemptAt} error={current.postError} reviewId={current.githubReviewId} />
            {current.status === "RETRYING" && <p className="banner" role="status">Agent retry in progress. Approval resumes when the draft is refreshed.</p>}
            {context?.changes && <ReviewChanges changes={context.changes} />}
            {readyForDecision && Boolean(context?.retryableAgents.length) && (
              <section className="review-context" aria-label="Agent retry">
                <h3>Failed or timed-out agents</h3>
                <div className="context-counts">
                  {context?.retryableAgents.map((agent) => (
                    <button key={agent} type="button" className="btn" disabled={sendingDecision}
                      onClick={() => void act(`retry/${agent}`)}>Retry {label(agent)}</button>
                  ))}
                </div>
              </section>
            )}
            {editing ? (
              <>
                <p className="sub">This sends the edited review body without inline comments.</p>
                <textarea aria-label="Review body" value={editedBody}
                  onChange={(event) => setEditedBody(event.target.value)} rows={18} />
              </>
            ) : (
              <details className="draft-source" open={decided ? true : undefined}>
                <summary>Review body</summary>
                <pre className="review-body">{current.body}</pre>
              </details>
            )}
            <div className="review-split">
              <div className="review-findings">
                {canSelectFindings && (
                  <div className="selection-head">
                    <div>
                      <h3>Findings</h3>
                      <p aria-live="polite">{selection.length} of {findingOptions.length} included</p>
                    </div>
                    <div className="finding-filters" role="group" aria-label="Filter findings">
                      {(["all", "included", "excluded"] as const).map((filter) => (
                        <button type="button" key={filter} aria-pressed={filter === findingFilter}
                          onClick={() => setFindingFilter(filter)}>{label(filter.toUpperCase())}</button>
                      ))}
                    </div>
                  </div>
                )}
                {canSelectFindings && visibleFindings.length === 0 && <p className="sub finding-empty">No {findingFilter} findings.</p>}
                {detailsId === selected && visibleFindings.map((finding) => (
                  <section key={finding.id} className={`finding ${finding.severity}`}>
                    <div className="finding-title">
                      <h3>{label(finding.category.toUpperCase())}</h3>
                      <div className="pills">
                        {context?.changes?.added.includes(finding.id) && <span className="pill wait">New</span>}
                        {context?.changes?.open.includes(finding.id) && <span className="pill">Still open</span>}
                        <span className={`pill ${tone(finding.severity)}`}>{label(finding.severity)}</span>
                      </div>
                    </div>
                    <p className="file">
                      {finding.file}{finding.lineStart ? `:${finding.lineStart}` : ""} · {finding.agent} ·
                      confidence {finding.confidence.toFixed(2)} · {finding.verification ? label(finding.verification) : "Unverified"}
                    </p>
                    <p className="message">{finding.message}</p>
                    {context?.patch && <button type="button" className="btn diff-jump"
                      onClick={() => setDiffTarget({ path: finding.file, line: finding.lineStart, id: finding.id })}>View in diff</button>}
                    {evidence.some((item) => item.findingId === finding.id) && (
                      <details className="finding-evidence">
                        <summary>View evidence</summary>
                        {evidence.filter((item) => item.findingId === finding.id).map((item) => (
                          <pre key={item.id} className="snippet">{item.snippet}</pre>
                        ))}
                      </details>
                    )}
                    {canSelectFindings && (
                      findingChoices[finding.id] ? (
                        <div className="finding-controls">
                          <label>
                            <input type="checkbox" checked={findingChoices[finding.id].included}
                              onChange={(event) => chooseFinding(finding.id, { included: event.target.checked })} />
                            Include finding
                          </label>
                          {findingChoices[finding.id].included && (
                            <details>
                              <summary>Edit finding message</summary>
                              <textarea aria-label={`Message for ${finding.category} in ${finding.file}`} rows={3}
                                value={findingChoices[finding.id].message}
                                onChange={(event) => chooseFinding(finding.id, { message: event.target.value })} />
                            </details>
                          )}
                        </div>
                      ) : <p className="file">Outside this draft</p>
                    )}
                  </section>
                ))}
              </div>
              {context?.patch ? <DiffViewer key={selected} patch={context.patch} target={diffTarget} />
                : <p className="sub diff-viewer" role="status">{contextStatus === "loading" ? "Loading saved diff…"
                  : contextStatus === "failed" ? "Could not load the saved diff." : "No saved diff for this run."}</p>}
            </div>
            {currentPreview && !decided && !editing && (
              <section className="finding review-preview" ref={previewPanel} tabIndex={-1} aria-label={isLocalDraft ? "Patch review preview" : "GitHub review preview"}>
                <div className="preview-head">
                  <h3>{isLocalDraft ? "Patch review preview" : "GitHub review preview"}</h3>
                  <span className={`pill ${tone(currentPreview.recommendation)}`}>{label(currentPreview.recommendation)}</span>
                </div>
                <div className="preview-columns">
                  <section aria-label="Review message">
                    <h4>Review message</h4>
                    <pre className="review-body">{currentPreview.body}</pre>
                  </section>
                  <section aria-label="Inline comments">
                    <h4>Inline comments <span>{currentPreview.inlineComments.length}</span></h4>
                    {currentPreview.inlineComments.map((comment, index) => (
                      <div className="preview-comment" key={index}>
                        <code>{comment.path}:{comment.line}</code>
                        <p>{comment.body}</p>
                      </div>
                    ))}
                    {currentPreview.inlineComments.length === 0 && <p className="sub">No inline comments.</p>}
                  </section>
                </div>
              </section>
            )}
            {!decided && <div className="actions draft-actions">
              {needsReviewerToken && !decided && (
                <label>
                  Reviewer token
                  <input ref={reviewerTokenInput} type="password" value={reviewerToken} autoComplete="off"
                    onChange={(event) => setReviewerToken(event.target.value)} />
                </label>
              )}
              {editing ? (
                <>
                  <button type="button" className="btn primary" disabled={!readyForDecision || sendingDecision || editedBody.trim() === ""} onClick={() => void act("edit")}>Save and approve</button>
                  <button type="button" className="btn" onClick={() => setEditing(false)}>Cancel</button>
                </>
              ) : (
                <>
                  {selectingFindings && !decided && (
                    <button type="button" className="btn" disabled={!readyForDecision || sendingDecision || !validSelection}
                      onClick={() => void act("preview")}>Preview selected findings</button>
                  )}
                  <button type="button" className="btn primary"
                    disabled={!readyForDecision || sendingDecision || detailsId !== selected || (selectingFindings && !currentPreview)}
                    onClick={() => void act("approve")}>{isLocalDraft ? "Finalize patch review" : selectingFindings ? "Approve selected findings" : "Approve"}</button>
                  <button type="button" className="btn" disabled={!readyForDecision || sendingDecision || detailsId !== selected}
                    onClick={() => { setEditedBody(currentPreview?.body ?? current.body); setEditing(true); }}>Edit full review</button>
                  <button type="button" className="btn danger" disabled={!readyForDecision || sendingDecision} onClick={() => void act("dismiss")}>Dismiss</button>
                </>
              )}
            </div>}
          </article>
        )}

        <section className="section-head">
          <div>
            <h2>Specialist activity</h2>
          </div>
        </section>
        <section className="team" aria-label="Specialist agents">
          {TEAM.map((agent) => {
            const tasks = progress?.tasks.filter((task) => task.agent === agent.id) ?? [];
            const status = tasks.some((task) => task.status === "RUNNING" || task.status === "PENDING")
              ? "WORKING"
              : tasks.length > 0 && tasks.every((task) => task.status === "COMPLETED")
                ? "COMPLETED"
                : tasks.some((task) => task.status === "FAILED" || task.status === "TIMED_OUT")
                  ? "FAILED"
                  : "IDLE";
            const found = runFindings.filter((finding) => finding.agent === agent.id).length;
            return (
              <article
                key={agent.id}
                className={`agent-card rise ${status.toLowerCase()}`}
                style={{ animationDelay: `${TEAM.indexOf(agent) * 70}ms`, "--c": agent.color } as CSSProperties}
              >
                <div className="row-top">
                  <h3>{agent.title}</h3>
                  <span className={`pill ${tone(status)}`}>{status === "IDLE" ? "Waiting" : label(status)}</span>
                </div>
                <p>{agent.job}</p>
                <p className="agent-meta">
                  {tasks.length === 0 ? "No task on the latest run yet." : `${tasks.length} task${tasks.length === 1 ? "" : "s"} · ${tasks.reduce((sum, task) => sum + task.steps, 0)} steps`}
                  {found > 0 ? ` · ${found} finding${found === 1 ? "" : "s"}` : ""}
                </p>
              </article>
            );
          })}
        </section>

        <div className="stage">
          {progress && (
            <details className="panel run-diagnostics">
              <summary>Run diagnostics</summary>
              <div className="panel-head">
                <div>
                  <h2>{progress.run.repo} #{progress.run.prNumber}</h2>
                  <p className="sub">
                    {progress.run.tokensUsed.toLocaleString()} tokens
                    {progress.run.reducedConfidence ? " · fallback model, lower confidence" : ""}
                    {progress.run.unfinishedAgents ? ` · still open: ${progress.run.unfinishedAgents}` : ""}
                  </p>
                </div>
                <div className="pills">
                  <span className={`pill ${tone(progress.run.status)}`}>
                    {!progress.finished && <span className="live-dot" />}
                    {label(progress.run.status)}
                  </span>
                  <span className="pill neutral">{progress.finished ? "Finished" : "Live"}</span>
                </div>
              </div>
              <div className="workboard">
                {TEAM.map((agent) => {
                  const tasks = progress.tasks.filter((task) => task.agent === agent.id);
                  const found = runFindings.filter((finding) => finding.agent === agent.id).length;
                  const steps = tasks.reduce((sum, task) => sum + task.steps, 0);
                  const done = tasks.filter((task) => task.status === "COMPLETED").length;
                  const working = tasks.some((task) => task.status === "RUNNING" || task.status === "PENDING");
                  const failed = tasks.some((task) => task.status === "FAILED" || task.status === "TIMED_OUT");
                  const state = working ? "WORKING" : failed ? "FAILED" : tasks.length > 0 && done === tasks.length ? "COMPLETED" : "IDLE";
                  return (
                    <article key={agent.id} className="work-card" style={{ "--c": agent.color } as CSSProperties}>
                      <div className="row-top">
                        <h3>{agent.title}</h3>
                        <span className={`pill ${tone(state)}`}>{state === "IDLE" ? "Waiting" : label(state)}</span>
                      </div>
                      <p>{done}/{tasks.length || 0} chunks · {steps} steps{found > 0 ? ` · ${found} findings` : ""}</p>
                      <div className="chunks">
                        {tasks.map((task) => (
                          <span key={task.chunkIndex} className={`chunk ${tone(task.status)}`}>
                            Chunk {task.chunkIndex} · {task.steps}
                          </span>
                        ))}
                      </div>
                    </article>
                  );
                })}
              </div>
              <h3 className="eyebrow">Tool calls</h3>
              <ol className="timeline">
                {progress.tools.map((tool, index) => (
                  <li key={`${tool.agent}-${tool.tool}-${index}`}>
                    <span className="who">{tool.agent}{tool.sideEffect ? " · once" : ""}</span>
                    <span><code>{tool.tool}</code> {tool.resultPreview}</span>
                  </li>
                ))}
              </ol>
              {progress.tools.length === 0 && <p className="sub">No tool calls yet.</p>}
            </details>
          )}

          {!current && !progress && (
            <section className="panel blank">
              <div>
                <h2>Nothing selected</h2>
                <p>Choose a run to watch the agents, or a draft to approve, edit, or dismiss it.</p>
              </div>
            </section>
          )}
        </div>
      </main>
    </div>
  );
}
