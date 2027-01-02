import { useCallback, useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { useDialogA11y } from "../lib/useDialogA11y";
import { CheckCircle2, ChevronDown, ChevronUp, Download, RefreshCw, Settings, X } from "lucide-react";
import {
  clearSkipUpdateItem,
  fetchAggregatedChangelog,
  fetchManagedUpdateItems,
  fetchUpdateItemReleaseNotes,
  fetchUpdateSettings,
  installManagedUpdateItem,
  refreshManagedUpdateItem,
  runUpdateProviderAction,
  saveUpdateSettings,
  skipManagedUpdateItem,
  triggerUpdateEngineCheck,
  type AggregatedChangelogResponse,
  type ManagedUpdateItem,
  type UpdateSettings,
} from "../lib/ecosystemApi";
import { UpdateChangelogSheet } from "./UpdateChangelogSheet";
import { UpdatesHubItemRow } from "./UpdatesHubItemRow";
import { hasSessionAuth } from "../lib/sessionAuth";

const INTERVAL_OPTIONS: Array<{ value: UpdateSettings["check_interval_hours"]; label: string }> = [
  { value: 4, label: "4h" },
  { value: 6, label: "6h" },
  { value: 12, label: "12h" },
  { value: 24, label: "24h" },
  { value: 0, label: "Manual" },
];

const CHANNELS: Array<{ value: UpdateSettings["channel"]; label: string }> = [
  { value: "stable", label: "Stable" },
  { value: "beta", label: "Beta" },
  { value: "dev", label: "Dev" },
];

export function UpdatesHubPanel() {
  const [items, setItems] = useState<ManagedUpdateItem[]>([]);
  const [selectedCat, setSelectedCat] = useState<string>("all");
  const [searchQuery, setSearchQuery] = useState("");
  const [backupChoice, setBackupChoice] = useState<Record<string, boolean>>({});
  const [notes, setNotes] = useState<Record<string, string>>({});
  const [aggNotes, setAggNotes] = useState<Record<string, AggregatedChangelogResponse>>({});
  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const [settings, setSettings] = useState<UpdateSettings | null>(null);
  const [settingsOpen, setSettingsOpen] = useState(false);
  const settingsDialogRef = useDialogA11y({ open: settingsOpen, onClose: () => setSettingsOpen(false) });
  const [changelogOpen, setChangelogOpen] = useState(false);
  const [allSourcesOpen, setAllSourcesOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const [feedback, setFeedback] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      if (!(await hasSessionAuth())) {
        setItems([]);
        return;
      }
      const [res, cfgRes] = await Promise.all([
        fetchManagedUpdateItems(),
        fetchUpdateSettings().catch(() => null),
      ]);
      setItems(res.items ?? []);
      if (cfgRes?.settings) setSettings(cfgRes.settings);
    } catch {
      setItems([]);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const handleCheckAll = async (preserveFeedback = false) => {
    setLoading(true);
    try {
      const res = await triggerUpdateEngineCheck();
      if (res?.items) setItems(res.items);
      if (!preserveFeedback) setFeedback("Checked all update sources");
    } catch (err) {
      setFeedback(String(err));
    } finally {
      setLoading(false);
    }
  };

  const handleSettingChange = async (patch: Partial<UpdateSettings>) => {
    try {
      const res = await saveUpdateSettings(patch);
      if (res.settings) {
        setSettings(res.settings);
        setFeedback(`Saved: ${res.settings.channel} · ${res.settings.check_interval_hours === 0 ? "manual" : `${res.settings.check_interval_hours}h`}`);
        if (patch.channel) {
          void handleCheckAll(true);
        }
      }
    } catch (err) {
      setFeedback(String(err));
    }
  };

  const handleToggleNotes = async (item: ManagedUpdateItem) => {
    const next = !expanded[item.id];
    setExpanded((prev) => ({ ...prev, [item.id]: next }));
    if (next && !notes[item.id] && item.supports_release_notes) {
      try {
        const res = await fetchUpdateItemReleaseNotes(item.id);
        setNotes((prev) => ({ ...prev, [item.id]: res.release_notes || item.changelog_markdown || "" }));
      } catch {
        setNotes((prev) => ({ ...prev, [item.id]: item.changelog_markdown || "" }));
      }
    }
    if (next && !aggNotes[item.id] && item.provider_id === "update-source-launcher-ota" && item.installed_version) {
      try {
        const agg = await fetchAggregatedChangelog(item.installed_version, item.latest_version, settings?.channel || "stable");
        setAggNotes((prev) => ({ ...prev, [item.id]: agg }));
      } catch {
        // Keep per-item release notes fallback.
      }
    }
  };

  const handleInstall = async (item: ManagedUpdateItem) => {
    const backup = item.supports_backup ? (backupChoice[item.id] ?? true) : undefined;
    try {
      const res = await installManagedUpdateItem(item.id, backup);
      setFeedback(res.ok ? `Started update for ${item.title}` : res.error || "Update failed");
      void load();
    } catch (err) {
      setFeedback(String(err));
    }
  };

  const launcherItem = items.find((i) => i.provider_id === "update-source-launcher-ota") ?? null;
  const pendingItems = items.filter((i) => i.has_update && !i.skipped_version && i.provider_id !== "update-source-launcher-ota");
  const restartItems = items.filter((i) => i.phase === "RESTART_REQUIRED");
  const otherItems = items.filter((i) => i.provider_id !== "update-source-launcher-ota" && !i.has_update && i.phase !== "RESTART_REQUIRED");
  const categories = Array.from(new Set(otherItems.map((i) => i.category)));
  const filteredOthers = otherItems.filter((item) => {
    const catOk = selectedCat === "all" || item.category === selectedCat;
    const q = searchQuery.trim().toLowerCase();
    return catOk && (!q || item.title.toLowerCase().includes(q) || item.category.toLowerCase().includes(q));
  });

  const renderItemRow = (item: ManagedUpdateItem) => (
    <UpdatesHubItemRow
      key={`${item.provider_id}:${item.id}`}
      item={item}
      isOpen={!!expanded[item.id]}
      changelog={notes[item.id] || item.changelog_markdown || ""}
      aggregated={aggNotes[item.id] ?? null}
      backupChecked={backupChoice[item.id] ?? true}
      onBackupChange={(checked) => setBackupChoice((prev) => ({ ...prev, [item.id]: checked }))}
      onInstall={(it) => void handleInstall(it)}
      onRestartJellyfin={(it) =>
        void runUpdateProviderAction(it.provider_id, "restart_server", { server_id: it.metadata?.server_id || "" }).then((res) => {
          setFeedback(res.ok ? res.message || "Jellyfin restart requested" : res.error || "Restart failed");
          void load();
        })
      }
      onToggleNotes={(it) => void handleToggleNotes(it)}
      onSkip={(it) => void skipManagedUpdateItem(it.id).then(() => load())}
      onClearSkip={(it) => void clearSkipUpdateItem(it.id).then(() => load())}
      onRefresh={(it) => void refreshManagedUpdateItem(it.id).then(() => load())}
    />
  );

  return (
    <div className="mx-auto max-w-4xl space-y-4">
      {/* 1. Unified Hero Card */}
      <section className="rounded-3xl border border-border bg-surface/80 p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3 min-w-0">
            <div className="flex h-12 w-12 items-center justify-center rounded-full bg-accent/15 text-accent">
              {launcherItem?.has_update ? <Download className="h-6 w-6" /> : <CheckCircle2 className="h-6 w-6" />}
            </div>
            <div className="min-w-0">
              <h2 className="text-base font-bold text-text truncate">
                {launcherItem?.has_update
                  ? `Update v${launcherItem.latest_version} available`
                  : "System & Updates"}
              </h2>
              <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-text-muted mt-0.5">
                {launcherItem?.installed_version && (
                  <span className="rounded-full bg-bg px-2 py-0.5 font-mono">
                    v{launcherItem.installed_version}
                    {launcherItem.has_update && launcherItem.latest_version ? ` → v${launcherItem.latest_version}` : ""}
                  </span>
                )}
                <span className="rounded-full bg-accent/15 px-2 py-0.5 font-semibold uppercase text-accent-text">
                  {settings?.channel ?? "stable"}
                </span>
                {feedback && <span className="text-accent-text">{feedback}</span>}
              </div>
            </div>
          </div>
          <div className="flex items-center gap-2">
            {launcherItem?.has_update && launcherItem.supports_remote_trigger ? (
              <button
                type="button"
                onClick={() => void handleInstall(launcherItem)}
                className="inline-flex items-center gap-1.5 rounded-full bg-accent px-4 py-2 text-xs font-semibold text-on-accent hover:opacity-90"
              >
                <Download className="h-3.5 w-3.5" /> Update
              </button>
            ) : (
              <button
                type="button"
                disabled={loading}
                onClick={() => void handleCheckAll()}
                className="inline-flex items-center gap-1.5 rounded-full bg-accent px-4 py-2 text-xs font-semibold text-on-accent hover:opacity-90 disabled:opacity-50"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} /> Check All
              </button>
            )}
            <button
              type="button"
              aria-label="Open update settings"
              onClick={() => setSettingsOpen(true)}
              className="inline-flex whitespace-nowrap shrink-0 min-h-[40px] items-center gap-1.5 rounded-full border border-border bg-bg/70 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
            >
              <Settings className="h-3.5 w-3.5" /> Settings
            </button>
          </div>
        </div>
      </section>

      {/* 2. Actionable Pending & Restart-Required Updates */}
      {(pendingItems.length > 0 || restartItems.length > 0) && (
        <section className="space-y-2.5">
          <div className="flex items-center justify-between gap-3">
            <h3 className="min-w-0 flex-1 truncate text-sm font-semibold text-text">
              Action Required ({pendingItems.length + restartItems.length})
            </h3>
            {pendingItems.length > 1 && (
              <button
                type="button"
                onClick={() => void Promise.all(pendingItems.map((it) => handleInstall(it)))}
                className="whitespace-nowrap shrink-0 min-h-[40px] rounded-full bg-accent px-4 py-1.5 text-xs font-semibold text-on-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              >
                Update All
              </button>
            )}
          </div>
          <ul className="space-y-2">
            {[...pendingItems, ...restartItems].map(renderItemRow)}
          </ul>
        </section>
      )}

      {/* 3. Collapsible What's New */}
      {launcherItem && (launcherItem.changelog_markdown || launcherItem.supports_release_notes) && (
        <section className="rounded-2xl border border-border bg-surface/60">
          <button
            type="button"
            onClick={() => {
              const next = !changelogOpen;
              setChangelogOpen(next);
              if (next) void handleToggleNotes(launcherItem);
            }}
            className="flex w-full items-center justify-between px-4 py-3 text-sm font-semibold text-text"
          >
            <span>What&apos;s New</span>
            {changelogOpen ? <ChevronUp className="h-4 w-4" /> : <ChevronDown className="h-4 w-4" />}
          </button>
          {changelogOpen && (
            <div className="px-4 pb-4">
              <UpdateChangelogSheet
                markdown={notes[launcherItem.id] || launcherItem.changelog_markdown}
                aggregated={aggNotes[launcherItem.id] ?? null}
                releaseUrl={launcherItem.release_url}
              />
            </div>
          )}
        </section>
      )}

      {/* 4. Collapsible All Sources & Up to Date */}
      {otherItems.length > 0 && (
        <section className="rounded-2xl border border-border bg-surface/60">
          <button
            type="button"
            onClick={() => setAllSourcesOpen((v) => !v)}
            className="flex w-full items-center justify-between px-4 py-3 text-sm font-semibold text-text"
          >
            <span>All Sources &amp; Up to Date ({otherItems.length})</span>
            {allSourcesOpen ? <ChevronUp className="h-4 w-4" /> : <ChevronDown className="h-4 w-4" />}
          </button>
          {allSourcesOpen && (
            <div className="px-4 pb-4 space-y-3">
              <div className="space-y-2">
                <input
                  type="search"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder="Filter sources…"
                  aria-label="Filter update sources"
                  className="w-full min-h-[40px] rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
                />
                <div className="flex gap-2 overflow-x-auto pb-1">
                  <button
                    type="button"
                    onClick={() => setSelectedCat("all")}
                    className={`whitespace-nowrap shrink-0 min-h-[36px] rounded-full px-3 py-1 text-xs focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${selectedCat === "all" ? "bg-accent text-on-accent" : "border border-border text-text-muted"}`}
                  >
                    All ({otherItems.length})
                  </button>
                  {categories.map((cat) => (
                    <button
                      key={cat}
                      type="button"
                      onClick={() => setSelectedCat(cat)}
                      className={`whitespace-nowrap shrink-0 min-h-[36px] rounded-full px-3 py-1 text-xs focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${selectedCat === cat ? "bg-accent text-on-accent" : "border border-border text-text-muted"}`}
                    >
                      {cat.replace(/_/g, " ")}
                    </button>
                  ))}
                </div>
              </div>
              <ul className="space-y-2">{filteredOthers.map(renderItemRow)}</ul>
            </div>
          )}
        </section>
      )}

      {/* 5. Slide-Over Settings Side Sheet */}
      {settingsOpen && settings && createPortal(
        <div
          ref={settingsDialogRef}
          className="fixed inset-0 z-50 flex justify-end bg-black/55"
          role="dialog"
          aria-modal="true"
          aria-label="Update Settings"
          onClick={() => setSettingsOpen(false)}
        >
          <div
            className="h-full w-full max-w-md border-l border-border bg-surface p-5 space-y-5 overflow-y-auto"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-base font-bold text-text">Update Settings</h3>
              <button
                type="button"
                aria-label="Close settings"
                onClick={() => setSettingsOpen(false)}
                className="rounded-full p-1.5 text-text-muted hover:bg-surface-2 hover:text-text"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <div className="space-y-2">
              <div className="text-xs font-semibold text-text">Release Channel</div>
              <div className="grid grid-cols-3 gap-2" role="radiogroup" aria-label="Update channel">
                {CHANNELS.map((ch) => (
                  <button
                    key={ch.value}
                    type="button"
                    role="radio"
                    aria-checked={settings.channel === ch.value}
                    onClick={() => void handleSettingChange({ channel: ch.value })}
                    className={`rounded-xl border px-3 py-2 text-xs font-semibold ${
                      settings.channel === ch.value
                        ? "border-accent bg-accent/15 text-accent-text"
                        : "border-border bg-bg/60 text-text-muted hover:text-text"
                    }`}
                  >
                    {ch.label}
                  </button>
                ))}
              </div>
            </div>
            <label className="block space-y-1 text-xs">
              <span className="font-semibold text-text">Check Cadence</span>
              <select
                aria-label="Update check interval"
                value={settings.check_interval_hours}
                onChange={(e) => void handleSettingChange({ check_interval_hours: Number(e.target.value) as UpdateSettings["check_interval_hours"] })}
                className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-text"
              >
                {INTERVAL_OPTIONS.map((opt) => (
                  <option key={opt.value} value={opt.value}>{opt.label}</option>
                ))}
              </select>
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-semibold text-text">Auto-Update Policy</span>
              <select
                aria-label="Auto-update policy"
                value={settings.auto_update_policy}
                onChange={(e) => void handleSettingChange({ auto_update_policy: e.target.value as UpdateSettings["auto_update_policy"] })}
                className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-text"
              >
                <option value="check_notify">Check &amp; Notify</option>
                <option value="background_download">Background Download</option>
                <option value="auto_install">Full Auto-Update</option>
              </select>
            </label>
            <label className="flex items-center justify-between text-xs cursor-pointer">
              <span className="text-text">Defer during playback</span>
              <input
                type="checkbox"
                checked={settings.defer_during_playback}
                onChange={(e) => void handleSettingChange({ defer_during_playback: e.target.checked })}
              />
            </label>
            <label className="flex items-center justify-between text-xs cursor-pointer">
              <span className="text-text">Silent install</span>
              <input
                type="checkbox"
                checked={settings.silent_install}
                onChange={(e) => void handleSettingChange({ silent_install: e.target.checked })}
              />
            </label>
          </div>
        </div>,
        document.body,
      )}
    </div>
  );
}
