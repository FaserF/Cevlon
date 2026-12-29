import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Cast, CheckCircle2, Loader2, ShieldCheck, Tv, X } from "lucide-react";
import { apiFetch } from "../lib/api";

interface TvPairInfo {
  user_code: string;
  status: string;
  default_mode: "cast_only" | "full_tv";
  operating_mode: "cast_only" | "full_tv";
  had_local_remote: boolean;
  device_name: string;
  expires_in: number;
  synced_providers: string[];
}

const PROVIDER_LABELS: Record<string, string> = {
  home_assistant: "Home Assistant",
  jellyfin: "Jellyfin",
  emby: "Emby",
  seerr: "Seerr",
  spotify: "Spotify",
  youtube: "YouTube",
  youtube_music: "YouTube Music",
  mqtt: "MQTT",
};

interface TvPairApprovalModalProps {
  token: string;
  onClose: () => void;
}

export function TvPairApprovalModal({ token, onClose }: TvPairApprovalModalProps) {
  const [loading, setLoading] = useState(true);
  const [info, setInfo] = useState<TvPairInfo | null>(null);
  const [mode, setMode] = useState<"cast_only" | "full_tv">("cast_only");
  const [syncAccounts, setSyncAccounts] = useState(true);
  const [deviceName, setDeviceName] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);
    apiFetch(`/api/v1/auth/tv/pair/info?token=${encodeURIComponent(token)}`, { credentials: "include" })
      .then(async (res) => {
        if (!res.ok) {
          if (res.status === 401) throw new Error("Please sign in first to approve this TV.");
          throw new Error("Pairing code is invalid or expired.");
        }
        return (await res.json()) as TvPairInfo;
      })
      .then((data) => {
        if (!active) return;
        setInfo(data);
        setMode(data.default_mode === "full_tv" ? "full_tv" : "cast_only");
        setDeviceName(data.device_name || "Cevlon TV");
      })
      .catch((err: Error) => {
        if (active) setError(err.message);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [token]);

  async function handleApprove() {
    setSubmitting(true);
    setError(null);
    try {
      const res = await apiFetch("/api/v1/auth/tv/pair/approve", {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          token,
          operating_mode: mode,
          device_name: deviceName.trim(),
          sync_accounts: syncAccounts,
        }),
      });
      if (!res.ok) {
        const msg = (await res.json().catch(() => ({})))?.detail || "Approval failed";
        throw new Error(String(msg));
      }
      setDone(true);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Approval failed");
    } finally {
      setSubmitting(false);
    }
  }

  return createPortal(
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm">
      <div className="w-full max-w-md rounded-3xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-1)] p-6 text-[var(--faserf-text)] shadow-2xl">
        <div className="mb-4 flex items-start justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <ShieldCheck className="h-6 w-6 text-[var(--faserf-accent)]" aria-hidden="true" />
            <div>
              <h2 className="text-lg font-semibold">Set up Cevlon TV</h2>
              {info?.user_code && <p className="font-mono text-xs text-[var(--faserf-text-muted)]">Code: {info.user_code}</p>}
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="grid h-8 w-8 place-items-center rounded-full hover:bg-[var(--faserf-surface-3)]"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        {loading && (
          <div className="flex items-center gap-2 py-8 text-sm text-[var(--faserf-text-muted)]">
            <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />{/* @allow-linear-spin */} Checking TV pairing session…
          </div>
        )}

        {!loading && error && (
          <div className="mb-4 rounded-xl border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-200">{error}</div>
        )}

        {!loading && done && (
          <div className="space-y-3 py-4 text-center">
            <CheckCircle2 className="mx-auto h-12 w-12 text-emerald-400" aria-hidden="true" />
            <p className="text-base font-medium">TV paired &amp; configured!</p>
            <p className="text-xs text-[var(--faserf-text-muted)]">
              {mode === "cast_only"
                ? "Starting in Cast-Only Ambient mode. You can switch anytime in Settings."
                : "Starting in Full TV Launcher mode."}
            </p>
            <button
              type="button"
              onClick={onClose}
              className="mt-2 rounded-full bg-[var(--faserf-accent)] px-6 py-2 text-sm font-medium text-black"
            >
              Done
            </button>
          </div>
        )}

        {!loading && !done && info && (
          <div className="space-y-4">
            <label className="block text-xs text-[var(--faserf-text-muted)]">
              Device name
              <input
                type="text"
                value={deviceName}
                onChange={(e) => setDeviceName(e.target.value)}
                className="mt-1 w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 py-2 text-sm text-[var(--faserf-text)]"
              />
            </label>

            <div className="space-y-2">
              <p className="text-xs font-medium text-[var(--faserf-text-muted)]">
                TV Mode ({info.had_local_remote ? "remote detected → Full TV default" : "zero-touch → Cast-Only default"})
              </p>
              <button
                type="button"
                onClick={() => setMode("cast_only")}
                className={`flex w-full items-start gap-3 rounded-2xl border p-3 text-left transition ${
                  mode === "cast_only"
                    ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)]/15"
                    : "border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]"
                }`}
              >
                <Cast className="mt-0.5 h-5 w-5 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
                <div>
                  <div className="text-sm font-medium">Cast-Only (Chromecast Ambient)</div>
                  <div className="text-xs text-[var(--faserf-text-muted)]">Permanent screensaver with clock &amp; subtle phone hint.</div>
                </div>
              </button>
              <button
                type="button"
                onClick={() => setMode("full_tv")}
                className={`flex w-full items-start gap-3 rounded-2xl border p-3 text-left transition ${
                  mode === "full_tv"
                    ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)]/15"
                    : "border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]"
                }`}
              >
                <Tv className="mt-0.5 h-5 w-5 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
                <div>
                  <div className="text-sm font-medium">Full TV Launcher</div>
                  <div className="text-xs text-[var(--faserf-text-muted)]">Apps, Cinema, Music, Home Assistant &amp; Hermes on screen.</div>
                </div>
              </button>
            </div>

            <label className="flex cursor-pointer items-center gap-2 rounded-xl bg-[var(--faserf-surface-2)] p-3 text-xs">
              <input
                type="checkbox"
                checked={syncAccounts}
                onChange={(e) => setSyncAccounts(e.target.checked)}
                className="h-4 w-4 accent-[var(--faserf-accent)]"
              />
              <span>
                Auto-sync accounts (
                {info.synced_providers.length > 0
                  ? info.synced_providers.map((p) => PROVIDER_LABELS[p] ?? p).join(", ")
                  : "HA / Hub session"}
                )
              </span>
            </label>

            <button
              type="button"
              disabled={submitting}
              onClick={() => void handleApprove()}
              className="flex w-full items-center justify-center gap-2 rounded-full bg-[var(--faserf-accent)] py-2.5 text-sm font-semibold text-black disabled:opacity-50"
            >
              {submitting && <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />}{/* @allow-linear-spin */}
              Approve &amp; Provision TV
            </button>
          </div>
        )}
      </div>
    </div>,
    document.body,
  );
}
