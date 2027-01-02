// SPDX-License-Identifier: GPL-3.0-only
import { useState, type KeyboardEvent } from "react";
import { formatDurationSec } from "../../media/videoTypes";

export interface CinemaChapterMarker {
  title: string;
  startSec: number;
}

export interface CinemaScrubTimelineProps {
  currentSec: number;
  durationSec: number;
  backdropUrl?: string | null;
  chapters: CinemaChapterMarker[];
  onSeek: (sec: number) => void;
}

export function CinemaScrubTimeline({
  currentSec,
  durationSec,
  backdropUrl,
  chapters,
  onSeek,
}: CinemaScrubTimelineProps) {
  const [hoverTime, setHoverTime] = useState<{ pct: number; sec: number } | null>(null);
  if (durationSec <= 0) return null;

  const seekStep = 10;
  const handleKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === "ArrowRight") {
      e.preventDefault();
      onSeek(Math.min(durationSec, currentSec + seekStep));
    } else if (e.key === "ArrowLeft") {
      e.preventDefault();
      onSeek(Math.max(0, currentSec - seekStep));
    } else if (e.key === "Home") {
      e.preventDefault();
      onSeek(0);
    } else if (e.key === "End") {
      e.preventDefault();
      onSeek(durationSec);
    }
  };

  return (
    <div className="relative pt-1">
      {hoverTime && (
        <div
          className="pointer-events-none absolute -top-14 z-10 -translate-x-1/2 overflow-hidden rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-1 shadow-lg"
          style={{ left: `${Math.min(92, Math.max(8, hoverTime.pct))}%` }}
        >
          {backdropUrl && (
            <img src={backdropUrl} alt="" className="h-8 w-16 rounded object-cover opacity-85" />
          )}
          <div className="text-center font-mono text-[10px] text-[var(--faserf-text)]">
            {formatDurationSec(hoverTime.sec)}
          </div>
        </div>
      )}
      <div
        role="slider"
        aria-label="Cinema scrub timeline"
        aria-valuemin={0}
        aria-valuemax={Math.round(durationSec)}
        aria-valuenow={Math.round(currentSec)}
        aria-valuetext={`${formatDurationSec(currentSec)} of ${formatDurationSec(durationSec)}`}
        tabIndex={0}
        onKeyDown={handleKeyDown}
        onMouseMove={(e) => {
          const rect = e.currentTarget.getBoundingClientRect();
          const pct = Math.min(100, Math.max(0, ((e.clientX - rect.left) / rect.width) * 100));
          setHoverTime({ pct, sec: (pct / 100) * durationSec });
        }}
        onMouseLeave={() => setHoverTime(null)}
        onClick={(e) => {
          const rect = e.currentTarget.getBoundingClientRect();
          const frac = Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width));
          onSeek(frac * durationSec);
        }}
        className="relative h-3 cursor-pointer overflow-hidden rounded-full bg-[var(--faserf-glass-surface-2)] outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        <div
          className="h-full bg-[var(--faserf-accent)]"
          style={{ width: `${Math.min(100, (currentSec / durationSec) * 100)}%` }}
        />
        {chapters.map((ch, idx) => (
          <span
            key={`${ch.startSec}-${idx}`}
            title={`${ch.title} (${formatDurationSec(ch.startSec)})`}
            className="pointer-events-none absolute top-0 h-full w-0.5 bg-[var(--faserf-text)]/60"
            style={{ left: `${Math.min(99, (ch.startSec / durationSec) * 100)}%` }}
          />
        ))}
      </div>
      <div className="mt-1 flex justify-between font-mono text-[10px] text-[var(--faserf-text-muted)]">
        <span>{formatDurationSec(currentSec)}</span>
        <span>{formatDurationSec(durationSec)}</span>
      </div>
    </div>
  );
}
