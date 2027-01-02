import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Download, Sparkles, X } from "lucide-react";
import {
  fetchAggregatedChangelog,
  saveUpdateSettings,
  type AggregatedChangelogResponse,
  type ManagedUpdateItem,
} from "../lib/ecosystemApi";
import { UpdateChangelogSheet } from "./UpdateChangelogSheet";
import { hasSessionAuth } from "../lib/sessionAuth";
import { buildWsUrl } from "../lib/handoffBusHelpers";
import { useDialogA11y } from "../lib/useDialogA11y";

interface UpdateNotificationBannerProps {
  currentVersion?: string;
  isMediaPlaying?: boolean;
  onOpenUpdates: () => void;
}

const LAST_SEEN_KEY = "shl_last_seen_version";

export function UpdateNotificationBanner({
  currentVersion,
  isMediaPlaying = false,
  onOpenUpdates,
}: UpdateNotificationBannerProps) {
  const [available, setAvailable] = useState<ManagedUpdateItem | null>(null);
  const [channel, setChannel] = useState<string>("stable");
  const [dismissed, setDismissed] = useState(false);
  const [showNotes, setShowNotes] = useState(false);
  const [changelog, setChangelog] = useState<AggregatedChangelogResponse | null>(null);
  const [whatsNewVersion, setWhatsNewVersion] = useState<string | null>(null);
  const whatsNewRef = useDialogA11y({ open: Boolean(whatsNewVersion), onClose: () => setWhatsNewVersion(null) });

  useEffect(() => {
    if (!currentVersion) return;
    try {
      const prev = window.localStorage.getItem(LAST_SEEN_KEY);
      if (prev && prev !== currentVersion) {
        setWhatsNewVersion(currentVersion);
        void fetchAggregatedChangelog(prev, currentVersion, channel)
          .then(setChangelog)
          .catch(() => setChangelog(null));
      }
      window.localStorage.setItem(LAST_SEEN_KEY, currentVersion);
    } catch {
      // Ignore storage access errors in private browsing contexts.
    }
  }, [currentVersion, channel]);

  useEffect(() => {
    const win = window as {
      FaserfDemo?: unknown;
      __FASERF_DEMO_CONFIG__?: unknown;
      __FASERF_DEMO_RUNTIME_LOADED__?: boolean;
    };
    if (win.FaserfDemo || win.__FASERF_DEMO_CONFIG__ || win.__FASERF_DEMO_RUNTIME_LOADED__) return;
    let ws: WebSocket | null = null;
    let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
    let backoffResetTimer: ReturnType<typeof setTimeout> | null = null;
    let backoffMs = 3000;
    let failedAttempts = 0;
    const maxFailedAttempts = 4;
    let cancelled = false;
    const connect = () => {
      if (cancelled || typeof WebSocket === "undefined") return;
      const wsUrl = buildWsUrl("/api/ws/updates");
      if (!wsUrl) return;
      try {
        const sock = new WebSocket(wsUrl);
        ws = sock;
        sock.onopen = () => {
          if (ws !== sock) return;
          if (backoffResetTimer) clearTimeout(backoffResetTimer);
          backoffResetTimer = setTimeout(() => { backoffMs = 3000; failedAttempts = 0; }, 5000);
        };
        sock.onmessage = (ev) => {
          try {
            const msg = JSON.parse(String(ev.data)) as {
              type?: string;
              item?: ManagedUpdateItem;
              items?: ManagedUpdateItem[];
              channel?: string;
            };
            if (msg.channel) setChannel(msg.channel);
            if (msg.type === "update_available" && msg.item?.has_update) {
              setAvailable(msg.item);
              setDismissed(false);
            } else if (msg.type === "snapshot" && Array.isArray(msg.items)) {
              const hit = msg.items.find((i) => i.has_update && i.provider_id === "update-source-launcher-ota");
              if (hit) setAvailable(hit);
            }
          } catch {
            // Ignore malformed WS payloads.
          }
        };
        sock.onerror = () => { if (ws === sock) { try { sock.close(); } catch { /* ignore */ } } };
        sock.onclose = (ev) => {
          if (ws !== sock) return;
          ws = null;
          if (backoffResetTimer) { clearTimeout(backoffResetTimer); backoffResetTimer = null; }
          const code = ev?.code;
          failedAttempts += 1;
          if (cancelled || code === 1008 || code === 4401 || code === 4403 || failedAttempts >= maxFailedAttempts) return;
          if (reconnectTimer) clearTimeout(reconnectTimer);
          reconnectTimer = setTimeout(() => {
            void hasSessionAuth().then((authed) => { if (!cancelled && authed) connect(); }).catch(() => undefined);
          }, backoffMs);
          backoffMs = Math.min(backoffMs * 2, 30_000);
        };
      } catch {
        // Ignore WS connection errors in isolated environments.
      }
    };
    void hasSessionAuth().then((authed) => { if (!cancelled && authed) connect(); }).catch(() => undefined);
    return () => {
      cancelled = true;
      if (reconnectTimer) clearTimeout(reconnectTimer);
      if (backoffResetTimer) clearTimeout(backoffResetTimer);
      try { ws?.close(); } catch { /* ignore */ }
    };
  }, []);

  const handleSnooze = async () => {
    setDismissed(true);
    await saveUpdateSettings({ snoozed_until: Date.now() + 24 * 3_600_000 }).catch(() => undefined);
  };

  const handleSkip = async () => {
    if (!available?.latest_version) return;
    setDismissed(true);
    await saveUpdateSettings({ skipped_version: available.latest_version }).catch(() => undefined);
  };

  const handleToggleChangelog = () => {
    const next = !showNotes;
    setShowNotes(next);
    if (next && !changelog && available?.installed_version) {
      void fetchAggregatedChangelog(available.installed_version, available.latest_version, channel)
        .then(setChangelog)
        .catch(() => undefined);
    }
  };

  return (
    <>
      {available && !dismissed && !isMediaPlaying && (
        <div
          role="status"
          aria-live="polite"
          className="fixed right-4 top-[4.5rem] z-40 w-[min(24rem,calc(100vw-2rem))] rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] p-3.5 shadow-2xl backdrop-blur-xl space-y-2 text-xs"
        >
          <div className="flex items-start justify-between gap-2">
            <div className="flex items-center gap-2 min-w-0">
              <Download className="h-4 w-4 text-[var(--faserf-accent)] shrink-0" aria-hidden="true" />
              <div className="min-w-0">
                <div className="font-semibold text-[var(--faserf-text)] truncate">
                  Update v{available.latest_version} available
                </div>
                <div className="text-[11px] text-[var(--faserf-text-muted)]">Channel: {channel}</div>
              </div>
            </div>
            <button type="button" aria-label="Dismiss update notification" onClick={() => setDismissed(true)} className="grid min-h-[44px] min-w-[44px] -mr-2 -mt-2 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              <X className="h-4 w-4" />
            </button>
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            <button type="button" onClick={onOpenUpdates} className="min-h-[44px] rounded-lg bg-[var(--faserf-accent)] px-3 py-2 font-semibold text-[var(--faserf-on-accent)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              Update
            </button>
            <button type="button" onClick={handleToggleChangelog} className="min-h-[44px] rounded-lg border border-[var(--faserf-border)] px-3 py-2 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              {showNotes ? "Hide Notes" : "Changelog"}
            </button>
            <button type="button" onClick={() => void handleSnooze()} className="min-h-[44px] rounded-lg px-2.5 py-2 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              Snooze 24h
            </button>
            <button type="button" onClick={() => void handleSkip()} className="min-h-[44px] rounded-lg px-2.5 py-2 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              Skip
            </button>
          </div>
          {showNotes && (
            <UpdateChangelogSheet markdown={available.changelog_markdown} aggregated={changelog} releaseUrl={available.release_url} />
          )}
        </div>
      )}

      {whatsNewVersion && typeof document !== "undefined" && createPortal(
        <div ref={whatsNewRef} role="dialog" aria-modal="true" aria-label="What's New" onClick={(e) => { if (e.target === e.currentTarget) setWhatsNewVersion(null); }} className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-sm">
          <div className="w-full max-w-md rounded-2xl border border-border bg-surface p-4 space-y-3 text-xs shadow-2xl">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2 font-semibold text-sm text-text">
                <Sparkles className="h-4 w-4 text-accent" />
                What&apos;s New in v{whatsNewVersion}
              </div>
              <button type="button" aria-label="Close What's New" onClick={() => setWhatsNewVersion(null)} className="text-text-muted hover:text-text">
                <X className="h-4 w-4" />
              </button>
            </div>
            <UpdateChangelogSheet aggregated={changelog} markdown={changelog?.markdown || `Updated to Cevlon v${whatsNewVersion}.`} />
            <div className="flex justify-end">
              <button type="button" onClick={() => setWhatsNewVersion(null)} className="rounded-lg bg-accent px-3 py-1.5 font-semibold text-on-accent">
                Done
              </button>
            </div>
          </div>
        </div>,
        document.body,
      )}
    </>
  );
}
