import { useEffect, useMemo, useRef, useState } from "react";

export type DraftContext = {
  patch: string | null;
  changes: { previousHead: string; added: string[]; open: string[]; resolved: {
    id: string; path: string; line: number | null; message: string;
  }[] } | null;
  retryableAgents: string[];
};
export type DiffTarget = { path: string; line: number | null; id: string };
type DiffLine = { old: number | null; next: number | null; text: string; kind: string };
type DiffFile = { path: string; oldPath: string; lines: DiffLine[] };

function parsePatch(patch: string): DiffFile[] {
  const files: DiffFile[] = [];
  let file: DiffFile | undefined;
  let old = 0;
  let next = 0;
  let inHunk = false;
  for (const text of patch.split(/\r?\n/)) {
    if (text.startsWith("diff --git ")) {
      const fallback = text.match(/ b\/(.+)$/)?.[1] ?? text.slice(11);
      file = { path: fallback, oldPath: fallback, lines: [] };
      files.push(file);
      inHunk = false;
      continue;
    }
    if (!file && text.startsWith("--- ")) {
      file = { path: "", oldPath: "", lines: [] };
      files.push(file);
    }
    if (!file) continue;
    const hunk = text.match(/^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/);
    if (hunk) {
      old = Number(hunk[1]);
      next = Number(hunk[2]);
      inHunk = true;
      file.lines.push({ old: null, next: null, text, kind: "hunk" });
    } else if (!inHunk && (text.startsWith("--- ") || text.startsWith("+++ "))) {
      const path = text.slice(4).split("\t")[0].replace(/^([ab])\//, "");
      if (text.startsWith("--- ")) file.oldPath = path;
      else file.path = path === "/dev/null" ? file.oldPath : path;
    } else if (inHunk && text.startsWith("+")) {
      file.lines.push({ old: null, next: next++, text, kind: "addition" });
    } else if (inHunk && text.startsWith("-")) {
      file.lines.push({ old: old++, next: null, text, kind: "deletion" });
    } else if (inHunk && text.startsWith(" ")) {
      file.lines.push({ old: old++, next: next++, text, kind: "context" });
    }
  }
  return files;
}

export function DiffViewer({ patch, target }: { patch: string; target: DiffTarget | null }) {
  const files = useMemo(() => parsePatch(patch), [patch]);
  const [selectedPath, setSelectedPath] = useState("");
  const panel = useRef<HTMLElement>(null);
  const viewport = useRef<HTMLDivElement>(null);
  const selectedLine = useRef<HTMLDivElement>(null);
  const targetFile = files.find((file) => file.path === target?.path || file.oldPath === target?.path);
  const file = (target && selectedPath === "" ? targetFile : files.find((entry) => entry.path === selectedPath)) ?? files[0];
  const row = target?.line == null || targetFile !== file ? undefined : file?.lines.find((line) => line.next === target.line);

  useEffect(() => {
    setSelectedPath("");
    if (target) {
      panel.current?.focus({ preventScroll: true });
      panel.current?.scrollIntoView({ block: "nearest" });
    }
  }, [target]);

  useEffect(() => {
    if (row && viewport.current && selectedLine.current) {
      viewport.current.scrollTop = selectedLine.current.offsetTop - viewport.current.clientHeight / 3;
    } else if (viewport.current) {
      viewport.current.scrollTop = 0;
    }
  }, [row, file, target]);

  function downloadPatch() {
    const url = URL.createObjectURL(new Blob([patch], { type: "text/plain" }));
    const link = document.createElement("a");
    link.href = url;
    link.download = "review.patch";
    link.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  return (
    <section className="diff-viewer" ref={panel} tabIndex={-1} aria-label="Saved pull request diff">
      <header>
        <div className="diff-heading"><h3>Saved diff</h3><button className="btn" type="button" onClick={downloadPatch}>Download patch</button></div>
        {file && <select aria-label="Diff file" value={file.path} onChange={(event) => setSelectedPath(event.target.value)}>
          {files.map((entry, index) => <option key={index} value={entry.path}>{entry.path}</option>)}
        </select>}
      </header>
      {target && selectedPath === "" && !targetFile && <p className="sub">This file is outside the saved diff.</p>}
      {target && targetFile === file && target.line != null && !row && <p className="sub">Line {target.line} is outside the saved hunks.</p>}
      {file?.lines.length ? (
        <div className="diff-lines" ref={viewport} tabIndex={0} aria-label="Diff lines">
          {file.lines.map((line, index) =>
            <div key={index} ref={line === row ? selectedLine : undefined} className={`diff-line ${line.kind}${line === row ? " diff-highlight" : ""}`}>
              <span>{line.old}</span><span>{line.next}</span><code>{line.text}</code>
            </div>
          )}
        </div>
      ) : <p className="sub">No text changes in this file.</p>}
    </section>
  );
}

export function ReviewChanges({ changes }: { changes: NonNullable<DraftContext["changes"]> }) {
  return (
    <details className="review-context" open>
      <summary>Changes since {changes.previousHead.slice(0, 8)}</summary>
      <div className="context-counts">
        <span><strong>{changes.added.length}</strong> New</span>
        <span><strong>{changes.open.length}</strong> Still open</span>
        <span><strong>{changes.resolved.length}</strong> Resolved</span>
      </div>
      {changes.resolved.length > 0 && <ul aria-label="Resolved findings">
        {changes.resolved.map((finding) => <li key={finding.id}>
          <code>{finding.path}{finding.line == null ? "" : `:${finding.line}`}</code> {finding.message}
        </li>)}
      </ul>}
    </details>
  );
}

const POSTING_PHASES: Record<string, string> = {
  CHECK_GITHUB: "Checking whether a review already exists",
  REVIEW_SUBMISSION: "Submitting the review",
  RECONCILIATION: "Checking GitHub after an interrupted submission",
  COMMIT_STATUS: "Review confirmed. Updating the commit status.",
  POSTED: "Review posted to GitHub"
};

export function PostingRecovery({ phase, attempts, nextAttempt, error, reviewId }: {
  phase: string | null | undefined; attempts?: number; nextAttempt?: string | null;
  error: string | null; reviewId?: number | null;
}) {
  if (!phase && !error) return null;
  return (
    <section className="review-context" aria-label="GitHub posting">
      <h3>GitHub posting</h3>
      {phase && <p>{POSTING_PHASES[phase] ?? phase}</p>}
      <div className="context-counts">
        {attempts != null && <span>Attempts <strong>{attempts}</strong></span>}
        {reviewId != null && <span>Review <strong>#{reviewId}</strong></span>}
        {nextAttempt && <span>Retry scheduled for <time dateTime={nextAttempt}>{new Date(nextAttempt).toLocaleString()}</time></span>}
      </div>
      {error && <p className="banner">{error}</p>}
    </section>
  );
}
