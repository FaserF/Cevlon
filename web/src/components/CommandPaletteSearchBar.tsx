// SPDX-License-Identifier: GPL-3.0-only
import type { RefObject } from "react";
import { Mic, MicOff, Search, X } from "lucide-react";
import { shouldTriggerEmptyBackspace } from "../lib/useQolMotion";

export interface CommandPaletteSearchBarProps {
  inputRef: RefObject<HTMLInputElement | null>;
  query: string;
  activeItemId?: string;
  navCount: number;
  activeIdx: number;
  speechSupported: boolean;
  listening: boolean;
  rejectShakeClass: string;
  onQueryChange: (q: string) => void;
  onSetActiveIdx: (updater: (i: number) => number) => void;
  onBump: (dir: "up" | "down") => void;
  onReject: (empty?: boolean) => void;
  onChooseActive: () => void;
  onToggleVoice: () => void;
  onClose: () => void;
}

export function CommandPaletteSearchBar({
  inputRef,
  query,
  activeItemId,
  navCount,
  activeIdx,
  speechSupported,
  listening,
  rejectShakeClass,
  onQueryChange,
  onSetActiveIdx,
  onBump,
  onReject,
  onChooseActive,
  onToggleVoice,
  onClose,
}: CommandPaletteSearchBarProps) {
  return (
    <div className={`flex items-center gap-2 border-b border-[var(--faserf-glass-border)] px-4 py-3 ${rejectShakeClass}`.trim()}>
      <Search className="h-4 w-4 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
      <input
        ref={inputRef}
        type="search"
        role="combobox"
        aria-label="Search commands and apps"
        aria-expanded="true"
        aria-controls="global-palette-list"
        aria-activedescendant={activeItemId}
        value={query}
        onChange={(e) => onQueryChange(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === "Escape") onClose();
          else if (shouldTriggerEmptyBackspace(e.key, query)) {
            onReject(true);
          } else if (e.key === "ArrowDown") {
            e.preventDefault();
            if (navCount === 0 || activeIdx >= navCount - 1) onBump("down");
            else onSetActiveIdx((i) => Math.min(navCount - 1, i + 1));
          } else if (e.key === "ArrowUp") {
            e.preventDefault();
            if (navCount === 0 || activeIdx <= 0) onBump("up");
            else onSetActiveIdx((i) => Math.max(0, i - 1));
          } else if (e.key === "Enter") {
            e.preventDefault();
            onChooseActive();
          }
        }}
        placeholder="Search apps, /ha, /scrum, /hermes, /med, or navigate…"
        className="w-full rounded-md bg-transparent text-sm text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      />
      {query && (
        <button
          type="button"
          aria-label="Clear search"
          onClick={() => {
            onQueryChange("");
            inputRef.current?.focus();
          }}
          className="faserf-pressable grid min-h-[36px] min-w-[36px] shrink-0 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
        >
          <X className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      )}
      {speechSupported && (
        <button
          type="button"
          aria-label={listening ? "Stop voice search" : "Start voice search"}
          onClick={onToggleVoice}
          className={`grid min-h-[36px] min-w-[36px] shrink-0 place-items-center rounded-full transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${
            listening ? "bg-err/20 text-err ring-2 ring-err/50" : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"
          }`}
        >
          {listening ? <MicOff className="h-4 w-4" aria-hidden="true" /> : <Mic className="h-4 w-4" aria-hidden="true" />}
        </button>
      )}
      <button
        type="button"
        aria-label="Close command palette"
        onClick={onClose}
        className="grid min-h-[36px] min-w-[36px] shrink-0 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        <X className="h-4 w-4" aria-hidden="true" />
      </button>
    </div>
  );
}
