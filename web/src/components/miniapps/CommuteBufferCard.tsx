import { useCallback, useEffect, useState } from "react";
import { RefreshCw, TrainFront, CloudRain, Clock } from "lucide-react";
import { apiJson } from "../../lib/api";
import { hasSessionAuth } from "../../lib/sessionAuth";

interface CommuteBufferData {
  line?: string;
  stop_name?: string;
  delay_minutes: number;
  rain_probability_pct: number;
  early_buffer_minutes: number;
  leave_now: boolean;
  recommended_departure?: string;
  advisory_text?: string;
}

export function CommuteBufferCard() {
  const [data, setData] = useState<CommuteBufferData | null>(null);
  const [loading, setLoading] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      if (!(await hasSessionAuth())) {
        setData(null);
        return;
      }
      const res = await apiJson<CommuteBufferData>("/api/v1/transit/commute-buffer");
      setData(res);
    } catch {
      setData(null);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  if (!data) {
    return (
      <section aria-label="Commute Buffer" className="rounded-2xl border border-border bg-surface/60 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2">
            <TrainFront className="h-4 w-4 shrink-0 text-accent" aria-hidden="true" />
            <h2 className="truncate text-sm font-semibold text-text">Commute Buffer</h2>
          </div>
          <button
            type="button"
            onClick={() => void load()}
            disabled={loading}
            aria-label="Refresh commute buffer"
            className="rounded-lg border border-border bg-surface p-1.5 text-text-muted hover:text-text disabled:opacity-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          </button>
        </div>
        <p className="mt-2 text-xs text-text-muted">No live commute data available right now.</p>
      </section>
    );
  }

  const leaveNow = Boolean(data.leave_now);

  return (
    <section
      aria-label="Commute Buffer"
      className={`rounded-2xl border p-4 transition ${
        leaveNow
          ? "border-amber-500/50 bg-amber-500/10"
          : "border-border bg-surface/60"
      }`}
    >
      <div className="flex items-start justify-between gap-3">
        <div className="flex items-center gap-2">
          <TrainFront className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-sm font-semibold text-text">Commute Buffer</h2>
          <span
            className={`rounded-full px-2 py-0.5 text-[11px] font-medium ${
              leaveNow ? "bg-amber-500/20 text-amber-200" : "bg-surface text-text-muted"
            }`}
          >
            {leaveNow ? "LEAVE NOW" : "On Schedule"}
          </span>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          aria-label="Refresh commute buffer"
          className="rounded-lg border border-border bg-surface p-1.5 text-text-muted hover:text-text focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent disabled:opacity-50"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
        </button>
      </div>

      <div className="mt-3 space-y-2">
        <p className="text-xs text-text-muted">{data.advisory_text || "Monitoring delays and weather."}</p>
        <div className="grid grid-cols-1 gap-2 text-xs sm:grid-cols-3">
          <div className="rounded-xl bg-surface/80 p-2">
            <div className="flex items-center gap-1 text-text-muted">
              <Clock className="h-3 w-3" aria-hidden="true" /> Delay
            </div>
            <div className="mt-0.5 font-semibold text-text">{data.delay_minutes} min</div>
          </div>
          <div className="rounded-xl bg-surface/80 p-2">
            <div className="flex items-center gap-1 text-text-muted">
              <CloudRain className="h-3 w-3" aria-hidden="true" /> Rain
            </div>
            <div className="mt-0.5 font-semibold text-text">{data.rain_probability_pct}%</div>
          </div>
          <div className="rounded-xl bg-surface/80 p-2">
            <div className="text-text-muted">Buffer</div>
            <div className="mt-0.5 font-semibold text-text">+{data.early_buffer_minutes} min</div>
          </div>
        </div>
      </div>
    </section>
  );
}
