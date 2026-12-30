import { useMemo } from "react";

export interface WavyProgressSegment {
  startRatio: number;
  endRatio: number;
  color?: string;
}

export interface WavyProgressProps {
  progress: number;
  playing?: boolean;
  seed?: string;
  segments?: WavyProgressSegment[];
  abStartRatio?: number | null;
  abEndRatio?: number | null;
  onNudgeAbStart?: (deltaSec: number) => void;
  onNudgeAbEnd?: (deltaSec: number) => void;
  onSeek?: (ratio: number) => void;
}

function buildBars(seed: string, count: number): number[] {
  let hash = 2166136261;
  for (let i = 0; i < seed.length; i += 1) {
    hash ^= seed.charCodeAt(i);
    hash = Math.imul(hash, 16777619);
  }
  const bars: number[] = [];
  for (let i = 0; i < count; i += 1) {
    const phase = i / Math.max(1, count - 1);
    const envelope = 0.42 + 0.52 * Math.sin(phase * Math.PI);
    const detail = Math.abs(Math.sin(i * 1.31 + ((hash >>> 0) % 97) * 0.13));
    bars.push(Math.max(0.18, Math.min(1, envelope * (0.45 + 0.55 * detail))));
  }
  return bars;
}

/** Interactive sound-wave scrubber with optional inline skip segments. */
export function WavyProgress({
  progress,
  playing = false,
  seed = "track",
  segments = [],
  abStartRatio = null,
  abEndRatio = null,
  onNudgeAbStart,
  onNudgeAbEnd,
  onSeek,
}: WavyProgressProps) {
  const clamped = Math.max(0, Math.min(1, Number.isFinite(progress) ? progress : 0));
  const pct = clamped * 100;
  const bars = useMemo(() => buildBars(seed, 48), [seed]);
  const hasAb = abStartRatio !== null || abEndRatio !== null;

  const handleSeekRatio = (next: number) => {
    if (!onSeek) return;
    onSeek(Math.max(0, Math.min(1, next)));
  };

  return (
    <div className="w-full space-y-1">
      <div
        role="slider"
        tabIndex={onSeek ? 0 : -1}
        aria-label="Playback progress"
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={Math.round(pct)}
        onKeyDown={(e) => {
          if (!onSeek) return;
          const step = 0.05;
          if (e.key === "ArrowRight" || e.key === "ArrowUp") {
            e.preventDefault();
            handleSeekRatio(clamped + step);
          } else if (e.key === "ArrowLeft" || e.key === "ArrowDown") {
            e.preventDefault();
            handleSeekRatio(clamped - step);
          } else if (e.key === "Home") {
            e.preventDefault();
            handleSeekRatio(0);
          } else if (e.key === "End") {
            e.preventDefault();
            handleSeekRatio(1);
          }
        }}
        onClick={(e) => {
          if (!onSeek) return;
          const rect = e.currentTarget.getBoundingClientRect();
          if (rect.width <= 0) return;
          handleSeekRatio((e.clientX - rect.left) / rect.width);
        }}
        className="relative flex h-9 w-full cursor-pointer items-center gap-[2px] rounded-md select-none focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        {abStartRatio !== null && abEndRatio !== null && abEndRatio > abStartRatio && (
          <div
            aria-hidden="true"
            className="pointer-events-none absolute top-0 bottom-0 rounded bg-[var(--faserf-accent)]/20 ring-1 ring-[var(--faserf-accent)]/50"
            style={{
              left: `${Math.max(0, Math.min(100, abStartRatio * 100))}%`,
              width: `${Math.max(1, (Math.min(1, abEndRatio) - Math.max(0, abStartRatio)) * 100)}%`,
            }}
          />
        )}
        {bars.map((amp, idx) => {
          const ratio = idx / bars.length;
          const played = ratio <= clamped;
          const seg = segments.find((s) => ratio >= s.startRatio && ratio <= s.endRatio);
          const bg = seg ? seg.color ?? "var(--faserf-warn)" : played ? "var(--faserf-accent)" : "var(--faserf-border-strong)";
          return (
            <span
              key={idx}
              className={`flex-1 rounded-full transition-[background-color,height] duration-150 ${
                playing && played ? "motion-safe:opacity-100" : ""
              }`}
              style={{
                height: `${Math.round(amp * 100)}%`,
                backgroundColor: bg,
              }}
            />
          );
        })}
        {abStartRatio !== null && (
          <div
            aria-label="Loop point A"
            className="pointer-events-none absolute top-0 bottom-0 w-0.5 -translate-x-1/2 bg-[var(--faserf-accent)]"
            style={{ left: `${Math.max(0, Math.min(100, abStartRatio * 100))}%` }}
          />
        )}
        {abEndRatio !== null && (
          <div
            aria-label="Loop point B"
            className="pointer-events-none absolute top-0 bottom-0 w-0.5 -translate-x-1/2 bg-[var(--faserf-accent)]"
            style={{ left: `${Math.max(0, Math.min(100, abEndRatio * 100))}%` }}
          />
        )}
        <div
          className="pointer-events-none absolute top-0 bottom-0 w-0.5 -translate-x-1/2 rounded-full bg-text shadow-2"
          style={{ left: `${pct}%` }}
        />
      </div>
      {hasAb && (onNudgeAbStart || onNudgeAbEnd) && (
        <div className="flex items-center justify-between gap-2 text-[10px] text-[var(--faserf-text-muted)]">
          <div className="flex items-center gap-1">
            {onNudgeAbStart && abStartRatio !== null && (
              <>
                <span className="font-semibold text-[var(--faserf-accent)]">A</span>
                <button type="button" onClick={() => onNudgeAbStart(-1)} className="rounded bg-surface-2 px-1.5 py-0.5 hover:bg-surface-3">-1s</button>
                <button type="button" onClick={() => onNudgeAbStart(1)} className="rounded bg-surface-2 px-1.5 py-0.5 hover:bg-surface-3">+1s</button>
              </>
            )}
          </div>
          <div className="flex items-center gap-1">
            {onNudgeAbEnd && abEndRatio !== null && (
              <>
                <span className="font-semibold text-[var(--faserf-accent)]">B</span>
                <button type="button" onClick={() => onNudgeAbEnd(-1)} className="rounded bg-surface-2 px-1.5 py-0.5 hover:bg-surface-3">-1s</button>
                <button type="button" onClick={() => onNudgeAbEnd(1)} className="rounded bg-surface-2 px-1.5 py-0.5 hover:bg-surface-3">+1s</button>
              </>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
