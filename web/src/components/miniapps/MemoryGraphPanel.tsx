// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { BookOpen, Brain, ExternalLink, List, Network, Plus, RefreshCw, Search, Trash2 } from "lucide-react";
import { apiJson } from "../../lib/api";
import { ExternalPanelEmbed } from "./ExternalPanelEmbed";

interface GraphFact {
  label?: string;
  name: string;
  summary?: string;
  source?: string;
  valid_from?: number;
}

interface CoreFact {
  text: string;
  source?: string;
}

interface MemoryResponse {
  ok?: boolean;
  graph_count?: number;
  graph_facts?: GraphFact[];
  core_facts?: CoreFact[];
}

const NODE_COLORS = [
  "var(--faserf-accent)",
  "var(--faserf-info)",
  "var(--faserf-ok)",
  "var(--faserf-warn)",
  "var(--faserf-accent-2)",
  "var(--faserf-err)",
];

function buildRadialLayout(facts: GraphFact[]) {
  const groups = new Map<string, GraphFact[]>();
  for (const f of facts) {
    const lbl = (f.label || "Fact").trim() || "Fact";
    const list = groups.get(lbl) ?? [];
    list.push(f);
    groups.set(lbl, list);
  }
  const cx = 360;
  const cy = 220;
  const entries = Array.from(groups.entries());
  const hubs: Array<{ label: string; x: number; y: number; color: string; count: number }> = [];
  const leaves: Array<{ fact: GraphFact; x: number; y: number; px: number; py: number; color: string }> = [];

  entries.forEach(([label, list], gi) => {
    const angle = (gi / Math.max(entries.length, 1)) * Math.PI * 2 - Math.PI / 2;
    const hr = entries.length === 1 ? 0 : 105;
    const hx = cx + Math.cos(angle) * hr;
    const hy = cy + Math.sin(angle) * hr;
    const color = NODE_COLORS[gi % NODE_COLORS.length];
    hubs.push({ label, x: hx, y: hy, color, count: list.length });

    const spread = entries.length === 1 ? Math.PI * 2 : Math.max(0.7, (Math.PI * 1.6) / Math.max(entries.length, 1));
    list.slice(0, 12).forEach((fact, fi) => {
      const subOffset = list.length === 1 ? 0 : (fi / Math.max(Math.min(list.length, 12) - 1, 1) - 0.5) * spread;
      const la = angle + subOffset;
      const lr = 78 + (fi % 2) * 28;
      leaves.push({
        fact,
        x: Math.max(44, Math.min(676, hx + Math.cos(la) * lr)),
        y: Math.max(30, Math.min(410, hy + Math.sin(la) * lr)),
        px: hx,
        py: hy,
        color,
      });
    });
  });

  return { cx, cy, hubs, leaves };
}

export function MemoryGraphPanel() {
  const [query, setQuery] = useState("");
  const [graphFacts, setGraphFacts] = useState<GraphFact[]>([]);
  const [coreFacts, setCoreFacts] = useState<CoreFact[]>([]);
  const [selected, setSelected] = useState<GraphFact | null>(null);
  const [viewMode, setViewMode] = useState<"graph" | "list" | "wiki">("graph");
  const [loading, setLoading] = useState(false);
  const [notice, setNotice] = useState("");
  const [newName, setNewName] = useState("");
  const [newLabel, setNewLabel] = useState("Fact");
  const [newSummary, setNewSummary] = useState("");

  const load = useCallback(async (search = "") => {
    setLoading(true);
    try {
      const qs = search.trim() ? `?q=${encodeURIComponent(search.trim())}&limit=80` : "?limit=80";
      const res = await apiJson<MemoryResponse>(`/api/memory${qs}`);
      setGraphFacts(Array.isArray(res.graph_facts) ? res.graph_facts : []);
      setCoreFacts(Array.isArray(res.core_facts) ? res.core_facts : []);
      setNotice("");
    } catch {
      setNotice("Memory Graph endpoint unavailable (offline or unauthorized).");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load("");
  }, [load]);

  const layout = useMemo(() => buildRadialLayout(graphFacts), [graphFacts]);

  const addFact = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    try {
      await apiJson("/api/memory", {
        method: "POST",
        body: JSON.stringify({ name: newName.trim(), label: newLabel.trim() || "Fact", summary: newSummary.trim() }),
      });
      setNewName("");
      setNewSummary("");
      setNotice("Saved fact to knowledge graph.");
      void load(query);
    } catch {
      setNotice("Failed to save fact.");
    }
  };

  const deleteFact = async (name: string) => {
    try {
      await apiJson(`/api/memory/${encodeURIComponent(name)}`, { method: "DELETE" });
      if (selected?.name === name) setSelected(null);
      setNotice(`Deleted "${name}".`);
      void load(query);
    } catch {
      setNotice("Failed to delete fact.");
    }
  };

  if (viewMode === "wiki") {
    return (
      <div className="space-y-3">
        <div className="flex items-center justify-between">
          <span className="text-xs font-medium text-text-muted">Wiki.js / Paperless Fallback</span>
          <button
            type="button"
            onClick={() => setViewMode("graph")}
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
          >
            <Network className="h-3.5 w-3.5" aria-hidden="true" /> Back to Memory Graph
          </button>
        </div>
        <ExternalPanelEmbed kind="knowledge" />
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Brain className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-sm font-semibold text-text">Memory Graph</h2>
          <span className="rounded-full bg-surface px-2 py-0.5 text-[11px] text-text-muted">
            {graphFacts.length} nodes · {coreFacts.length} core
          </span>
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          <button
            type="button"
            aria-pressed={viewMode === "graph"}
            onClick={() => setViewMode("graph")}
            className={`inline-flex items-center gap-1 rounded-xl px-2.5 py-1 text-xs font-medium ${viewMode === "graph" ? "bg-accent text-on-accent" : "border border-border bg-surface text-text"}`}
          >
            <Network className="h-3.5 w-3.5" aria-hidden="true" /> Graph
          </button>
          <button
            type="button"
            aria-pressed={viewMode === "list"}
            onClick={() => setViewMode("list")}
            className={`inline-flex items-center gap-1 rounded-xl px-2.5 py-1 text-xs font-medium ${viewMode === "list" ? "bg-accent text-on-accent" : "border border-border bg-surface text-text"}`}
          >
            <List className="h-3.5 w-3.5" aria-hidden="true" /> List
          </button>
          <button
            type="button"
            onClick={() => setViewMode("wiki")}
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-2.5 py-1 text-xs text-text"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" /> Wiki Embed
          </button>
          <button
            type="button"
            onClick={() => void load(query)}
            aria-label="Refresh memory graph"
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-2.5 py-1 text-xs text-text"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
          </button>
        </div>
      </div>

      <form
        onSubmit={(e) => {
          e.preventDefault();
          void load(query);
        }}
        className="flex gap-2"
      >
        <div className="relative flex-1">
          <Search className="pointer-events-none absolute left-3 top-2 h-3.5 w-3.5 text-text-muted" aria-hidden="true" />
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Search entities, labels or summaries…"
            aria-label="Search memory graph"
            className="w-full rounded-xl border border-border bg-surface py-1.5 pl-8 pr-3 text-xs text-text"
          />
        </div>
        <button type="submit" className="rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-on-accent">
          Search
        </button>
      </form>

      {notice && <p className="text-xs text-text-muted" role="status">{notice}</p>}

      {viewMode === "graph" ? (
        <div className="grid gap-3 lg:grid-cols-[1fr_260px]">
          <div className="overflow-hidden rounded-2xl border border-border bg-surface/50 p-2">
            {graphFacts.length === 0 ? (
              <div className="flex h-64 items-center justify-center text-xs text-text-muted">
                No graph facts loaded. Add a fact below or check FalkorDB connectivity.
              </div>
            ) : (
              <svg viewBox="0 0 720 440" className="h-[360px] w-full" role="img" aria-label="Knowledge graph visualization">
                {layout.hubs.map((h) => (
                  <line key={`l-hub-${h.label}`} x1={layout.cx} y1={layout.cy} x2={h.x} y2={h.y} stroke="var(--faserf-glass-border)" strokeWidth="1.5" />
                ))}
                {layout.leaves.map((lv, idx) => (
                  <line key={`l-leaf-${idx}`} x1={lv.px} y1={lv.py} x2={lv.x} y2={lv.y} stroke={lv.color} strokeOpacity="0.45" strokeWidth="1" />
                ))}
                <circle cx={layout.cx} cy={layout.cy} r="22" fill="var(--faserf-accent)" />
                <text x={layout.cx} y={layout.cy + 4} textAnchor="middle" fill="var(--faserf-on-accent)" fontSize="10" fontWeight="700">
                  Memory
                </text>
                {layout.hubs.map((h) => (
                  <g key={`hub-${h.label}`}>
                    <circle cx={h.x} cy={h.y} r="16" fill={h.color} fillOpacity="0.22" stroke={h.color} strokeWidth="1.5" />
                    <text x={h.x} y={h.y + 3} textAnchor="middle" fill="currentColor" fontSize="9" className="text-text">
                      {h.label.slice(0, 10)} ({h.count})
                    </text>
                  </g>
                ))}
                {layout.leaves.map((lv, idx) => {
                  const isSel = selected?.name === lv.fact.name;
                  return (
                    <g
                      key={`leaf-${lv.fact.name}-${idx}`}
                      className="cursor-pointer focus:outline-none focus-visible:ring-2"
                      role="button"
                      tabIndex={0}
                      aria-label={`${lv.fact.name}${lv.fact.label ? ` (${lv.fact.label})` : ""}`}
                      aria-pressed={isSel}
                      onClick={() => setSelected(lv.fact)}
                      onKeyDown={(e) => {
                        if (e.key === "Enter" || e.key === " ") {
                          e.preventDefault();
                          setSelected(lv.fact);
                        }
                      }}
                    >
                      <circle cx={lv.x} cy={lv.y} r={isSel ? 9 : 6} fill={lv.color} stroke={isSel ? "var(--faserf-text)" : "none"} strokeWidth="2" />
                      <title>{`${lv.fact.name}${lv.fact.summary ? `: ${lv.fact.summary}` : ""}`}</title>
                    </g>
                  );
                })}
              </svg>
            )}
          </div>
          <aside className="space-y-3 rounded-2xl border border-border bg-surface/60 p-3">
            <h3 className="text-xs font-semibold text-text">Selected Node</h3>
            {selected ? (
              <div className="space-y-2 text-xs">
                <div className="font-semibold text-text">{selected.name}</div>
                <span className="inline-block rounded-full bg-surface px-2 py-0.5 text-[10px] uppercase text-text-muted">
                  {selected.label || "Fact"}
                </span>
                {selected.summary && <p className="text-text-muted">{selected.summary}</p>}
                <div className="text-[11px] text-text-muted">Source: {selected.source || "graph"}</div>
                <button
                  type="button"
                  onClick={() => void deleteFact(selected.name)}
                  className="inline-flex items-center gap-1 rounded-lg border border-err/40 bg-err-soft px-2.5 py-1 text-[11px] text-err"
                >
                  <Trash2 className="h-3 w-3" aria-hidden="true" /> Forget
                </button>
              </div>
            ) : (
              <p className="text-xs text-text-muted">Click any node in the graph to inspect or remove it.</p>
            )}
          </aside>
        </div>
      ) : (
        <div className="space-y-2">
          {graphFacts.length === 0 ? (
            <p className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">No graph facts found.</p>
          ) : (
            graphFacts.map((f, i) => (
              <div key={`${f.name}-${i}`} className="flex flex-wrap items-start justify-between gap-2 rounded-2xl border border-border bg-surface/60 p-3">
                <div className="min-w-0 flex-1">
                  <div className="text-xs font-semibold text-text">
                    {f.name} <span className="ml-1 rounded bg-surface px-1.5 py-0.5 text-[10px] uppercase text-text-muted">{f.label || "Fact"}</span>
                  </div>
                  {f.summary && <p className="mt-1 text-xs text-text-muted">{f.summary}</p>}
                </div>
                <button
                  type="button"
                  onClick={() => void deleteFact(f.name)}
                  aria-label={`Delete ${f.name}`}
                  className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-text-muted hover:text-err"
                >
                  <Trash2 className="h-3 w-3" aria-hidden="true" />
                </button>
              </div>
            ))
          )}
        </div>
      )}

      <form onSubmit={(e) => void addFact(e)} className="grid gap-2 rounded-2xl border border-border bg-surface/50 p-3 sm:grid-cols-[120px_180px_1fr_auto]">
        <input value={newLabel} onChange={(e) => setNewLabel(e.target.value)} placeholder="Label" className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text" />
        <input value={newName} onChange={(e) => setNewName(e.target.value)} placeholder="Entity name…" className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text" />
        <input value={newSummary} onChange={(e) => setNewSummary(e.target.value)} placeholder="Fact summary…" className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text" />
        <button type="submit" className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-on-accent">
          <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Save
        </button>
      </form>

      <section className="space-y-2 rounded-2xl border border-border bg-surface/50 p-3">
        <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
          <BookOpen className="h-3.5 w-3.5 text-accent" aria-hidden="true" /> Core MEMORY.md Facts
        </h3>
        {coreFacts.length === 0 ? (
          <p className="text-xs text-text-muted">No core memory bullets found.</p>
        ) : (
          <ul className="space-y-1 text-xs text-text-muted">
            {coreFacts.map((c, idx) => (
              <li key={idx} className="rounded-lg bg-surface/60 px-2.5 py-1.5">• {c.text}</li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
