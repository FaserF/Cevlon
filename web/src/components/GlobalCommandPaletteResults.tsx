// SPDX-License-Identifier: GPL-3.0-only
import { Clapperboard, Compass, Disc3, ListChecks, PlaySquare, Radio, Sparkles } from "lucide-react";
import type { UniversalSearchItem, UniversalSearchState } from "../lib/universalSearchEngine";

export interface PaletteResultItem {
  id: string;
  title: string;
  subtitle?: string;
  group: string;
  kind: "cinema" | "video" | "music" | "livetv" | "scrum" | "hermes" | "nav";
  score: number;
  imageUrl?: string;
  onSelect: () => void;
}

const GROUP_ICON = {
  cinema: Clapperboard,
  video: PlaySquare,
  music: Disc3,
  livetv: Radio,
  scrum: ListChecks,
  hermes: Sparkles,
  nav: Compass,
} as const;

interface Props {
  loading: boolean;
  isShortAppOnly: boolean;
  showZeroQuery: boolean;
  showCommandPalette: boolean;
  speechSupported: boolean;
  recents: string[];
  items: PaletteResultItem[];
  activeIdx: number;
  rankedState: UniversalSearchState<PaletteResultItem>;
  activeItemId?: string;
  expandedSections: Record<string, boolean>;
  showHiddenSections: boolean;
  inAppChips: UniversalSearchItem[];
  onSetActiveIdx: (idx: number) => void;
  onChoose: (item: PaletteResultItem | undefined) => void;
  onSetQuery: (q: string) => void;
  onToggleVoice: () => void;
  onClearRecents: () => void;
  onToggleSection: (scope: string) => void;
  onToggleHiddenSections: () => void;
  onClose: () => void;
}

export function GlobalCommandPaletteResults(props: Props) {
  const {
    loading, isShortAppOnly, showZeroQuery, showCommandPalette, speechSupported,
    recents, items, activeIdx, rankedState, activeItemId, expandedSections, showHiddenSections,
    inAppChips, onSetActiveIdx, onChoose, onSetQuery, onToggleVoice, onClearRecents,
    onToggleSection, onToggleHiddenSections, onClose,
  } = props;

  const sectionsToRender = showHiddenSections
    ? [...rankedState.sections, ...rankedState.hiddenSections]
    : rankedState.sections;

  return (
    <div id="global-palette-list" role="listbox" className="max-h-96 space-y-1.5 overflow-y-auto p-2.5">
      {loading && <div className="px-3 py-1.5 text-xs text-[var(--faserf-text-muted)]">Searching…</div>}
      {isShortAppOnly && (
        <div className="px-2 py-0.5 text-[11px] text-[var(--faserf-text-subtle)]">Quick app search · 3+ chars for all categories</div>
      )}
      {showZeroQuery && (
        <div className="space-y-2 pb-1">
          <div className="flex flex-wrap gap-1.5 px-1">
            {speechSupported && (
              <button type="button" onClick={onToggleVoice} className="rounded-full bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-[11px] font-medium text-[var(--faserf-text)] hover:opacity-85">Voice</button>
            )}
            <button type="button" onClick={() => { window.open("https://lens.google.com/", "_blank", "noopener"); onClose(); }} className="rounded-full bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-[11px] font-medium text-[var(--faserf-text)] hover:opacity-85">Lens</button>
            <button type="button" onClick={() => { window.open("https://www.google.com/search?udm=50", "_blank", "noopener"); onClose(); }} className="rounded-full bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-[11px] font-medium text-[var(--faserf-text)] hover:opacity-85">AI Mode</button>
          </div>
          {recents.length > 0 && (
            <div className="space-y-1 px-1">
              <div className="flex items-center justify-between text-[10px] font-semibold uppercase tracking-wide text-[var(--faserf-text-subtle)]">
                <span>Recent</span>
                <button type="button" onClick={onClearRecents} className="hover:text-[var(--faserf-text)]">Clear</button>
              </div>
              <div className="flex flex-wrap gap-1">
                {recents.map((rq) => (
                  <button key={rq} type="button" onClick={() => onSetQuery(rq)} className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2.5 py-0.5 text-[11px] text-[var(--faserf-text)]">{rq}</button>
                ))}
              </div>
            </div>
          )}
        </div>
      )}
      {!loading && items.length === 0 && <div className="px-3 py-4 text-center text-xs text-[var(--faserf-text-muted)]">No matching results.</div>}
      {showCommandPalette ? (
        items.map((item, idx) => (
          <button
            key={item.id} id={item.id} role="option" aria-selected={idx === activeIdx} type="button"
            onMouseEnter={() => onSetActiveIdx(idx)} onClick={() => onChoose(item)}
            className={`flex w-full items-center justify-between gap-3 rounded-2xl px-3 py-2 text-left text-xs transition ${idx === activeIdx ? "bg-[color-mix(in_oklch,var(--faserf-accent)_18%,transparent)] text-[var(--faserf-text)]" : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"}`}
          >
            <span className="font-semibold text-[var(--faserf-text)]">{item.title}</span>
            <span className="text-[11px] text-[var(--faserf-text-subtle)]">{item.subtitle}</span>
          </button>
        ))
      ) : (
        <>
          {rankedState.topHit?.payload && (
            <button
              id={rankedState.topHit.payload.id} role="option" aria-selected={activeItemId === rankedState.topHit.payload.id}
              type="button" onClick={() => onChoose(rankedState.topHit?.payload)}
              className={`flex w-full items-center justify-between gap-3 rounded-2xl border px-3.5 py-2.5 text-left text-xs ${activeItemId === rankedState.topHit.payload.id ? "border-[var(--faserf-accent)] bg-[color-mix(in_oklch,var(--faserf-accent)_22%,transparent)] ring-1 ring-[var(--faserf-accent)]/50" : "border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_16%,transparent)]"}`}
            >
              <span className="min-w-0">
                <span className="block truncate text-sm font-bold text-[var(--faserf-text)]">★ {rankedState.topHit.title}</span>
                {rankedState.topHit.subtitle && <span className="block truncate text-[11px] text-[var(--faserf-text-muted)]">{rankedState.topHit.subtitle}</span>}
              </span>
              <span className="shrink-0 rounded-full bg-[var(--faserf-accent)]/20 px-2 py-0.5 text-[10px] font-semibold text-[var(--faserf-text)]">{rankedState.topHit.badge ?? "Top Hit"}</span>
            </button>
          )}
          {sectionsToRender.map((sec) => {
            const isExp = Boolean(expandedSections[sec.scope]);
            const secItems = isExp ? [...sec.items, ...sec.overflowItems] : sec.items;
            return (
              <div key={sec.scope} className="space-y-1">
                <div className="flex items-center justify-between px-2 pt-1 text-[10px] font-semibold uppercase tracking-wide text-[var(--faserf-text-subtle)]">
                  <span>{sec.title}</span>
                  {sec.overflowItems.length > 0 && (
                    <button type="button" onClick={() => onToggleSection(sec.scope)} className="text-[var(--faserf-accent)] hover:underline">
                      {isExp ? "Less" : `+${sec.overflowItems.length} more`}
                    </button>
                  )}
                </div>
                {secItems.map((uItem) => {
                  const item = uItem.payload;
                  if (!item) return null;
                  const Icon = GROUP_ICON[item.kind];
                  const isActive = activeItemId === item.id;
                  return (
                    <button
                      key={item.id} id={item.id} role="option" aria-selected={isActive} type="button"
                      onClick={() => onChoose(item)}
                      className={`flex w-full items-center justify-between gap-3 rounded-2xl px-3 py-2 text-left text-xs transition ${isActive ? "bg-[color-mix(in_oklch,var(--faserf-accent)_18%,transparent)] text-[var(--faserf-text)]" : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"}`}
                    >
                      <span className="flex min-w-0 items-center gap-2.5">
                        <Icon className="h-3.5 w-3.5 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
                        <span className="min-w-0">
                          <span className="block truncate font-semibold text-[var(--faserf-text)]">{item.title}</span>
                          {item.subtitle && <span className="block truncate text-[11px] text-[var(--faserf-text-subtle)]">{item.subtitle}</span>}
                        </span>
                      </span>
                      <span className="shrink-0 rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-0.5 text-[10px] font-medium">{item.group}</span>
                    </button>
                  );
                })}
              </div>
            );
          })}
          {rankedState.hiddenSections.length > 0 && (
            <button
              type="button" onClick={onToggleHiddenSections}
              className="w-full rounded-xl bg-[var(--faserf-glass-surface-2)] py-1.5 text-[11px] font-semibold text-[var(--faserf-accent)] hover:opacity-90"
            >
              {showHiddenSections ? "Hide extra categories" : `Show ${rankedState.hiddenSections.length} more categories`}
            </button>
          )}
          {inAppChips.length > 0 && (
            <div className="flex flex-wrap gap-1.5 px-1 pt-1">
              {inAppChips.map((chip) => (
                <button
                  key={chip.id} type="button"
                  onClick={() => {
                    const url = (chip.payload as { url?: string } | undefined)?.url;
                    if (url) window.open(url, "_blank", "noopener");
                    onClose();
                  }}
                  className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 text-[11px] font-medium text-[var(--faserf-text)] hover:opacity-85"
                >
                  {chip.title}
                </button>
              ))}
            </div>
          )}
        </>
      )}
    </div>
  );
}
