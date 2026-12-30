// SPDX-License-Identifier: GPL-3.0-only
import { Clock, Play, Plus, Sparkles } from "lucide-react";
import {
  formatDurationSec,
  getDisplayVideoThumbnail,
  getDisplayVideoTitle,
  type VideoItem,
  type VideoSettingsConfig,
} from "../../media/videoTypes";
import type { TvPreviewDwellMode } from "../../lib/uiCoreContracts";
import { TvInlinePreviewCard } from "./TvInlinePreviewCard";

export interface VideoGridCardProps {
  item: VideoItem;
  settings: VideoSettingsConfig;
  saved: boolean;
  isTv?: boolean;
  watchedRatio?: number;
  tvPreviewEnabled?: boolean;
  tvPreviewDwellMode?: TvPreviewDwellMode;
  tvPreviewMaxHeight?: number;
  onTvActivate?: (continueUrl: string, startMs: number, isTrailer: boolean) => void;
  onOpen: (item: VideoItem) => void;
  onToggleWatchLater: (item: VideoItem) => void;
  onEnqueue: (item: VideoItem) => void;
}

export function VideoGridCard({
  item,
  settings,
  saved,
  isTv = false,
  watchedRatio = 0,
  tvPreviewEnabled = true,
  tvPreviewDwellMode = "normal",
  tvPreviewMaxHeight = 720,
  onTvActivate,
  onOpen,
  onToggleWatchLater,
  onEnqueue,
}: VideoGridCardProps) {
  const title = getDisplayVideoTitle(item, settings);
  const thumb = getDisplayVideoThumbnail(item, settings);
  const thumbnailButton = (
    <button type="button" onClick={() => onOpen(item)} aria-label={`Play ${title}`} className="relative aspect-video w-full overflow-hidden bg-surface-2 text-left">
      {thumb && <img src={thumb} alt="" className="h-full w-full object-cover transition duration-300 group-hover:scale-105" />}
      <span className="absolute bottom-1.5 right-1.5 rounded bg-black/80 px-1.5 py-0.5 font-mono text-[10px] text-white">
        {item.is_live ? "LIVE" : item.is_short ? "SHORT" : formatDurationSec(item.duration_ms / 1000)}
      </span>
      {settings.deArrowEnabled && item.dearrow?.title && (
        <span className="absolute left-1.5 top-1.5 flex items-center gap-0.5 rounded bg-accent/85 px-1.5 py-0.5 text-[9px] font-semibold text-on-accent">
          <Sparkles className="h-2.5 w-2.5" /> DeArrow
        </span>
      )}
      {watchedRatio > 0.02 && (
        <span aria-hidden="true" className="absolute inset-x-0 bottom-0 h-1 bg-black/50">
          <span className="block h-full bg-err" style={{ width: `${Math.min(100, Math.round(watchedRatio * 100))}%` }} />
        </span>
      )}
    </button>
  );
  return (
    <article className="group flex flex-col overflow-hidden rounded-xl border border-border bg-surface transition hover:border-ok/40 hover:bg-surface-2">
      {isTv ? (
        <TvInlinePreviewCard
          id={item.video_id}
          sourcePlugin="video-hub"
          deepLink={`#video?id=${encodeURIComponent(item.video_id)}`}
          isTv={true}
          enabled={tvPreviewEnabled}
          dwellMode={tvPreviewDwellMode}
          maxHeight={tvPreviewMaxHeight}
          posterUrl={thumb}
          onActivate={(continueUrl, startMs, isTrailer) => {
            if (onTvActivate) onTvActivate(continueUrl, startMs, isTrailer);
            else onOpen(item);
          }}
        >
          {thumbnailButton}
        </TvInlinePreviewCard>
      ) : (
        thumbnailButton
      )}
      <div className="flex flex-1 flex-col justify-between gap-2 p-2.5 text-xs">
        <div className="space-y-0.5">
          <button type="button" onClick={() => onOpen(item)} className="line-clamp-2 text-left font-semibold text-text hover:text-ok">
            {title}
          </button>
          <div className="truncate text-[11px] text-text-muted">{item.channel_name}</div>
        </div>
        <div className="flex items-center gap-1.5 text-[10px]">
          <button type="button" onClick={() => onOpen(item)} className="flex items-center gap-1 rounded-lg bg-ok px-2 py-1 font-semibold text-on-accent">
            <Play className="h-3 w-3" /> Play
          </button>
          <button type="button" onClick={() => onToggleWatchLater(item)} aria-label={saved ? `Remove ${title} from Watch Later` : `Save ${title} to Watch Later`} aria-pressed={saved} className={`rounded-lg px-2 py-1 ${saved ? "bg-ok-soft text-ok" : "bg-surface-2 text-text hover:bg-surface-3"}`}>
            <Clock className="h-3 w-3" aria-hidden="true" />
          </button>
          <button type="button" onClick={() => onEnqueue(item)} aria-label={`Queue ${title}`} className="rounded-lg bg-surface-2 px-2 py-1 text-text hover:bg-surface-3">
            <Plus className="h-3 w-3" />
          </button>
        </div>
      </div>
    </article>
  );
}
