// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { Download, Minus, Plus } from "lucide-react";
import type { LyricsDisplayStyle } from "../../media/mediaProApi";

export interface KaraokeSyllable {
  text: string;
  start_ms: number;
  end_ms: number;
}

export interface KaraokeLine {
  start_ms: number;
  end_ms: number;
  original: string;
  romanization?: string;
  translation?: string;
  vocalist?: "left" | "right" | "both";
  syllables?: KaraokeSyllable[];
}

export interface KaraokeLyricsViewProps {
  lines: ReadonlyArray<KaraokeLine>;
  positionMs: number;
  offsetMs?: number;
  styleMode?: LyricsDisplayStyle;
  showRomanization?: boolean;
  showTranslation?: boolean;
  duetMode?: boolean;
  exportHref?: string;
  sourceProvider?: string;
  onChangeSource?: (provider: string) => void;
  onOffsetChange?: (nextOffsetMs: number) => void;
  onStyleChange?: (next: LyricsDisplayStyle) => void;
  onSeekMs?: (ms: number) => void;
}

/**
 * Multi-style synced lyrics view (Classic / Spicy / Karaoke word-by-word fill)
 * with duet alignment, inline ±ms sync offset controls, romanization, translation, and .lrc export.
 */
export function KaraokeLyricsView({
  lines,
  positionMs,
  offsetMs = 0,
  styleMode = "spicy",
  showRomanization = true,
  showTranslation = true,
  duetMode = false,
  exportHref,
  sourceProvider = "auto",
  onChangeSource,
  onOffsetChange,
  onStyleChange,
  onSeekMs,
}: KaraokeLyricsViewProps) {
  const [localStyle, setLocalStyle] = useState<LyricsDisplayStyle>(styleMode);
  const [userScrolling, setUserScrolling] = useState(false);
  const scrollTimerRef = useRef<number | null>(null);
  const effectiveStyle = onStyleChange ? styleMode : localStyle;
  const effectivePos = positionMs + offsetMs;
  const activeIdx = lines.findIndex((line) => effectivePos >= line.start_ms && effectivePos < line.end_ms);
  const activeRef = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    if (activeIdx < 0 || userScrolling) return;
    const el = activeRef.current;
    if (el && typeof el.scrollIntoView === "function") {
      el.scrollIntoView({ block: "center", behavior: "smooth" });
    }
  }, [activeIdx, userScrolling]);

  useEffect(() => {
    return () => {
      if (scrollTimerRef.current !== null) window.clearTimeout(scrollTimerRef.current);
    };
  }, []);

  const markManualScroll = () => {
    setUserScrolling(true);
    if (scrollTimerRef.current !== null) window.clearTimeout(scrollTimerRef.current);
    scrollTimerRef.current = window.setTimeout(() => setUserScrolling(false), 3500);
  };

  const selectStyle = (next: LyricsDisplayStyle) => {
    setLocalStyle(next);
    onStyleChange?.(next);
  };

  return (
    <div className="flex flex-col gap-3 px-2 py-4">
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] px-3 py-1.5 text-[11px]">
        <div className="flex gap-1">
          {(["classic", "spicy", "karaoke"] as const).map((mode) => (
            <button
              key={mode}
              type="button"
              onClick={() => selectStyle(mode)}
              className={`rounded-full px-2.5 py-0.5 capitalize transition ${
                effectiveStyle === mode
                  ? "bg-[var(--faserf-accent)] font-semibold text-on-accent"
                  : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              }`}
            >
              {mode}
            </button>
          ))}
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          {onChangeSource && (
            <select
              aria-label="Lyrics source"
              value={sourceProvider}
              onChange={(e) => onChangeSource(e.target.value)}
              className="rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-2 py-0.5 text-[10px] text-[var(--faserf-text)]"
            >
              <option value="auto">Auto</option>
              <option value="lrclib">LRCLIB</option>
              <option value="netease">NetEase</option>
              <option value="custom">Custom</option>
            </select>
          )}
          {onOffsetChange && (
            <>
              <button
                type="button"
                aria-label="Offset minus 100ms"
                onClick={() => onOffsetChange(offsetMs - 100)}
                className="rounded-full bg-[var(--faserf-glass-surface-2)] p-1 hover:bg-[var(--faserf-glass-surface-3)]"
              >
                <Minus className="h-3 w-3" />
              </button>
              <span className="min-w-[48px] text-center font-mono text-[10px] text-[var(--faserf-text-muted)]">
                {offsetMs >= 0 ? `+${offsetMs}` : offsetMs}ms
              </span>
              <button
                type="button"
                aria-label="Offset plus 100ms"
                onClick={() => onOffsetChange(offsetMs + 100)}
                className="rounded-full bg-[var(--faserf-glass-surface-2)] p-1 hover:bg-[var(--faserf-glass-surface-3)]"
              >
                <Plus className="h-3 w-3" />
              </button>
            </>
          )}
          {exportHref && (
            <a
              href={exportHref}
              className="rounded-full bg-[var(--faserf-glass-surface-2)] p-1 hover:bg-[var(--faserf-glass-surface-3)]"
              title="Export .lrc"
              aria-label="Export LRC"
            >
              <Download className="h-3 w-3" />
            </a>
          )}
        </div>
      </div>

      {lines.length === 0 ? (
        <div className="px-4 py-14 text-center text-sm text-[var(--faserf-text-muted)]">
          No synced lyrics available for this track.
        </div>
      ) : (
        <div
          onWheel={markManualScroll}
          onTouchMove={markManualScroll}
          className="flex flex-col gap-4 py-2"
        >
          {lines.map((line, idx) => {
            const active = idx === activeIdx;
            const distance = activeIdx >= 0 ? Math.abs(idx - activeIdx) : 1;
            const isRightVocal =
              duetMode &&
              (line.vocalist === "right" || (!line.vocalist && idx % 2 === 1));
            const distantClass =
              effectiveStyle === "classic"
                ? active
                  ? "text-[var(--faserf-text)] opacity-100"
                  : "text-[var(--faserf-text-muted)] opacity-55"
                : active
                  ? "scale-[1.02] text-[var(--faserf-text)] opacity-100 blur-0"
                  : distance >= 3 && !userScrolling
                    ? "text-[var(--faserf-text-muted)] opacity-35 blur-[0.6px] hover:opacity-80 hover:blur-0"
                    : "text-[var(--faserf-text-muted)] opacity-60 hover:opacity-90";

            return (
              <button
                key={`${line.start_ms}-${idx}`}
                ref={active ? activeRef : undefined}
                type="button"
                onClick={() => onSeekMs?.(line.start_ms)}
                className={`rounded-2xl px-3.5 py-2 transition-all duration-300 ease-out ${
                  isRightVocal ? "origin-right self-end text-right" : "origin-left self-start text-left"
                } ${distantClass}`}
              >
                <div
                  className={`font-bold leading-tight tracking-tight ${
                    active
                      ? "text-2xl sm:text-3xl [text-shadow:0_0_28px_color-mix(in_oklch,var(--faserf-accent)_35%,transparent)]"
                      : "text-lg sm:text-2xl"
                  }`}
                >
                  {effectiveStyle === "karaoke" && line.syllables && line.syllables.length > 0 ? (
                    <span className="inline-flex flex-wrap gap-x-1.5">
                      {line.syllables.map((s, si) => {
                        const sEnd = s.end_ms > s.start_ms ? s.end_ms : s.start_ms + 320;
                        const pct = Math.max(0, Math.min(100, ((effectivePos - s.start_ms) / Math.max(1, sEnd - s.start_ms)) * 100));
                        const edge = Math.min(100, pct + 14);
                        return (
                          <span
                            key={`${s.start_ms}-${si}`}
                            style={{
                              backgroundImage: `linear-gradient(90deg, var(--faserf-accent) 0%, var(--faserf-accent) ${pct}%, color-mix(in oklch, var(--faserf-text-muted) 58%, transparent) ${edge}%, color-mix(in oklch, var(--faserf-text-muted) 58%, transparent) 100%)`,
                              WebkitBackgroundClip: "text",
                              backgroundClip: "text",
                              color: "transparent",
                            }}
                          >
                            {s.text}
                          </span>
                        );
                      })}
                    </span>
                  ) : (
                    line.original
                  )}
                </div>
                {showRomanization && line.romanization && (
                  <div className={`mt-1 text-xs font-medium tracking-wide ${active ? "text-[var(--faserf-accent)]" : "text-[var(--faserf-text-subtle)]"}`}>
                    {line.romanization}
                  </div>
                )}
                {showTranslation && line.translation && (
                  <div className="mt-0.5 text-sm font-medium text-[var(--faserf-text-muted)]">{line.translation}</div>
                )}
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
