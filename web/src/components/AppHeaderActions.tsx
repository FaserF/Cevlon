// SPDX-License-Identifier: GPL-3.0-only
import { Search, Settings, Share2 } from "lucide-react";
import type { ResolvedSurfaceMode, AdaptiveUiMode } from "../lib/uiMode";
import { DemoHeaderControls } from "./DemoHeaderControls";
import { NotificationCenterHost } from "./NotificationCenterHost";
import { StatusPillHub, type StatusPillItem } from "./StatusPillHub";
import { WellbeingQuickControls } from "./wellbeing/WellbeingQuickControls";

export interface AppHeaderActionsProps {
  uiModeResolved: ResolvedSurfaceMode;
  onChangeUiMode: (mode: AdaptiveUiMode) => void;
  compact: boolean;
  statusItems: StatusPillItem[];
  settingsLabel: string;
  handoffLabel: string;
  onOpenPalette: () => void;
  onOpenSettings: () => void;
  onOpenHandoff: () => void;
}

export function AppHeaderActions({
  uiModeResolved,
  onChangeUiMode,
  compact,
  statusItems,
  settingsLabel,
  handoffLabel,
  onOpenPalette,
  onOpenSettings,
  onOpenHandoff,
}: AppHeaderActionsProps) {
  return (
    <div className="flex items-center gap-1.5">
      <DemoHeaderControls uiModeResolved={uiModeResolved} onChangeUiMode={onChangeUiMode} compact={compact} />
      <StatusPillHub items={statusItems} />
      <button
        type="button"
        onClick={onOpenPalette}
        title="Search"
        className="inline-flex min-h-[44px] min-w-[44px] items-center justify-center gap-2 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text)] transition hover:bg-[var(--faserf-surface-3)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        <Search className="h-3.5 w-3.5" aria-hidden="true" />
        <span className="sr-only sm:not-sr-only">Search</span>
        <kbd aria-hidden="true" className="hidden rounded bg-[var(--faserf-surface-3)] px-1.5 py-0.5 font-mono text-[10px] md:inline">⌘K</kbd>
      </button>
      <WellbeingQuickControls />
      <NotificationCenterHost />
      <button
        type="button"
        onClick={onOpenSettings}
        aria-label={settingsLabel}
        title={settingsLabel}
        className="inline-flex min-h-[44px] min-w-[44px] items-center justify-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text)] transition hover:bg-[var(--faserf-surface-3)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        <Settings className="h-3.5 w-3.5" aria-hidden="true" />
        <span className="hidden sm:inline">{settingsLabel}</span>
      </button>
      <button
        type="button"
        onClick={onOpenHandoff}
        aria-label={handoffLabel}
        title={handoffLabel}
        className="grid min-h-[44px] min-w-[44px] place-items-center rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] text-[var(--faserf-text)] transition hover:border-[var(--faserf-accent)]/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        <Share2 className="h-4 w-4" aria-hidden="true" />
      </button>
    </div>
  );
}
