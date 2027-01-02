// SPDX-License-Identifier: GPL-3.0-only
import { ExternalLink, RefreshCw, RotateCcw, SkipForward } from "lucide-react";
import type { AggregatedChangelogResponse, ManagedUpdateItem } from "../lib/ecosystemApi";
import { safeExternalLinkProps } from "../lib/urlSafety";
import { UpdateChangelogSheet } from "./UpdateChangelogSheet";

export interface UpdatesHubItemRowProps {
  item: ManagedUpdateItem;
  isOpen: boolean;
  changelog: string;
  aggregated: AggregatedChangelogResponse | null;
  backupChecked: boolean;
  onBackupChange: (checked: boolean) => void;
  onInstall: (item: ManagedUpdateItem) => void;
  onRestartJellyfin: (item: ManagedUpdateItem) => void;
  onToggleNotes: (item: ManagedUpdateItem) => void;
  onSkip: (item: ManagedUpdateItem) => void;
  onClearSkip: (item: ManagedUpdateItem) => void;
  onRefresh: (item: ManagedUpdateItem) => void;
}

export function UpdatesHubItemRow({
  item,
  isOpen,
  changelog,
  aggregated,
  backupChecked,
  onBackupChange,
  onInstall,
  onRestartJellyfin,
  onToggleNotes,
  onSkip,
  onClearSkip,
  onRefresh,
}: UpdatesHubItemRowProps) {
  const linkProps = safeExternalLinkProps(item.release_url);
  return (
    <li key={`${item.provider_id}:${item.id}`} className="rounded-2xl border border-border bg-bg/60 p-3.5 space-y-2 text-xs">
      <div className="flex items-start justify-between gap-2.5">
        <div className="flex flex-1 items-center gap-2.5 min-w-0">
          {item.icon_url && <img src={item.icon_url} alt="" className="h-7 w-7 shrink-0 rounded-lg object-cover" />}
          <div className="min-w-0 flex-1">
            <div className="font-semibold text-text truncate">{item.title}</div>
            <div className="text-text-muted font-mono truncate">
              {item.installed_version || "—"}
              {item.has_update && item.latest_version ? ` → ${item.latest_version}` : ""}
              {item.skipped_version ? ` · skipped ${item.skipped_version}` : ""}
            </div>
          </div>
        </div>
        <div className="flex items-center gap-1.5 shrink-0">
          {linkProps && (
            <a
              {...linkProps}
              className="inline-flex min-h-[36px] min-w-[36px] items-center justify-center rounded-lg border border-border p-1.5 text-text-muted hover:text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              aria-label="Open release URL"
            >
              <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            </a>
          )}
          {item.phase === "RESTART_REQUIRED" && (
            <span className="whitespace-nowrap rounded-lg bg-warn/20 px-2 py-1 text-[10px] font-semibold text-warn">
              Restart required
            </span>
          )}
          {item.phase === "RESTART_REQUIRED" && item.provider_id === "update-source-jellyfin" && (
            <button
              type="button"
              onClick={() => onRestartJellyfin(item)}
              className="whitespace-nowrap shrink-0 min-h-[36px] rounded-lg bg-warn px-2.5 py-1 font-semibold text-on-accent hover:bg-warn/90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
            >
              Restart Jellyfin
            </button>
          )}
          {item.has_update && item.supports_remote_trigger && (
            <button
              type="button"
              onClick={() => onInstall(item)}
              className="whitespace-nowrap shrink-0 min-h-[36px] rounded-lg bg-accent px-3 py-1 font-semibold text-on-accent hover:opacity-90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
            >
              Update
            </button>
          )}
        </div>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <span className="rounded bg-surface px-1.5 py-0.5 text-[10px] text-text-muted">{item.source_label || item.provider_id}</span>
        {item.supports_backup && item.has_update && (
          <label className="inline-flex items-center gap-1 text-[11px] text-text-muted cursor-pointer">
            <input
              type="checkbox"
              checked={backupChecked}
              onChange={(e) => onBackupChange(e.target.checked)}
            />
            Backup
          </label>
        )}
        {(changelog || item.supports_release_notes) && (
          <button
            type="button"
            onClick={() => onToggleNotes(item)}
            className="whitespace-nowrap text-[11px] text-accent-text hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] rounded"
          >
            {isOpen ? "Hide Changelog" : "Changelog"}
          </button>
        )}
        {item.supports_skip && item.has_update && (
          <button
            type="button"
            onClick={() => onSkip(item)}
            className="inline-flex whitespace-nowrap items-center gap-1 text-[11px] text-text-muted hover:text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] rounded"
          >
            <SkipForward className="h-3 w-3" /> Skip
          </button>
        )}
        {item.supports_skip && item.skipped_version && (
          <button
            type="button"
            onClick={() => onClearSkip(item)}
            className="inline-flex whitespace-nowrap items-center gap-1 text-[11px] text-text-muted hover:text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] rounded"
          >
            <RotateCcw className="h-3 w-3" /> Clear Skip
          </button>
        )}
        <button
          type="button"
          onClick={() => onRefresh(item)}
          className="inline-flex whitespace-nowrap items-center gap-1 text-[11px] text-text-muted hover:text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] rounded"
        >
          <RefreshCw className="h-3 w-3" /> Refresh
        </button>
      </div>
      {item.phase === "INSTALLING" && (
        <div className="h-1.5 w-full rounded bg-surface overflow-hidden">
          <div className="h-full bg-accent transition-all" style={{ width: `${item.progress_pct ?? 40}%` }} />
        </div>
      )}
      {isOpen && (changelog || aggregated) && (
        <UpdateChangelogSheet markdown={changelog} aggregated={aggregated} releaseUrl={item.release_url} />
      )}
    </li>
  );
}
