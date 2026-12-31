import { useEffect, useId, useState } from "react";
import { createPortal } from "react-dom";
import { BarChart3, Clock, Download, X } from "lucide-react";
import { fetchListeningStats, type ListeningStatsSummary, type StatsRangeKey } from "../../media/mediaProApi";
import { formatHoursMinutes } from "../../lib/webUtils";
import { useDialogA11y } from "../../lib/useDialogA11y";

export function buildReplayPosterLines(stats: ListeningStatsSummary, periodLabel: string): string[] {
  const mins = Math.round((stats.total_seconds ?? 0) / 60);
  const topTracks = (stats.top_tracks ?? []).slice(0, 5).map((t, i) => `${i + 1}. ${t.title} — ${t.artist}`);
  const topArtists = (stats.top_artists ?? []).slice(0, 5).map((a, i) => `${i + 1}. ${a.artist}`);
  return [
    periodLabel.toUpperCase(),
    "Your Replay",
    `${mins} min · ${stats.play_count} plays`,
    "TOP TRACKS",
    ...topTracks,
    "TOP ARTISTS",
    ...topArtists,
  ];
}

function resolveDesignToken(name: string, fallback: string): string {
  if (typeof window === "undefined" || typeof document === "undefined") return fallback;
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  return value || fallback;
}

function downloadReplayPoster(stats: ListeningStatsSummary, periodLabel: string) {
  const canvas = document.createElement("canvas");
  canvas.width = 1080;
  canvas.height = 1920;
  const ctx = canvas.getContext("2d");
  if (!ctx) return;

  const bgStart = resolveDesignToken("--faserf-bg", "oklch(0.141 0.005 286)");
  const bgMid = resolveDesignToken("--faserf-surface-2", "oklch(0.21 0.006 286)");
  const accent = resolveDesignToken("--faserf-accent", "oklch(0.75 0.14 230)");
  const textPrimary = resolveDesignToken("--faserf-text", "oklch(0.985 0 0)");
  const textMuted = resolveDesignToken("--faserf-text-muted", "oklch(0.712 0.012 286)");

  const grad = ctx.createLinearGradient(0, 0, 1080, 1920);
  grad.addColorStop(0, bgStart);
  grad.addColorStop(0.5, bgMid);
  grad.addColorStop(1, bgStart);
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, 1080, 1920);

  let y = 180;
  ctx.fillStyle = accent;
  ctx.font = "bold 44px system-ui, sans-serif";
  ctx.fillText(periodLabel.toUpperCase(), 84, y);
  y += 110;
  ctx.fillStyle = textPrimary;
  ctx.font = "bold 96px system-ui, sans-serif";
  ctx.fillText("Your Replay", 84, y);
  y += 96;
  ctx.fillStyle = textPrimary;
  ctx.font = "40px system-ui, sans-serif";
  ctx.fillText(`${Math.round((stats.total_seconds ?? 0) / 60)} min · ${stats.play_count} plays`, 84, y);
  y += 120;

  ctx.fillStyle = accent;
  ctx.font = "bold 42px system-ui, sans-serif";
  ctx.fillText("TOP TRACKS", 84, y);
  y += 64;
  ctx.fillStyle = textPrimary;
  ctx.font = "36px system-ui, sans-serif";
  (stats.top_tracks ?? []).slice(0, 5).forEach((t, i) => {
    ctx.fillText(`${i + 1}. ${t.title}`.slice(0, 38), 84, y);
    y += 60;
  });
  y += 70;
  ctx.fillStyle = accent;
  ctx.font = "bold 42px system-ui, sans-serif";
  ctx.fillText("TOP ARTISTS", 84, y);
  y += 64;
  ctx.fillStyle = textPrimary;
  ctx.font = "36px system-ui, sans-serif";
  (stats.top_artists ?? []).slice(0, 5).forEach((a, i) => {
    ctx.fillText(`${i + 1}. ${a.artist}`.slice(0, 38), 84, y);
    y += 60;
  });
  ctx.fillStyle = textMuted;
  ctx.font = "32px system-ui, sans-serif";
  ctx.fillText("Cevlon Music Hub", 84, 1824);

  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `cevlon-replay-${periodLabel.toLowerCase().replace(/\s+/g, "-")}.png`;
  link.click();
}

const RANGES: Array<{ key: StatsRangeKey; label: string }> = [
  { key: "today", label: "Today" },
  { key: "7d", label: "7 days" },
  { key: "30d", label: "30 days" },
  { key: "year", label: "Year" },
  { key: "all_time", label: "All time" },
];

export function ListeningStatsModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const titleId = useId();
  const [range, setRange] = useState<StatsRangeKey>("30d");
  const [stats, setStats] = useState<ListeningStatsSummary | null>(null);

  useEffect(() => {
    if (!open) return;
    void fetchListeningStats(range)
      .then(setStats)
      .catch(() => setStats(null));
  }, [open, range]);

  const dialogRef = useDialogA11y({ open, onClose });

  if (!open || typeof document === "undefined") return null;

  return createPortal(
    <div
      ref={dialogRef}
      tabIndex={-1}
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-overlay p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-2xl rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-6 text-[var(--faserf-text)] shadow-2xl backdrop-blur-2xl"
      >
        <div className="mb-4 flex items-center justify-between">
          <div className="flex items-center gap-2">
            <BarChart3 className="h-5 w-5 text-[var(--faserf-accent)]" />
            <h2 id={titleId} className="text-lg font-bold">Listening Stats</h2>
          </div>
          <div className="flex items-center gap-2">
            {stats && (
              <button
                type="button"
                onClick={() => downloadReplayPoster(stats, RANGES.find((r) => r.key === range)?.label ?? range)}
                className="flex items-center gap-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1.5 text-xs font-semibold hover:bg-[var(--faserf-surface-2)]"
              >
                <Download className="h-3.5 w-3.5" /> Poster
              </button>
            )}
            <button type="button" onClick={onClose} className="rounded-full p-2 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]" aria-label="Close stats">
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>

        <div className="mb-5 flex flex-wrap gap-2">
          {RANGES.map((r) => (
            <button
              key={r.key}
              type="button"
              onClick={() => setRange(r.key)}
              className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                range === r.key
                  ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                  : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"
              }`}
            >
              {r.label}
            </button>
          ))}
        </div>

        <div className="mb-5 grid grid-cols-2 gap-3">
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface-2)] p-4">
            <div className="text-xs text-[var(--faserf-text-muted)]">Total plays</div>
            <div className="mt-1 text-2xl font-bold">{stats?.play_count ?? 0}</div>
          </div>
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface-2)] p-4">
            <div className="flex items-center gap-1 text-xs text-[var(--faserf-text-muted)]">
              <Clock className="h-3.5 w-3.5" /> Listening time
            </div>
            <div className="mt-1 text-2xl font-bold">{formatHoursMinutes(stats?.total_seconds ?? 0)}</div>
          </div>
        </div>

        <div className="grid gap-4 sm:grid-cols-2">
          <div>
            <h3 className="mb-2 text-xs font-bold uppercase tracking-wider text-[var(--faserf-text-muted)]">Top Tracks</h3>
            <ul className="space-y-1.5">
              {(stats?.top_tracks ?? []).slice(0, 6).map((t) => (
                <li key={t.id} className="flex items-center justify-between rounded-xl bg-[var(--faserf-surface-2)] px-3 py-2 text-xs">
                  <span className="truncate font-medium">{t.title}</span>
                  <span className="ml-2 shrink-0 text-[var(--faserf-text-muted)]">{t.plays}×</span>
                </li>
              ))}
              {(!stats || stats.top_tracks.length === 0) && (
                <li className="text-xs text-[var(--faserf-text-muted)]">No plays recorded yet.</li>
              )}
            </ul>
          </div>
          <div>
            <h3 className="mb-2 text-xs font-bold uppercase tracking-wider text-[var(--faserf-text-muted)]">Top Artists</h3>
            <ul className="space-y-1.5">
              {(stats?.top_artists ?? []).slice(0, 6).map((a) => (
                <li key={a.artist} className="flex items-center justify-between rounded-xl bg-[var(--faserf-surface-2)] px-3 py-2 text-xs">
                  <span className="truncate font-medium">{a.artist}</span>
                  <span className="ml-2 shrink-0 text-[var(--faserf-text-muted)]">{a.plays}×</span>
                </li>
              ))}
            </ul>
          </div>
        </div>
      </div>
    </div>,
    document.body,
  );
}
