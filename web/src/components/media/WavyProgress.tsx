import { useMemo, type KeyboardEvent } from "react";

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
  ariaLabel?: string;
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

const KEY_SEEK_STEP = 0.05;

/** Interactive sound-wave scrubber with optional inline skip segments. */
export function WavyProgress({
  progress,
  playing = false,
  seed = "track",
  segments = [],
  ariaLabel = "Playback progress",
  onSeek,
}: WavyProgressProps) {
  const clamped = Math.max(0, Math.min(1, Number.isFinite(progress) ? progress : 0));
  const pct = clamped * 100;
  const bars = useMemo(() => buildBars(seed, 48), [seed]);

  const handleKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (!onSeek) return;
    if (e.key === "ArrowRight" || e.key === "ArrowUp") {
      e.preventDefault();
      onSeek(Math.min(1, clamped + KEY_SEEK_STEP));
    } else if (e.key === "ArrowLeft" || e.key === "ArrowDown") {
      e.preventDefault();
      onSeek(Math.max(0, clamped - KEY_SEEK_STEP));
    } else if (e.key === "Home") {
      e.preventDefault();
      onSeek(0);
    } else if (e.key === "End") {
      e.preventDefault();
      onSeek(1);
    }
  };

  return (
    <div
      role="slider"
      tabIndex={0}
      aria-label={ariaLabel}
      aria-valuemin={0}
      aria-valuemax={100}
      aria-valuenow={Math.round(pct)}
      onKeyDown={handleKeyDown}
      onClick={(e) => {
        if (!onSeek) return;
        const rect = e.currentTarget.getBoundingClientRect();
        if (rect.width <= 0) return;
        onSeek(Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)));
      }}
      className="relative flex h-9 w-full cursor-pointer items-center gap-[2px] rounded-md select-none focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
    >
      {bars.map((amp, idx) => {
        const ratio = idx / bars.length;
        const played = ratio <= clamped;
        const seg = segments.find((s) => ratio >= s.startRatio && ratio <= s.endRatio);
        const bg = seg ? seg.color ?? "var(--faserf-warn, #d97706)" : played ? "var(--faserf-accent)" : "var(--faserf-border-strong)";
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
      <div
        className="pointer-events-none absolute top-0 bottom-0 w-0.5 -translate-x-1/2 rounded-full bg-[var(--faserf-text)] shadow-[0_0_8px_var(--faserf-accent)]"
        style={{ left: `${pct}%` }}
      />
    </div>
  );
}
