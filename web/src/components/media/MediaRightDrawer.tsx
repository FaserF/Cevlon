import { X, Trash2, ArrowUp, ArrowDown } from "lucide-react";
import { useMediaPlaybackTime, useMediaPlayer } from "../../media/MediaPlayerContext";
import type { DrawerTab } from "../../media/mediaTypes";
import { AudioLabPanel } from "./AudioLabPanel";
import { useDialogA11y } from "../../lib/useDialogA11y";
import { CodecBadge } from "./CodecBadge";
import { KaraokeLyricsView } from "./KaraokeLyricsView";
import { QueueHistoryDrawerSection } from "./QueueHistoryDrawerSection";

const TABS: ReadonlyArray<{ id: DrawerTab; label: string }> = [
  { id: "queue", label: "Queue" },
  { id: "lyrics", label: "Lyrics" },
  { id: "audiolab", label: "Audio Lab" },
  { id: "info", label: "Track Info" },
];

export function MediaRightDrawer() {
  const mp = useMediaPlayer();
  const { positionSec } = useMediaPlaybackTime();
  const dialogRef = useDialogA11y({ open: mp.drawerOpen, onClose: () => mp.setDrawerOpen(false) });
  if (!mp.drawerOpen) return null;

  return (
    <aside
      ref={dialogRef}
      tabIndex={-1}
      role="dialog"
      aria-modal="true"
      aria-label="Media drawer"
      className="fixed inset-y-0 right-0 z-50 flex w-full max-w-md flex-col border-l border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)]/95 text-[var(--faserf-text)] shadow-2xl backdrop-blur-xl"
    >
      <div className="flex items-center justify-between border-b border-border px-3 py-2.5">
        <div className="flex gap-1">
          {TABS.map((tab) => (
            <button
              key={tab.id}
              type="button"
              onClick={() => mp.openDrawer(tab.id)}
              className={`rounded-lg px-2.5 py-1 text-xs font-medium ${mp.drawerTab === tab.id ? "bg-ok text-on-accent" : "text-text-muted hover:bg-surface-2"}`}
            >
              {tab.label}
            </button>
          ))}
        </div>
        <button type="button" aria-label="Close drawer" onClick={() => mp.setDrawerOpen(false)} className="rounded-lg p-1.5 text-text-muted hover:bg-surface-2 hover:text-text">
          <X className="h-4 w-4" />
        </button>
      </div>

      <div className="flex-1 overflow-y-auto">
        {mp.drawerTab === "queue" && (() => {
          const applyQueueTransform = (fn: (q: typeof mp.queue, activeIdx: number) => typeof mp.queue) => {
            const next = fn(mp.queue, mp.queueIndex);
            const anchor = mp.currentTrack ?? next[0];
            if (anchor) void mp.playTrack(anchor, next);
          };
          return (
          <div className="space-y-2 p-3">
            <div className="flex flex-wrap items-center justify-between gap-1 text-xs text-text-muted">
              <span>{mp.queue.length} track(s)</span>
              <div className="flex flex-wrap gap-1">
                <button
                  type="button"
                  onClick={() => applyQueueTransform((q, idx) => {
                    const activeId = q[idx]?.id;
                    const seen = new Set<string>();
                    return q.filter((t) => {
                      if (t.id === activeId) { seen.add(t.id); return true; }
                      if (seen.has(t.id)) return false;
                      seen.add(t.id);
                      return true;
                    });
                  })}
                  className="rounded-md bg-surface-2/70 px-2 py-1 hover:bg-surface-3/80"
                >Dedupe</button>
                <button
                  type="button"
                  onClick={() => applyQueueTransform((q, idx) => [
                    ...q.slice(0, idx + 1),
                    ...q.slice(idx + 1).sort((a, b) => a.title.localeCompare(b.title)),
                  ])}
                  className="rounded-md bg-surface-2/70 px-2 py-1 hover:bg-surface-3/80"
                >Sort</button>
                <button
                  type="button"
                  onClick={() => applyQueueTransform((q, idx) => [
                    ...q.slice(0, idx + 1),
                    ...q.slice(idx + 1).reverse(),
                  ])}
                  className="rounded-md bg-surface-2/70 px-2 py-1 hover:bg-surface-3/80"
                >Reverse</button>
                <button
                  type="button"
                  onClick={() => applyQueueTransform((q, idx) => {
                    const rest = [...q.slice(idx + 1)];
                    for (let i = rest.length - 1; i > 0; i -= 1) {
                      const j = Math.floor(Math.random() * (i + 1));
                      [rest[i], rest[j]] = [rest[j], rest[i]];
                    }
                    return [...q.slice(0, idx + 1), ...rest];
                  })}
                  className="rounded-md bg-surface-2/70 px-2 py-1 hover:bg-surface-3/80"
                >Shuffle Next</button>
                <button type="button" onClick={mp.clearQueue} className="rounded-md bg-surface-2/70 px-2 py-1 hover:bg-surface-3/80">Clear</button>
              </div>
            </div>
            {mp.queue.map((track, idx) => (
              <div key={`${track.id}-${idx}`} className={`flex items-center gap-2 rounded-xl border px-2.5 py-2 text-xs ${idx === mp.queueIndex ? "border-ok/40 bg-ok-soft" : "border-border bg-surface-2/70"}`}>
                <button type="button" onClick={() => void mp.playTrack(track)} className="min-w-0 flex-1 text-left">
                  <div className="truncate font-semibold text-text">{track.title}</div>
                  <div className="truncate text-text-muted">{track.artist}</div>
                </button>
                <button type="button" aria-label="Move up" disabled={idx === 0} onClick={() => mp.reorderQueue(idx, idx - 1)} className="rounded p-1 hover:bg-surface-2 disabled:opacity-30"><ArrowUp className="h-3.5 w-3.5" /></button>
                <button type="button" aria-label="Move down" disabled={idx === mp.queue.length - 1} onClick={() => mp.reorderQueue(idx, idx + 1)} className="rounded p-1 hover:bg-surface-2 disabled:opacity-30"><ArrowDown className="h-3.5 w-3.5" /></button>
                <button type="button" aria-label="Remove track" onClick={() => mp.removeQueueItem(idx)} className="rounded p-1 text-err hover:bg-err-soft"><Trash2 className="h-3.5 w-3.5" /></button>
              </div>
            ))}
            <QueueHistoryDrawerSection onApplyQueue={(tracks) => { if (tracks[0]) void mp.playTrack(tracks[0], tracks); }} />
          </div>
          );
        })()}

        {mp.drawerTab === "lyrics" && (
          <KaraokeLyricsView
            lines={mp.lyrics.synced}
            positionMs={positionSec * 1000}
            offsetMs={mp.lyricsOffsetMs}
            showRomanization={mp.showRomanization}
            showTranslation={mp.showTranslation}
            onSeekMs={(ms) => mp.seekTo(ms / 1000)}
          />
        )}

        {mp.drawerTab === "audiolab" && (
          <AudioLabPanel
            config={mp.audioLab}
            signalPath={mp.signalPath}
            positionSec={positionSec}
            sleepRemainingSec={mp.sleepRemainingSec}
            onChange={(next) => mp.setAudioLab(next)}
          />
        )}

        {mp.drawerTab === "info" && (() => {
          const isVerified = mp.signalPath.verdict === "lossless_verified" || mp.signalPath.verdict === "high_res_verified";
          const hasCodec = Boolean(mp.signalPath.codec.trim());
          const sampleRateLabel = mp.signalPath.sampleRateHz > 0
            ? `${(mp.signalPath.sampleRateHz / 1000).toFixed(mp.signalPath.sampleRateHz % 1000 === 0 ? 0 : 1)} kHz`
            : "Unknown";
          const verdictText = mp.signalPath.verdict === "unknown"
            ? "Spectral check pending"
            : mp.signalPath.label;
          const providerLabel = mp.currentTrack?.provider?.trim();
          const showBitrateRow = mp.signalPath.bitrateKbps > 0 && (isVerified || !hasCodec);
          return (
            <div className="space-y-3 p-3 text-xs">
              <div className="rounded-xl bg-surface-2/70 p-3">
                <div className="flex items-center justify-between gap-2">
                  <div className="font-semibold text-ok">Signal Path (Stats for Nerds)</div>
                  <CodecBadge
                    codec={mp.signalPath.codec}
                    bitrateKbps={mp.signalPath.bitrateKbps || undefined}
                    lossless={isVerified}
                    provider={providerLabel}
                  />
                </div>
                <div className="mt-2 space-y-1 text-text-muted">
                  {providerLabel && hasCodec && <div>Source: {providerLabel}</div>}
                  <div>Sample Rate: {sampleRateLabel}</div>
                  <div>Bit Depth: {mp.signalPath.bitDepth}-bit</div>
                  {showBitrateRow && <div>Bitrate: {mp.signalPath.bitrateKbps} kbps</div>}
                  <div>Status: {verdictText}</div>
                  <div>Socket: {mp.socketPhase}</div>
                </div>
              </div>
              {mp.trackInfo && (
                <pre className="overflow-x-auto rounded-xl bg-overlay/60 p-3 text-[11px] text-text-muted">
                  {JSON.stringify(mp.trackInfo, null, 2)}
                </pre>
              )}
            </div>
          );
        })()}
      </div>
    </aside>
  );
}
