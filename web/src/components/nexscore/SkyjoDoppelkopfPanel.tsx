// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { RotateCcw } from "lucide-react";
import type { NexScorePlayer } from "../../lib/nexscore/types";

export interface SkyjoDoppelkopfPanelProps {
  active: "skyjo" | "doppelkopf";
  roster: NexScorePlayer[];
  totals: Record<string, number>;
  onTotalsChange: (next: Record<string, number>) => void;
}

/** Lightweight Skyjo & Doppelkopf scoreboards synced to NexScore totals. */
export function SkyjoDoppelkopfPanel({ active, roster, totals, onTotalsChange }: SkyjoDoppelkopfPanelProps) {
  const [rawScores, setRawScores] = useState<Record<string, number>>(() =>
    Object.fromEntries(roster.map((p) => [p.id, 0])),
  );
  const [enderId, setEnderId] = useState<string>("");
  const [reIds, setReIds] = useState<string[]>(() => roster.slice(0, 2).map((p) => p.id));
  const [reWon, setReWon] = useState(true);
  const [baseValue, setBaseValue] = useState(1);
  const [ansagen, setAnsagen] = useState(0);
  const [sonderRe, setSonderRe] = useState(0);
  const [sonderKo, setSonderKo] = useState(0);
  const [bock, setBock] = useState(false);
  const [rounds, setRounds] = useState<Array<{ label: string; deltas: Record<string, number> }>>([]);

  const addSkyjoRound = () => {
    const scores = Object.fromEntries(roster.map((p) => [p.id, Number(rawScores[p.id] ?? 0)]));
    if (enderId && enderId in scores) {
      const es = scores[enderId];
      const strictlyLowest = roster.every((p) => p.id === enderId || es < (scores[p.id] ?? 0));
      if (es > 0 && !strictlyLowest) scores[enderId] = es * 2;
    }
    const next = { ...totals };
    roster.forEach((p) => { next[p.id] = (next[p.id] ?? 0) + (scores[p.id] ?? 0); });
    onTotalsChange(next);
    setRounds((r) => [{ label: enderId ? `R${r.length + 1} (Ender)` : `R${r.length + 1}`, deltas: scores }, ...r].slice(0, 10));
    setRawScores(Object.fromEntries(roster.map((p) => [p.id, 0])));
  };

  const addDokoRound = () => {
    const four = roster.slice(0, 4);
    if (four.length < 2) return;
    const mult = bock ? 2 : 1;
    const core = (baseValue + ansagen + (reWon ? sonderRe - sonderKo : sonderKo - sonderRe)) * mult;
    const isSolo = reIds.length === 1;
    const signed = reWon ? core : -core;
    const deltas: Record<string, number> = {};
    four.forEach((p) => {
      deltas[p.id] = isSolo ? (reIds.includes(p.id) ? signed * 3 : -signed) : (reIds.includes(p.id) ? signed : -signed);
    });
    const next = { ...totals };
    Object.entries(deltas).forEach(([id, d]) => { next[id] = (next[id] ?? 0) + d; });
    onTotalsChange(next);
    setRounds((r) => [{ label: `R${r.length + 1} (${isSolo ? "Solo" : "Normal"}${bock ? " · Bock" : ""})`, deltas }, ...r].slice(0, 10));
  };

  return (
    <div className="space-y-3 text-xs">
      {active === "skyjo" ? (
        <div className="space-y-2.5 rounded-xl border border-border bg-bg/50 p-3">
          <div className="font-semibold text-text">Skyjo Round Entry (Lowest wins · Ender ×2 penalty if not strictly lowest)</div>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
            {roster.map((p) => (
              <label key={p.id} className="space-y-1 rounded-lg border border-border bg-surface/60 p-2">
                <span className="block truncate font-medium text-text">{p.name} ({totals[p.id] ?? 0})</span>
                <input
                  type="number"
                  value={rawScores[p.id] ?? 0}
                  onChange={(e) => setRawScores((prev) => ({ ...prev, [p.id]: Number(e.target.value) }))}
                  className="w-full rounded border border-border bg-bg px-2 py-1 text-text"
                />
              </label>
            ))}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <select aria-label="Round ender" value={enderId} onChange={(e) => setEnderId(e.target.value)} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
              <option value="">No round ender</option>
              {roster.map((p) => <option key={p.id} value={p.id}>{p.name} ended round</option>)}
            </select>
            <button type="button" onClick={addSkyjoRound} className="rounded-lg bg-accent px-3 py-1 font-semibold text-on-accent hover:bg-accent-hover">Add Round</button>
          </div>
        </div>
      ) : (
        <div className="space-y-2.5 rounded-xl border border-border bg-bg/50 p-3">
          <div className="font-semibold text-text">Doppelkopf Round (Zero-sum Re vs. Kontra)</div>
          <div className="flex flex-wrap gap-1.5">
            {roster.slice(0, 4).map((p) => {
              const isRe = reIds.includes(p.id);
              return (
                <button
                  key={p.id}
                  type="button"
                  onClick={() => setReIds((prev) => (prev.includes(p.id) ? prev.filter((x) => x !== p.id) : [...prev, p.id].slice(-2)))}
                  className={`rounded-lg px-2.5 py-1 font-medium ${isRe ? "bg-accent-soft text-accent-text ring-1 ring-accent/40" : "border border-border bg-surface text-text-muted"}`}
                >
                  {p.name}: {isRe ? "Re" : "Kontra"} ({totals[p.id] ?? 0})
                </button>
              );
            })}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <label className="flex items-center gap-1">Base <input type="number" min={1} max={10} value={baseValue} onChange={(e) => setBaseValue(Number(e.target.value))} className="w-12 rounded border border-border bg-bg px-1.5 py-0.5 text-text" /></label>
            <label className="flex items-center gap-1">Ansagen <input type="number" min={0} max={10} value={ansagen} onChange={(e) => setAnsagen(Number(e.target.value))} className="w-12 rounded border border-border bg-bg px-1.5 py-0.5 text-text" /></label>
            <label className="flex items-center gap-1">Sonder Re <input type="number" min={0} max={10} value={sonderRe} onChange={(e) => setSonderRe(Number(e.target.value))} className="w-12 rounded border border-border bg-bg px-1.5 py-0.5 text-text" /></label>
            <label className="flex items-center gap-1">Sonder Ko <input type="number" min={0} max={10} value={sonderKo} onChange={(e) => setSonderKo(Number(e.target.value))} className="w-12 rounded border border-border bg-bg px-1.5 py-0.5 text-text" /></label>
            <label className="flex items-center gap-1"><input type="checkbox" checked={reWon} onChange={(e) => setReWon(e.target.checked)} /> Re won</label>
            <label className="flex items-center gap-1"><input type="checkbox" checked={bock} onChange={(e) => setBock(e.target.checked)} /> Bock (×2)</label>
            <button type="button" onClick={addDokoRound} className="rounded-lg bg-accent px-3 py-1 font-semibold text-on-accent hover:bg-accent-hover">Record Round</button>
          </div>
        </div>
      )}
      {rounds.length > 0 && (
        <div className="space-y-1 rounded-xl border border-border bg-surface/40 p-2.5">
          <div className="flex items-center justify-between text-[11px] font-semibold text-text-muted">
            <span>Recent Rounds</span>
            <button type="button" onClick={() => { setRounds([]); onTotalsChange(Object.fromEntries(roster.map((p) => [p.id, 0]))); }} className="inline-flex items-center gap-1 hover:text-text">
              <RotateCcw className="h-3 w-3" aria-hidden="true" /> Reset
            </button>
          </div>
          {rounds.map((r, i) => (
            <div key={i} className="flex flex-wrap gap-2 text-[11px] text-text-muted">
              <span className="font-semibold text-text">{r.label}:</span>
              {Object.entries(r.deltas).map(([pid, d]) => (
                <span key={pid}>{roster.find((p) => p.id === pid)?.name ?? pid} {d >= 0 ? `+${d}` : d}</span>
              ))}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
