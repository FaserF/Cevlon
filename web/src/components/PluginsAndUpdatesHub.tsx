// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { ArrowUpCircle, CheckCircle2, CloudOff, Package, RefreshCw, Settings, Store } from "lucide-react";
import { useI18n } from "../i18n";
import type { PluginsHubTab } from "../lib/appRoutes";
import { fetchManagedUpdateItems } from "../lib/ecosystemApi";
import {
  fetchPluginSyncState,
  isPluginCoreProtected,
  pushPluginSync,
  toggleExtensionState,
  type SyncedPluginItem,
} from "../lib/pluginsApi";
import { hasSessionAuth } from "../lib/sessionAuth";
import { buildWsUrl } from "../lib/handoffBusHelpers";
import { PluginsSyncView } from "./PluginsSyncView";
import { UpdatesHubPanel } from "./UpdatesHubPanel";

export interface PluginsAndUpdatesHubProps {
  initialTab?: PluginsHubTab;
  activeTab?: PluginsHubTab;
  onTabChange?: (tab: PluginsHubTab) => void;
  onPendingBadgeChange?: (count: number) => void;
  onJumpToPluginSettings?: (slug: string) => void;
  onOpenSwitchCraft?: () => void;
  onOpenNexScore?: () => void;
}

export function PluginsAndUpdatesHub({
  initialTab = "updates",
  activeTab: controlledTab,
  onTabChange,
  onPendingBadgeChange,
  onJumpToPluginSettings,
  onOpenSwitchCraft,
  onOpenNexScore,
}: PluginsAndUpdatesHubProps) {
  const { t } = useI18n();
  const [internalTab, setInternalTab] = useState<PluginsHubTab>(initialTab);
  const tab = controlledTab ?? internalTab;
  const setTab = (next: PluginsHubTab) => {
    setInternalTab(next);
    onTabChange?.(next);
  };

  const [plugins, setPlugins] = useState<SyncedPluginItem[]>([]);
  const [synced, setSynced] = useState(false);
  const [lastSyncedAt, setLastSyncedAt] = useState<string | null>(null);
  const [syncing, setSyncing] = useState(false);
  const [pendingUpdates, setPendingUpdates] = useState(0);

  const loadPlugins = useCallback(async () => {
    try {
      const st = await fetchPluginSyncState();
      setPlugins(st.plugins);
      setSynced(st.synced);
      setLastSyncedAt(st.lastSyncedAt);
    } catch {
      setSynced(false);
    }
  }, []);

  const refreshUpdateCount = useCallback(async () => {
    try {
      if (!(await hasSessionAuth())) return;
      const res = await fetchManagedUpdateItems();
      const count = (res.items ?? []).filter((i) => i.has_update && !i.skipped_version).length;
      setPendingUpdates(count);
      onPendingBadgeChange?.(count);
    } catch {
      // Offline / unavailable
    }
  }, [onPendingBadgeChange]);

  useEffect(() => {
    void loadPlugins();
    void refreshUpdateCount();
  }, [loadPlugins, refreshUpdateCount]);

  useEffect(() => {
    if (typeof window === "undefined" || typeof WebSocket === "undefined") return;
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
      if (cancelled) return;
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
        sock.onmessage = () => void refreshUpdateCount();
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
        // Ignore WS errors in environments without backend WS
      }
    };
    void hasSessionAuth().then((authed) => { if (!cancelled && authed) connect(); }).catch(() => undefined);
    return () => {
      cancelled = true;
      if (reconnectTimer) clearTimeout(reconnectTimer);
      if (backoffResetTimer) clearTimeout(backoffResetTimer);
      try { ws?.close(); } catch { /* ignore */ }
    };
  }, [refreshUpdateCount]);

  const handleSyncNow = async () => {
    setSyncing(true);
    try {
      const next = await pushPluginSync([], plugins);
      setSynced(next.synced);
      setLastSyncedAt(next.lastSyncedAt);
      if (next.plugins.length > 0) setPlugins(next.plugins);
    } catch {
      setSynced(false);
    } finally {
      setSyncing(false);
    }
  };

  const handleToggle = async (plugin: SyncedPluginItem) => {
    if (isPluginCoreProtected(plugin) && plugin.enabled) return;
    const nextEnabled = !plugin.enabled;
    setPlugins((prev) => prev.map((p) => (p.id === plugin.id ? { ...p, enabled: nextEnabled } : p)));
    try {
      await toggleExtensionState(plugin.id, nextEnabled);
    } catch {
      setPlugins((prev) => prev.map((p) => (p.id === plugin.id ? { ...p, enabled: plugin.enabled } : p)));
    }
  };

  const tabs: Array<{ id: PluginsHubTab; label: string; icon: React.ReactNode; badge?: number }> = [
    { id: "updates", label: "Updates", icon: <ArrowUpCircle className="h-3.5 w-3.5" aria-hidden="true" />, badge: pendingUpdates },
    { id: "installed", label: "Installed", icon: <Package className="h-3.5 w-3.5" aria-hidden="true" />, badge: plugins.filter((p) => p.installed).length || undefined },
    { id: "marketplace", label: "Marketplace", icon: <Store className="h-3.5 w-3.5" aria-hidden="true" /> },
  ];

  return (
    <div className="space-y-4 rounded-[24px] border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] p-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div role="tablist" aria-label="Plugins and Updates" className="flex max-w-full gap-1.5 overflow-x-auto rounded-full bg-[var(--faserf-surface-3)] p-1">
          {tabs.map((item) => {
            const active = tab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                role="tab"
                aria-selected={active}
                onClick={() => setTab(item.id)}
                className={`inline-flex min-h-[40px] shrink-0 whitespace-nowrap items-center gap-1.5 rounded-full px-3.5 text-xs font-semibold transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${
                  active
                    ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                    : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                {item.icon}
                <span>{item.label}</span>
                {typeof item.badge === "number" && item.badge > 0 && (
                  <span
                    className={`rounded-full px-1.5 py-0.5 text-[10px] font-bold ${
                      active ? "bg-black/20 text-inherit" : "bg-accent/15 text-accent-text"
                    }`}
                  >
                    {item.badge}
                  </span>
                )}
              </button>
            );
          })}
        </div>

        <div className="flex items-center gap-2">
          <span
            className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-medium ${
              synced ? "bg-ok-soft text-ok" : "bg-surface-3 text-text-muted"
            }`}
          >
            {synced ? <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" /> : <CloudOff className="h-3.5 w-3.5" aria-hidden="true" />}
            {synced ? t("plugins.sync_badge_synced") : t("plugins.sync_badge_offline")}
          </span>
          <button
            type="button"
            disabled={syncing}
            onClick={() => void handleSyncNow()}
            className="inline-flex min-h-[40px] shrink-0 whitespace-nowrap items-center gap-1.5 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-accent-hover disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${syncing ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            {syncing ? t("plugins.syncing") : t("plugins.sync_now")}
          </button>
        </div>
      </div>

      {lastSyncedAt && (
        <p className="text-[11px] text-text-muted">
          {t("plugins.last_synced", { time: lastSyncedAt.slice(0, 16).replace("T", " ") })}
        </p>
      )}

      {tab === "updates" && <UpdatesHubPanel />}

      {tab === "installed" && (
        <div className="space-y-2">
          {plugins.filter((p) => p.installed).length === 0 ? (
            <div className="rounded-2xl border border-dashed border-border p-6 text-center text-xs text-text-muted">
              {t("plugins.empty")}
            </div>
          ) : (
            <div className="flex flex-col gap-[2px] overflow-hidden rounded-[20px]">
              {plugins
                .filter((p) => p.installed)
                .map((plugin) => {
                  const isCommunity = plugin.category === "github" || plugin.kind === "community";
                  const protectedCore = isPluginCoreProtected(plugin);
                  return (
                    <div
                      key={plugin.id}
                      data-installed-plugin={plugin.id}
                      className="flex flex-wrap items-center justify-between gap-3 rounded-[4px] bg-[var(--faserf-surface-3)] px-4 py-3 text-xs first:rounded-t-[20px] last:rounded-b-[20px]"
                    >
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="font-semibold text-text">{plugin.name}</span>
                          <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">v{plugin.version}</span>
                          {isCommunity && (
                            <span className="rounded-full bg-surface-2 px-2 py-0.5 text-[10px] font-medium text-text-muted">
                              Plugin
                            </span>
                          )}
                          <span
                            className={`rounded-full px-2 py-0.5 text-[10px] font-medium ${
                              plugin.enabled ? "bg-ok-soft text-ok" : "bg-surface-2 text-text-muted"
                            }`}
                          >
                            {plugin.enabled ? "Healthy" : "Disabled"}
                          </span>
                        </div>
                        {plugin.description && <p className="mt-0.5 truncate text-[11px] text-text-muted">{plugin.description}</p>}
                      </div>
                      <div className="flex items-center gap-2">
                        {onJumpToPluginSettings && (
                          <button
                            type="button"
                            onClick={() => onJumpToPluginSettings(plugin.id)}
                            className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/60 px-2.5 py-1 text-[11px] font-medium text-text hover:bg-surface-2"
                          >
                            <Settings className="h-3 w-3" aria-hidden="true" />
                            Settings
                          </button>
                        )}
                        <button
                          type="button"
                          role="switch"
                          aria-checked={plugin.enabled}
                          aria-label={plugin.name}
                          disabled={protectedCore && plugin.enabled}
                          onClick={() => void handleToggle(plugin)}
                          className={`rounded-lg px-3 py-1 text-xs font-semibold transition disabled:opacity-50 ${
                            plugin.enabled ? "bg-ok-soft text-ok ring-1 ring-ok/30" : "bg-surface-2 text-text-muted hover:text-text"
                          }`}
                        >
                          {plugin.enabled ? t("common.enabled") : t("common.disabled")}
                        </button>
                      </div>
                    </div>
                  );
                })}
            </div>
          )}
        </div>
      )}

      {tab === "marketplace" && (
        <PluginsSyncView onOpenSwitchCraft={onOpenSwitchCraft} onOpenNexScore={onOpenNexScore} />
      )}
    </div>
  );
}
