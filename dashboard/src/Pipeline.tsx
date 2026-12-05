import { useEffect, useState, type CSSProperties } from "react";

type PipelineTask = { agent: string; chunkIndex: number; status: string; steps: number };
type PipelineFinding = {
  id: string;
  agent: string;
  file: string;
  lineStart: number | null;
  severity: string;
  category: string;
  confidence: number;
  verification: string | null;
};
type PipelineTool = { agent: string; tool: string; sideEffect: boolean; resultPreview: string };
type PipelineRun = {
  prNumber: number;
  status: string;
  tokensUsed: number;
  reducedConfidence: boolean;
  unfinishedAgents: string | null;
};

type PipelineProps = {
  run: PipelineRun | null;
  repo: string | null;
  tasks: PipelineTask[];
  findings: PipelineFinding[];
  tools: PipelineTool[];
};

export const AGENTS = [
  { id: "security", short: "SEC", title: "Security", color: "#e5484d", job: "Looks for SQL injection, hardcoded secrets, unsafe deserialization, and weak auth." },
  { id: "performance", short: "PERF", title: "Performance", color: "#f5a524", job: "Looks for N+1 queries, blocking calls, unbounded collections, and missing indexes." },
  { id: "design", short: "DES", title: "Design", color: "#8e6cf0", job: "Looks for layering mistakes, naming problems, and unclear null contracts." },
  { id: "test", short: "TEST", title: "Test", color: "#12a594", job: "Looks for missing tests, then runs a sandboxed check. It does not execute pull-request code." },
  { id: "verifier", short: "VER", title: "Verifier", color: "#3e7bfa", job: "Checks high-severity and low-confidence findings and confirms, downgrades, or rejects them." }
];

const RADIUS = 100;
const VIEW = 300;
const CENTER = VIEW / 2;
const POINTS = AGENTS.map((_, index) => {
  const angle = (-90 + index * (360 / AGENTS.length)) * (Math.PI / 180);
  return { x: Math.cos(angle) * RADIUS, y: Math.sin(angle) * RADIUS };
});

const STAGES = ["Webhook", "Planner", "Agents", "Verifier", "Draft", "You", "GitHub"];
const PATCH_STAGES = ["Patch", "Planner", "Agents", "Verifier", "Draft", "You"];
const REDUCED_MOTION = "(prefers-reduced-motion: reduce)";

const STAGE_FOR_STATUS: Record<string, number> = {
  PLANNING: 1,
  RUNNING: 2,
  VERIFYING: 3,
  AGGREGATING: 4,
  PARTIAL: 4,
  PENDING_APPROVAL: 5,
  DISMISSED: 5,
  APPROVED: 6,
  FINALIZED: PATCH_STAGES.length,
  POSTED: STAGES.length
};

function agentState(tasks: PipelineTask[]) {
  if (tasks.length === 0) return "idle";
  if (tasks.some((task) => task.status === "RUNNING" || task.status === "PENDING")) return "working";
  if (tasks.some((task) => task.status === "FAILED" || task.status === "TIMED_OUT")) return "failed";
  return "done";
}

function words(value: string) {
  return value.toLowerCase().replaceAll("_", " ").replace(/\b\w/g, (letter) => letter.toUpperCase());
}

function stateLabel(state: string) {
  if (state === "working") return "Working";
  if (state === "failed") return "Failed";
  if (state === "done") return "Done";
  return "Waiting";
}

function severityTone(severity: string) {
  if (severity === "CRITICAL" || severity === "HIGH") return "bad";
  if (severity === "MEDIUM") return "wait";
  return "neutral";
}

export function Pipeline({ run, repo, tasks, findings, tools }: PipelineProps) {
  const [selected, setSelected] = useState<string | null>(null);
  const [reducedMotion, setReducedMotion] = useState(() => window.matchMedia(REDUCED_MOTION).matches);
  const status = run?.status ?? null;
  const stages = run && run.prNumber < 0 ? PATCH_STAGES : STAGES;
  const active = status ? STAGE_FOR_STATUS[status] ?? -1 : -1;
  const failed = status === "FAILED";
  const superseded = status === "SUPERSEDED";
  const completed = tasks.filter((task) => task.status === "COMPLETED").length;
  const runLive = active >= 0 && active < STAGE_FOR_STATUS.PENDING_APPROVAL;
  const awaitingApproval = status === "PENDING_APPROVAL";
  const agent = AGENTS.find((item) => item.id === selected) ?? null;

  useEffect(() => {
    const preference = window.matchMedia(REDUCED_MOTION);
    const update = () => setReducedMotion(preference.matches);
    preference.addEventListener("change", update);
    return () => preference.removeEventListener("change", update);
  }, []);

  function toggle(id: string) {
    setSelected((current) => (current === id ? null : id));
  }

  return (
    <article className={`panel pipeline${runLive ? " is-processing" : ""}`}>
      <div className="panel-head">
        <div>
          <h2>Live pipeline</h2>
          <p className="sub">
            {repo ? `${repo} · ${completed} of ${tasks.length} tasks complete` : "Waiting for the first pull request."}
          </p>
        </div>
        {status && (
          <span className={`pill ${failed || superseded ? "bad" : active >= stages.length ? "good" : "wait"}`}>
            {active >= 0 && active < stages.length && <span className="live-dot" />}
            {words(status)}
          </span>
        )}
      </div>

      <div className={`constellation${runLive ? " processing" : ""}${awaitingApproval ? " awaiting" : ""}`}>
        <span className="field-glow" aria-hidden="true" />
        <span className="ring orbit-trace" aria-hidden="true" />
        <span className="ring" aria-hidden="true" />
        <span className="ring inner" aria-hidden="true" />
        <div className="orbit-layer">
          <svg className="links" viewBox={`0 0 ${VIEW} ${VIEW}`} aria-hidden="true">
            {AGENTS.map((item, index) => {
              const state = agentState(tasks.filter((task) => task.agent === item.id));
              const x = CENTER + POINTS[index].x;
              const y = CENTER + POINTS[index].y;
              const path = `M${CENTER} ${CENTER} L${x.toFixed(1)} ${y.toFixed(1)}`;
              const outbound = state === "working";
              const duration = outbound ? 1.35 : awaitingApproval ? 3.8 : 2.6;
              const route = outbound ? path : `M${x.toFixed(1)} ${y.toFixed(1)} L${CENTER} ${CENTER}`;
              return (
                <g key={item.id} className={`link ${state}${selected === item.id ? " picked" : ""}`}
                  style={{ color: item.color }}>
                  <path d={path} stroke={item.color} />
                  {!reducedMotion && (outbound || state === "done") && (
                    (outbound ? [0, 0.34, 0.68] : [0, 0.55]).map((offset) => (
                      <g key={`${state}-${offset}`} className="packet">
                        <animateMotion
                          dur={`${duration}s`}
                          begin={`-${offset * duration}s`}
                          repeatCount="indefinite"
                          path={route}
                          rotate="auto"
                          calcMode="linear"
                        />
                        <ellipse className="packet-tail" cx="-5.5" rx="6" ry="1.6" fill="currentColor" />
                        <circle r="3.1" fill="currentColor" />
                        <circle r="1.35" fill="#f8f3ff" />
                      </g>
                    ))
                  )}
                </g>
              );
            })}
          </svg>
          {AGENTS.map((item, index) => {
            const agentTasks = tasks.filter((task) => task.agent === item.id);
            const state = agentState(agentTasks);
            const count = findings.filter((finding) => finding.agent === item.id).length;
            return (
              <button
                key={item.id}
                type="button"
                className={`sat ${state}${selected === item.id ? " picked" : ""}`}
                style={{ "--x": `${POINTS[index].x}px`, "--y": `${POINTS[index].y}px`, "--c": item.color } as CSSProperties}
                onClick={() => toggle(item.id)}
                aria-pressed={selected === item.id}
                aria-label={`${item.title} agent, ${stateLabel(state)}${count > 0 ? `, ${count} findings` : ""}`}
              >
                <span className="sat-signal" aria-hidden="true" />
                <span className="sat-face">
                  <strong>{item.short}</strong>
                  {count > 0 && <em key={count} className="badge">{count}</em>}
                </span>
              </button>
            );
          })}
        </div>
        <button
          type="button"
          className={`hub${selected === "hub" ? " picked" : ""}${runLive ? " live" : ""}`}
          onClick={() => toggle("hub")}
          aria-pressed={selected === "hub"}
          aria-label="Orchestrator run summary"
        >
          <span className="hub-dial" aria-hidden="true" />
          <span className="hub-wave" aria-hidden="true" />
          <span className="hub-wave second" aria-hidden="true" />
          <strong>Orchestrator</strong>
          <small>{completed}/{tasks.length} tasks</small>
        </button>
        <p className="constellation-hint">{selected ? "Click again to close" : "Click any node to inspect it"}</p>
      </div>

      <ol className="flow" aria-label="Review stages">
        {stages.map((stage, index) => {
          const state = failed ? "idle" : index < active ? "done" : index === active ? "current" : "idle";
          return (
            <li key={stage} className={`flow-step ${state}`} aria-current={state === "current" ? "step" : undefined}>
              <span className="flow-dot">{state === "done" ? "✓" : index + 1}</span>
              <span>{stage}</span>
            </li>
          );
        })}
      </ol>

      {agent && (
        <AgentDetail
          key={agent.id}
          agent={agent}
          tasks={tasks.filter((task) => task.agent === agent.id)}
          findings={findings.filter((finding) => finding.agent === agent.id)}
          tools={tools.filter((tool) => tool.agent === agent.id)}
          onClose={() => setSelected(null)}
        />
      )}

      {selected === "hub" && run && (
        <section className="inspector" style={{ "--c": "#3e7bfa" } as CSSProperties}>
          <header className="inspector-head">
            <div>
              <p className="eyebrow">Orchestrator</p>
              <h3>Run summary</h3>
            </div>
            <button type="button" className="btn" onClick={() => setSelected(null)}>Close</button>
          </header>
          <div className="stat-grid">
            <div><span>Status</span><strong>{words(run.status)}</strong></div>
            <div><span>Tasks done</span><strong>{completed}/{tasks.length}</strong></div>
            <div><span>Findings</span><strong>{findings.length}</strong></div>
            <div><span>Tokens</span><strong>{run.tokensUsed.toLocaleString()}</strong></div>
          </div>
          <p className="inspector-note">
            {run.reducedConfidence
              ? "The fallback model answered part of this run, so confidence is lower."
              : "Every agent answered on the primary model."}
            {run.unfinishedAgents ? ` Still open: ${run.unfinishedAgents}.` : ""}
          </p>
        </section>
      )}

      {!selected && (
        <ul className="legend-agents">
          {AGENTS.map((item) => {
            const agentTasks = tasks.filter((task) => task.agent === item.id);
            const state = agentState(agentTasks);
            const count = findings.filter((finding) => finding.agent === item.id).length;
            const steps = agentTasks.reduce((sum, task) => sum + task.steps, 0);
            return (
              <li key={item.id}>
                <button type="button" onClick={() => toggle(item.id)}>
                  <i style={{ background: item.color }} />
                  <span className="legend-name">{item.title}</span>
                  <span className={`legend-state ${state}`}>{stateLabel(state)}</span>
                  <span className="legend-count">{count > 0 ? `${count} found` : `${steps} steps`}</span>
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </article>
  );
}

function AgentDetail({
  agent,
  tasks,
  findings,
  tools,
  onClose
}: {
  agent: (typeof AGENTS)[number];
  tasks: PipelineTask[];
  findings: PipelineFinding[];
  tools: PipelineTool[];
  onClose: () => void;
}) {
  const state = agentState(tasks);
  const done = tasks.filter((task) => task.status === "COMPLETED").length;
  const steps = tasks.reduce((sum, task) => sum + task.steps, 0);

  return (
    <section className="inspector" style={{ "--c": agent.color } as CSSProperties}>
      <header className="inspector-head">
        <div>
          <p className="eyebrow">{agent.title} agent</p>
          <h3>{stateLabel(state)}</h3>
        </div>
        <button type="button" className="btn" onClick={onClose}>Close</button>
      </header>
      <p className="inspector-note">{agent.job}</p>

      <div className="stat-grid">
        <div><span>Chunks</span><strong>{done}/{tasks.length}</strong></div>
        <div><span>Steps</span><strong>{steps}</strong></div>
        <div><span>Findings</span><strong>{findings.length}</strong></div>
        <div><span>Tool calls</span><strong>{tools.length}</strong></div>
      </div>

      <h4 className="eyebrow">Chunks</h4>
      <div className="chunk-row">
        {tasks.length === 0 && <span className="muted">No task on this run.</span>}
        {tasks.map((task) => (
          <span key={task.chunkIndex} className={`chunk ${task.status === "COMPLETED" ? "good" : task.status === "FAILED" || task.status === "TIMED_OUT" ? "bad" : "wait"}`}>
            Chunk {task.chunkIndex} · {words(task.status)} · {task.steps} step{task.steps === 1 ? "" : "s"}
          </span>
        ))}
      </div>

      <h4 className="eyebrow">Findings</h4>
      {findings.length === 0 ? (
        <p className="muted">
          {agent.id === "verifier"
            ? "The verifier does not add findings. It updates the verification status on other agents' findings."
            : agent.id === "test"
              ? "No findings kept. Without Docker the sandbox check cannot run, so this agent drops what it cannot prove."
              : "No findings on this run."}
        </p>
      ) : (
        <ul className="finding-list">
          {findings.map((finding) => (
            <li key={finding.id}>
              <span className={`pill ${severityTone(finding.severity)}`}>{words(finding.severity)}</span>
              <div>
                <strong>{finding.category.replaceAll("_", " ")}</strong>
                <span>
                  {finding.file.split("/").pop()}{finding.lineStart ? `:${finding.lineStart}` : ""} · confidence {finding.confidence.toFixed(2)}
                </span>
              </div>
              <span className={`verify ${finding.verification === "CONFIRMED" ? "ok" : ""}`}>
                {finding.verification ? words(finding.verification) : "Unverified"}
              </span>
            </li>
          ))}
        </ul>
      )}

      {tools.length > 0 && (
        <>
          <h4 className="eyebrow">Tool calls</h4>
          <ol className="tool-list">
            {tools.map((tool, index) => (
              <li key={`${tool.tool}-${index}`}>
                <code>{tool.tool}</code>
                {tool.sideEffect && <span className="pill neutral">runs once</span>}
                <span className="muted">{tool.resultPreview}</span>
              </li>
            ))}
          </ol>
        </>
      )}
    </section>
  );
}
