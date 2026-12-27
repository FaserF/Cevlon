import { useCallback, useEffect, useState } from "react";
import { RefreshCw, Play, Server, Clock } from "lucide-react";
import { apiJson } from "../../lib/api";

interface FleetService {
  id: string;
  name?: string;
  group?: string;
  status?: string;
  detail?: string;
}

interface CronJob {
  id: string;
  name?: string;
  schedule?: string;
  last_status?: string;
}

export function MonitorFleetPanel() {
  const [services, setServices] = useState<FleetService[]>([]);
  const [crons, setCrons] = useState<CronJob[]>([]);
  const [running, setRunning] = useState(0);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [notice, setNotice] = useState("");

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [fleet, cronRes] = await Promise.all([
        apiJson<{ services?: FleetService[]; containers_running?: number; containers_total?: number }>("/api/v1/fleet/status"),
        apiJson<{ jobs?: CronJob[] }>("/api/v1/cron/jobs").catch(() => ({ jobs: [] })),
      ]);
      setServices(Array.isArray(fleet.services) ? fleet.services : []);
      setRunning(fleet.containers_running ?? 0);
      setTotal(fleet.containers_total ?? 0);
      setCrons(Array.isArray(cronRes.jobs) ? cronRes.jobs : []);
      setNotice("");
    } catch {
      setNotice("Fleet status unavailable.");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const actService = async (id: string, action: string) => {
    try {
      await apiJson(`/api/v1/fleet/services/${encodeURIComponent(id)}/${action}`, { method: "POST" });
      setNotice(`${action} requested for ${id}.`);
    } catch {
      setNotice(`Failed to ${action} ${id}.`);
    }
  };

  const runCron = async (id: string) => {
    try {
      await apiJson(`/api/v1/cron/jobs/${encodeURIComponent(id)}/run`, { method: "POST" });
      setNotice(`Triggered cron job ${id}.`);
    } catch {
      setNotice(`Failed to trigger ${id}.`);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Server className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-base font-semibold text-text">Fleet Monitor &amp; Cron</h2>
          <span className="rounded-full bg-surface px-2 py-0.5 text-xs text-text-muted">
            {running}/{total} containers
          </span>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
        </button>
      </div>

      {notice && <p className="text-xs text-text-muted">{notice}</p>}

      {services.length === 0 ? (
        <div className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">
          No active fleet services reported yet.
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {services.map((svc) => (
            <div key={svc.id} className="rounded-2xl border border-border bg-surface/60 p-4">
              <div className="flex items-center justify-between gap-2">
                <div className="text-sm font-semibold text-text">{svc.name || svc.id}</div>
                <span className="rounded-full bg-surface px-2 py-0.5 text-[11px] text-text-muted">
                  {svc.status || "ok"}
                </span>
              </div>
              {svc.detail && <p className="mt-1 text-xs text-text-muted">{svc.detail}</p>}
              <div className="mt-3 flex gap-2">
                <button
                  type="button"
                  onClick={() => void actService(svc.id, "restart")}
                  className="rounded-lg border border-border bg-surface px-2.5 py-1 text-xs text-text hover:border-accent/40 focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
                >
                  Restart
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {crons.length > 0 && (
        <div className="space-y-2">
          <h3 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Clock className="h-4 w-4 text-accent" aria-hidden="true" /> Scheduled Jobs
          </h3>
          <div className="space-y-2">
            {crons.map((job) => (
              <div key={job.id} className="flex items-center justify-between gap-3 rounded-xl border border-border bg-surface/50 px-3 py-2">
                <div>
                  <div className="text-xs font-medium text-text">{job.name || job.id}</div>
                  <div className="text-[11px] text-text-muted">{job.schedule || "manual"}</div>
                </div>
                <button
                  type="button"
                  onClick={() => void runCron(job.id)}
                  className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface px-2.5 py-1 text-xs text-text focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
                >
                  <Play className="h-3 w-3" aria-hidden="true" /> Run
                </button>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
