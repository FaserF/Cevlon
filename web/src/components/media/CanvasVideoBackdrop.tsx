// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { apiFetch } from "../../lib/api";
import { loadPreloadSettings } from "../../media/musicParityKit";
import type { KaraokeLine } from "./KaraokeLyricsView";

interface CanvasBackdropProps {
  enabled: boolean;
  trackId: string;
  title: string;
  artist: string;
  provider?: string;
}

export function CanvasVideoBackdrop({ enabled, trackId, title, artist, provider = "" }: CanvasBackdropProps) {
  const [canvasUrl, setCanvasUrl] = useState("");
  const [ready, setReady] = useState(false);

  useEffect(() => {
    let active = true;
    setReady(false);
    setCanvasUrl("");
    if (!enabled || !trackId) return () => { active = false; };
    const qs = new URLSearchParams({ track_id: trackId, title, artist, provider });
    void apiFetch(`/api/v1/music/canvas?${qs.toString()}`)
      .then((res) => (res.ok ? res.json() : null))
      .then((data: { found?: boolean; canvas_url?: string } | null) => {
        if (!active) return;
        if (data?.found && data.canvas_url && data.canvas_url.startsWith("https://")) {
          setCanvasUrl(data.canvas_url);
        }
      })
      .catch(() => undefined);
    return () => { active = false; };
  }, [enabled, trackId, title, artist, provider]);

  if (!enabled || !canvasUrl) return null;
  return (
    <video
      src={canvasUrl}
      muted
      loop
      autoPlay
      playsInline
      onCanPlay={() => setReady(true)}
      className={`pointer-events-none absolute inset-0 h-full w-full object-cover transition-all duration-700 ease-out ${
        ready ? "scale-100 opacity-65" : "scale-105 opacity-0"
      }`}
    />
  );
}

export function MiniSyncedLyricLine({ lines, positionMs }: { lines: KaraokeLine[]; positionMs: number }) {
  if (!lines.length) return null;
  const fontSize = loadPreloadSettings().miniLyricSizePx;
  let active = "";
  for (const line of lines) {
    if (line.start_ms <= positionMs) active = line.original;
    else break;
  }
  if (!active.trim()) return null;
  return (
    <div
      style={{ fontSize: `${fontSize}px` }}
      className="truncate text-center font-medium text-[var(--faserf-text)]/90 transition-opacity duration-200"
    >
      {active}
    </div>
  );
}
