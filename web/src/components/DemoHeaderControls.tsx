// SPDX-License-Identifier: GPL-3.0-only
import { ArrowLeft, Monitor, RotateCcw, Smartphone, Tv } from "lucide-react";
import { getDemoBackUrl, isLiveDemoActive, resetLiveDemo } from "../lib/demoRuntimeHandler";
import type { AdaptiveUiMode, ResolvedSurfaceMode } from "../lib/uiMode";

export interface DemoHeaderControlsProps {
  uiModeResolved: ResolvedSurfaceMode;
  onChangeUiMode: (mode: AdaptiveUiMode) => void;
  compact?: boolean;
}

const MODES: Array<{ id: AdaptiveUiMode; label: string; icon: typeof Monitor; testId: string }> = [
  { id: "desktop", label: "Desktop", icon: Monitor, testId: "ui-mode-desktop" },
  { id: "mobile", label: "Mobile", icon: Smartphone, testId: "ui-mode-mobile" },
  { id: "tv", label: "TV", icon: Tv, testId: "ui-mode-tv" },
];

export function DemoHeaderControls({ uiModeResolved, onChangeUiMode, compact = false }: DemoHeaderControlsProps) {
  const isDemo = isLiveDemoActive();
  const activeKey: AdaptiveUiMode = uiModeResolved === "tv" ? "tv" : uiModeResolved === "mobile" ? "mobile" : "desktop";

  return (
    <div className="flex items-center gap-1" data-testid="demo-header-controls">
      <div
        role="group"
        aria-label="UI Surface Mode"
        className="hidden items-center rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]/90 p-0.5 backdrop-blur-md sm:inline-flex"
      >
        {MODES.map(({ id, label, icon: Icon, testId }) => {
          const active = activeKey === id;
          return (
            <button
              key={id}
              type="button"
              data-testid={testId}
              aria-pressed={active}
              title={label}
              onClick={() => onChangeUiMode(id)}
              className={`inline-flex min-h-[44px] items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-semibold transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${
                active
                  ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)] shadow-sm"
                  : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              }`}
            >
              <Icon className="h-3 w-3 sm:h-3.5 sm:w-3.5" aria-hidden="true" />
              {!compact && <span className="hidden sm:inline">{label}</span>}
            </button>
          );
        })}
      </div>

      {isDemo && (
        <div className="inline-flex items-center gap-0.5 rounded-full border border-sky-400/30 bg-sky-500/10 px-1.5 py-1 text-[11px] font-medium text-sky-200">
          <span className="hidden md:inline px-0.5 font-semibold tracking-wide">DEMO</span>
          <button
            type="button"
            data-testid="demo-reset-btn"
            onClick={resetLiveDemo}
            title="Reset Demo State"
            aria-label="Reset Demo State"
            className="inline-flex min-h-[44px] min-w-[44px] items-center justify-center gap-1 rounded-full p-1 sm:px-2 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] transition-colors"
          >
            <RotateCcw className="h-3 w-3" aria-hidden="true" />
            <span className="hidden lg:inline">Reset</span>
          </button>
          <a
            href={getDemoBackUrl()}
            title="Back to Docs & Overview"
            aria-label="Back to Docs & Overview"
            className="hidden sm:inline-flex min-h-[44px] items-center gap-1 rounded-full px-2 py-0.5 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] transition-colors"
          >
            <ArrowLeft className="h-3 w-3" aria-hidden="true" />
            <span className="hidden lg:inline">Docs</span>
          </a>
        </div>
      )}
    </div>
  );
}
