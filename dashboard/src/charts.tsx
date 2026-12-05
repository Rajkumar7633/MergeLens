export type Sample = {
  id: number;
  t: string;
  waiting: number;
  working: number;
  posted: number;
  reduced: number;
};

export type Bar = { name: string; value: number; color: string };

const SERIES = [
  { key: "waiting" as const, name: "Waiting", color: "#2457d6" },
  { key: "working" as const, name: "Working", color: "#d3920c" },
  { key: "posted" as const, name: "Posted", color: "#0d7a45" },
  { key: "reduced" as const, name: "Reduced confidence", color: "#b42318" }
];

export function LiveTrend({ samples }: { samples: Sample[] }) {
  const width = 640;
  const height = 210;
  const pad = { left: 32, right: 12, top: 16, bottom: 28 };
  const innerW = width - pad.left - pad.right;
  const innerH = height - pad.top - pad.bottom;
  const max = Math.max(1, ...samples.flatMap((sample) => SERIES.map((series) => sample[series.key])));
  const ticks = max > 1 ? [0, Math.ceil(max / 2), max] : [0, max];

  function x(index: number) {
    if (samples.length <= 1) return pad.left + innerW / 2;
    return pad.left + (index / (samples.length - 1)) * innerW;
  }

  function y(value: number) {
    return pad.top + (1 - value / max) * innerH;
  }

  return (
    <figure className="chart">
      <svg viewBox={`0 0 ${width} ${height}`} role="img" aria-label="Live queue over the last samples">
        {ticks.map((tick) => (
          <g key={tick}>
            <line x1={pad.left} x2={width - pad.right} y1={y(tick)} y2={y(tick)} className="grid" />
            <text x={pad.left - 8} y={y(tick) + 4} className="axis" textAnchor="end">{tick}</text>
          </g>
        ))}
        {SERIES.map((series) => {
          const points = samples.map((sample, index) => `${x(index).toFixed(1)},${y(sample[series.key]).toFixed(1)}`);
          return (
            <g key={series.key}>
              {samples.length > 1 && (
                <polyline
                  className="trend-line"
                  pathLength={1}
                  points={points.join(" ")}
                  fill="none"
                  stroke={series.color}
                  strokeWidth="2.4"
                  strokeLinejoin="round"
                  strokeLinecap="round"
                />
              )}
              {samples.map((sample, index) => (
                <circle
                  className="trend-dot"
                  key={`${series.key}-${sample.id}`}
                  cx={x(index)}
                  cy={y(sample[series.key])}
                  r="3.2"
                  fill={series.color}
                />
              ))}
            </g>
          );
        })}
        {samples.length > 0 && (
          <text x={pad.left} y={height - 8} className="axis">{samples[0].t}</text>
        )}
        {samples.length > 1 && (
          <text x={width - pad.right} y={height - 8} className="axis" textAnchor="end">{samples[samples.length - 1].t}</text>
        )}
      </svg>
      <figcaption className="legend">
        {SERIES.map((series) => (
          <span key={series.key}><i style={{ background: series.color }} />{series.name}</span>
        ))}
      </figcaption>
      {samples.length < 2 && <p className="sub">The line fills in as the queue is polled.</p>}
    </figure>
  );
}

export function HBars({ rows, label }: { rows: Bar[]; label: string }) {
  const max = Math.max(1, ...rows.map((row) => row.value));
  return (
    <div className="hbars" role="img" aria-label={label}>
      {rows.map((row) => (
        <div className="hbar" key={row.name}>
          <div className="hbar-label"><span>{row.name}</span><strong>{row.value}</strong></div>
          <div className="hbar-track">
            <div className="hbar-fill" style={{ width: `${(row.value / max) * 100}%`, background: row.color }} />
          </div>
        </div>
      ))}
    </div>
  );
}
