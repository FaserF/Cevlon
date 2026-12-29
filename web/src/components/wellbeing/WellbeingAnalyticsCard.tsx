// SPDX-License-Identifier: GPL-3.0-only
import { Download, RotateCcw } from "lucide-react";
import { useWellbeing } from "./WellbeingContext";

/** Local 30-day rolling Screen-Time Overview with per-platform breakdown, bars, export, and reset. */
export function WellbeingAnalyticsCard() {
  const { analytics, snapshot, resetStats } = useWellbeing();
  const today = analytics?.today ?? snapshot?.today_summary;
  const recent = (analytics?.days ?? []).slice(-14);
  const maxDayMin = Math.max(30, ...recent.map((d) => d.total_minutes));

  const exportJson = () => {
    if (!analytics) return;
    const blob = new Blob([JSON.stringify(analytics, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `cevlon-wellbeing-30d-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="space-y-3 rounded-2xl bg-[var(--faserf-surface-3)] p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 className="text-sm font-semibold text-[var(--faserf-text)]">Screen-Time Overview (Local 30d)</h3>
          <p className="text-[11px] text-[var(--faserf-text-muted)]">
            Today: {Math.round(today?.total_minutes ?? 0)}m · 7d: {Math.round(analytics?.total_7d_minutes ?? 0)}m · 30d: {Math.round(analytics?.total_30d_minutes ?? 0)}m · Break rate: {analytics?.break_compliance_pct ?? 100}% · Peak: {analytics?.peak_hour ?? 20}:00
          </p>
        </div>
        <div className="flex gap-2">
          <button
            type="button"
            onClick={exportJson}
            disabled={!analytics}
            className="inline-flex items-center gap-1 rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2.5 py-1 text-[11px] font-medium text-[var(--faserf-text)] disabled:opacity-40"
          >
            <Download className="h-3 w-3" aria-hidden="true" /> Export
          </button>
          <button
            type="button"
            onClick={() => void resetStats()}
            className="inline-flex items-center gap-1 rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2.5 py-1 text-[11px] font-medium text-rose-300"
          >
            <RotateCcw className="h-3 w-3" aria-hidden="true" /> Reset
          </button>
        </div>
      </div>

      <div className="grid grid-cols-2 gap-2 text-xs sm:grid-cols-4">
        {(["phone", "tv", "desktop", "web"] as const).map((plat) => (
          <div key={plat} className="rounded-xl bg-[var(--faserf-surface)] px-3 py-2">
            <div className="text-[10px] uppercase tracking-wide text-[var(--faserf-text-muted)]">{plat}</div>
            <div className="mt-0.5 text-sm font-semibold tabular-nums text-[var(--faserf-text)]">
              {Math.round(today?.by_platform?.[plat] ?? snapshot?.by_platform?.[plat] ?? 0)}m
            </div>
          </div>
        ))}
      </div>

      {recent.length > 0 && (
        <div className="flex h-20 items-end gap-1 pt-1" aria-label="14 day screen time chart">
          {recent.map((day) => {
            const pct = Math.max(6, Math.round((day.total_minutes / maxDayMin) * 100));
            return (
              <div key={day.date} className="flex flex-1 flex-col items-center gap-1" title={`${day.date}: ${Math.round(day.total_minutes)}m`}>
                <div className="w-full rounded-t bg-[var(--faserf-accent)]/75" style={{ height: `${pct}%` }} />
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
