import { useCallback, useEffect, useRef, useState } from "react";
import { Bug, Github, RefreshCw, ScrollText, ShieldCheck } from "lucide-react";
import {
  IssueReporterModal,
  LogViewer,
  type AddonLogEntry,
  type AddonLogLevel,
} from "@faserf/addon-ui";
import { apiFetch } from "../lib/api";
import { cevlonLogger } from "../lib/logger";

interface OpenIssueItem {
  number: number;
  issue_key?: string;
  target?: "github" | "scrum";
  title: string;
  html_url: string;
  labels: string[];
  comments: number;
  fixed_in_version?: string;
  fixed_channel?: string;
  occurrence_count?: number;
}

interface LinkedAccountStatus {
  provider: string;
  username?: string;
  display_name?: string;
  enabled?: boolean;
}

const DEFAULT_REPO = "FaserF/Cevlon";

function toAddonLevel(raw: string): AddonLogLevel {
  const l = raw.toLowerCase();
  if (l === "debug" || l === "warning" || l === "error") return l;
  if (l === "critical") return "error";
  return "info";
}

export function DiagnosticsAndGithubCard() {
  const [entries, setEntries] = useState<AddonLogEntry[]>([]);
  const [paused, setPaused] = useState(false);
  const [issues, setIssues] = useState<OpenIssueItem[]>([]);
  const [issuesError, setIssuesError] = useState("");
  const [loadingIssues, setLoadingIssues] = useState(false);
  const [linked, setLinked] = useState<Record<string, LinkedAccountStatus>>({});
  const [modalOpen, setModalOpen] = useState(false);
  const [deviceCode, setDeviceCode] = useState<{ user_code: string; verification_uri: string; device_code: string } | null>(null);
  const [deviceStatus, setDeviceStatus] = useState("");
  const [target, setTarget] = useState<"github" | "scrum" | "both">("scrum");
  const pollTimerRef = useRef<number | null>(null);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      if (pollTimerRef.current !== null) {
        window.clearTimeout(pollTimerRef.current);
        pollTimerRef.current = null;
      }
    };
  }, []);

  const loadLogs = useCallback(async () => {
    if (paused) return;
    try {
      const res = await apiFetch("/api/logs?limit=120");
      if (!res.ok) return;
      const data = await res.json();
      const raw: Array<Record<string, unknown>> = data.entries ?? data.data?.entries ?? data.logs ?? [];
      setEntries(
        raw.map((e, idx) => ({
          id: `${e.ts ?? idx}-${idx}`,
          timestamp: (e.ts ?? e.iso) as string | number | undefined,
          level: toAddonLevel(String(e.level ?? "info")),
          origin: e.origin === "frontend" ? "frontend" : "backend",
          source: String(e.source ?? e.logger ?? "hub"),
          trace_id: e.trace_id ? String(e.trace_id) : undefined,
          error_type: e.error_type ? String(e.error_type) : undefined,
          message: String(e.message ?? e.msg ?? ""),
        })),
      );
    } catch {
      cevlonLogger.warning("Failed to refresh central logs");
    }
  }, [paused]);

  const loadIssues = useCallback(async (tgt?: "github" | "scrum" | "both") => {
    setLoadingIssues(true);
    setIssuesError("");
    try {
      const eff = tgt ?? target;
      const res = await apiFetch(`/api/issue-reporter/open-issues?limit=15&target=${eff}`);
      const data = await res.json();
      if (data.ok && Array.isArray(data.issues)) {
        setIssues(data.issues);
      } else {
        setIssuesError(String(data.error ?? "Unable to load issues"));
      }
    } catch {
      setIssuesError("Network error while loading issues");
    } finally {
      setLoadingIssues(false);
    }
  }, [target]);

  const switchTarget = async (next: "github" | "scrum" | "both") => {
    setTarget(next);
    try {
      await apiFetch("/api/issue-reporter/config", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ target: next }),
      });
    } catch {
      cevlonLogger.warning("Failed to persist issue reporter target");
    }
    void loadIssues(next);
  };

  const loadAccounts = useCallback(async () => {
    try {
      const res = await apiFetch("/api/v1/accounts/sync");
      if (!res.ok) return;
      const data = await res.json();
      if (data.accounts && typeof data.accounts === "object") {
        setLinked(data.accounts);
      }
    } catch {
      cevlonLogger.debug("Central account sync unavailable");
    }
  }, []);

  useEffect(() => {
    void loadLogs();
    void loadIssues();
    void loadAccounts();
  }, [loadAccounts, loadIssues, loadLogs]);

  const handleStartDeviceLogin = async () => {
    setDeviceStatus("Starting GitHub Device Login…");
    try {
      const res = await apiFetch("/api/v1/accounts/sync/github/device/start", { method: "POST" });
      const data = await res.json();
      if (!data.ok || !data.device_code) {
        setDeviceStatus(String(data.error ?? "Failed to start Device Login"));
        return;
      }
      setDeviceCode({
        user_code: String(data.user_code),
        verification_uri: String(data.verification_uri),
        device_code: String(data.device_code),
      });
      setDeviceStatus(`Open ${data.verification_uri} and enter ${data.user_code}`);
      window.open(String(data.verification_uri), "_blank", "noopener,noreferrer");
      const intervalMs = Math.max(5, Number(data.interval ?? 5)) * 1000;
      const deadline = Date.now() + Number(data.expires_in ?? 900) * 1000;
      if (pollTimerRef.current !== null) {
        window.clearTimeout(pollTimerRef.current);
        pollTimerRef.current = null;
      }
      const poll = async () => {
        if (!mountedRef.current) return;
        if (Date.now() > deadline) {
          setDeviceStatus("Device Login expired");
          return;
        }
        try {
          const pr = await apiFetch("/api/v1/accounts/sync/github/device/poll", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ device_code: data.device_code, device_id: "web_pwa" }),
          });
          const pd = await pr.json();
          if (!mountedRef.current) return;
          if (pd.ok && pd.status === "authorized") {
            setDeviceCode(null);
            setDeviceStatus("GitHub linked to HA SSO account.");
            void loadAccounts();
            return;
          }
          if (pd.status === "authorization_pending" || pd.status === "slow_down") {
            pollTimerRef.current = window.setTimeout(poll, pd.status === "slow_down" ? intervalMs + 5000 : intervalMs);
          } else {
            setDeviceStatus(String(pd.error ?? pd.status ?? "Device Login cancelled"));
          }
        } catch {
          if (mountedRef.current) setDeviceStatus("Network error polling GitHub Device Login");
        }
      };
      pollTimerRef.current = window.setTimeout(poll, intervalMs);
    } catch {
      setDeviceStatus("Network error starting GitHub Device Login");
    }
  };

  const providers = ["github", "spotify", "youtube_music", "youtube"] as const;

  return (
    <div className="space-y-4">
      <section className="space-y-3 rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="flex items-center gap-2 text-sm font-semibold text-text">
            <ShieldCheck className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Linked Accounts (HA SSO)
          </h3>
          <button
            type="button"
            onClick={() => void handleStartDeviceLogin()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-accent-hover"
          >
            <Github className="h-3.5 w-3.5" aria-hidden="true" />
            GitHub Device Login
          </button>
        </div>
        {deviceCode && (
          <div className="rounded-xl border border-border bg-bg/60 p-3 text-xs">
            <div className="font-mono text-base font-bold text-accent-text">{deviceCode.user_code}</div>
            <div className="text-text-muted">{deviceCode.verification_uri}</div>
          </div>
        )}
        {deviceStatus && <p className="text-xs text-text-muted">{deviceStatus}</p>}
        <div className="grid gap-2 sm:grid-cols-3">
          {providers.map((p) => {
            const acc = linked[p];
            const isConnected = Boolean(acc && acc.enabled !== false);
            return (
              <div key={p} className="rounded-xl bg-[var(--faserf-surface-3)] px-3 py-2 text-xs">
                <div className="font-semibold capitalize text-text">{p}</div>
                <div className={isConnected ? "text-ok" : "text-text-muted"}>
                  {isConnected ? acc?.display_name || acc?.username || "Connected" : "Not linked"}
                </div>
              </div>
            );
          })}
        </div>
      </section>

      <section className="space-y-3 rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="flex items-center gap-2 text-sm font-semibold text-text">
            <Bug className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Issues ({issues.length})
          </h3>
          <div className="flex flex-wrap gap-1.5">
            {(["scrum", "github", "both"] as const).map((t) => (
              <button
                key={t}
                type="button"
                onClick={() => void switchTarget(t)}
                className={`rounded-lg border px-2.5 py-1 text-[11px] font-semibold ${
                  target === t
                    ? "border-accent bg-accent text-on-accent"
                    : "border-border bg-bg/60 text-text-muted hover:text-text"
                }`}
              >
                {t === "scrum" ? "Internal Scrum" : t === "github" ? "GitHub" : "Both"}
              </button>
            ))}
            <button
              type="button"
              onClick={() => void loadIssues()}
              disabled={loadingIssues}
              className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${loadingIssues ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
              Refresh
            </button>
            <button
              type="button"
              onClick={() => setModalOpen(true)}
              className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent"
            >
              Report Issue
            </button>
          </div>
        </div>
        {issuesError && <p className="text-xs text-bad">{issuesError}</p>}
        <div className="space-y-1.5">
          {issues.slice(0, 8).map((item) => {
            const isScrum = item.target === "scrum" || Boolean(item.issue_key);
            const badge = isScrum ? item.issue_key : `#${item.number}`;
            const href = isScrum && item.issue_key ? `#/scrum/${item.issue_key}` : item.html_url;
            return (
              <a
                key={`${item.target || "gh"}-${badge}-${item.title}`}
                href={href}
                target={isScrum ? undefined : "_blank"}
                rel={isScrum ? undefined : "noreferrer"}
                className="flex items-center justify-between gap-2 rounded-xl bg-[var(--faserf-surface-3)] px-3 py-2 text-xs hover:bg-surface-2"
              >
                <span className="flex min-w-0 items-center gap-2">
                  <span className={`shrink-0 rounded px-1.5 py-0.5 font-mono text-[10px] font-bold ${isScrum ? "bg-accent-soft text-accent-text" : "bg-bg text-text-muted"}`}>
                    {badge}
                  </span>
                  <span className="truncate font-medium text-text">{item.title}</span>
                  {item.fixed_in_version && (
                    <span className="shrink-0 rounded-full border border-ok/40 bg-ok/10 px-1.5 py-0.5 text-[9px] font-mono text-ok">
                      fixed:{item.fixed_channel}
                    </span>
                  )}
                </span>
                <span className="ml-2 shrink-0 text-text-muted">{item.comments} c</span>
              </a>
            );
          })}
        </div>
      </section>

      <section className="space-y-2 rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-sm font-semibold text-text">
            <ScrollText className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Unified Logs
          </h3>
          <button
            type="button"
            onClick={() => void loadLogs()}
            className="rounded-lg border border-border px-2.5 py-1 text-xs text-text-muted hover:text-text"
          >
            Refresh
          </button>
        </div>
        <LogViewer
          entries={entries}
          title="Cevlon Unified Logs"
          paused={paused}
          onTogglePause={() => setPaused((v) => !v)}
          downloadFileName="cevlon-logs.jsonl"
        />
      </section>

      <IssueReporterModal
        open={modalOpen}
        onClose={() => setModalOpen(false)}
        githubRepo={DEFAULT_REPO}
        diagnostics={entries
          .slice(-20)
          .map((e) => `[${e.level}] ${e.source}: ${e.message}`)
          .join("\n")}
      />
    </div>
  );
}
