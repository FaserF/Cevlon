// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useRef, useState } from "react";
import {
  Activity,
  Bookmark,
  Captions,
  Cast,
  Clock,
  Disc3,
  FastForward,
  Maximize2,
  Pause,
  PictureInPicture2,
  Play,
  Plus,
  SkipForward,
  Sparkles,
  ThumbsDown,
  ThumbsUp,
  Undo2,
  Volume2,
} from "lucide-react";
import {
  SPONSOR_CATEGORY_META,
  evaluateSponsorSegment,
  formatDurationSec,
  getDisplayVideoThumbnail,
  getDisplayVideoTitle,
  type SponsorSegment,
  type VideoBookmark,
  type VideoComment,
  type VideoItem,
  type VideoResolveResponse,
  type VideoSettingsConfig,
} from "../../media/videoTypes";
import { VideoInfoTabs } from "./VideoInfoTabs";
import { EpisodeTitleCard, NetflixUpNextOverlay, SkipMarkerPill } from "./NetflixUpNextOverlay";
import { useSeamlessVideoPlayer } from "../../media/useSeamlessVideoPlayer";
import type { SkipMarker } from "../../media/seamlessTransitionEngine";
import {
  useAdaptiveMediaAttach,
  useVideoPlayerShortcuts,
  type AdaptiveMediaSource,
} from "./useVideoPlayerMedia";

export interface VideoPlayerPanelProps {
  video: VideoItem;
  resolved: VideoResolveResponse | null;
  loading: boolean;
  comments: VideoComment[];
  bookmarks: VideoBookmark[];
  queue: VideoItem[];
  inWatchLater: boolean;
  settings: VideoSettingsConfig;
  initialPositionSec?: number;
  startMs?: number;
  onAddBookmark: (positionSec: number, label: string) => void;
  onDeleteBookmark: (bookmarkId: string) => void;
  onToggleWatchLater: (video: VideoItem) => void;
  onEnqueue: (video: VideoItem) => void;
  onPlayQueueItem: (video: VideoItem) => void;
  onRemoveQueueItem: (videoId: string) => void;
  onListenInMusic?: (positionSec: number) => void;
  onCast?: () => void;
  onProgress?: (positionSec: number) => void;
}

const SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3];

export function selectAdaptiveVideoSource(
  resolved: VideoResolveResponse | null,
  hasHlsSupport: boolean,
  hasDashSupport: boolean,
): AdaptiveMediaSource {
  if (!resolved) return { url: "", kind: "none" };
  const dashUrl = resolved.dash_manifest_url || resolved.manifest_url || "";
  const hlsUrl = resolved.hls_manifest_url || resolved.hls_url || "";
  if (dashUrl && hasDashSupport) return { url: dashUrl, kind: "dash" };
  if (hlsUrl && hasHlsSupport) return { url: hlsUrl, kind: "hls" };
  const rawLower = (resolved.stream_url || "").toLowerCase();
  const isIpBound =
    Boolean(resolved.is_ip_bound) ||
    (rawLower.includes("googlevideo.com") && (rawLower.includes("&ip=") || rawLower.includes("?ip=")));
  const preferredDirect =
    resolved.recommended_stream_url ||
    (isIpBound && resolved.proxy_stream_url ? resolved.proxy_stream_url : resolved.stream_url) ||
    resolved.proxy_stream_url ||
    "";
  if (resolved.mime_type.toLowerCase().includes("mpegurl") && !hasHlsSupport) {
    const mp4 = resolved.formats?.find((f) => !f.video_only && f.mime_type.includes("mp4"));
    const mp4Lower = (mp4?.url || "").toLowerCase();
    const mp4IpBound = mp4Lower.includes("googlevideo.com") && (mp4Lower.includes("&ip=") || mp4Lower.includes("?ip="));
    const url = (!mp4IpBound && mp4?.url) || resolved.proxy_stream_url || preferredDirect;
    return { url, kind: "progressive" };
  }
  return { url: preferredDirect, kind: preferredDirect ? "progressive" : "none" };
}

export function VideoPlayerPanel({
  video,
  resolved,
  loading,
  comments,
  bookmarks,
  queue,
  inWatchLater,
  settings,
  initialPositionSec = 0,
  startMs = 0,
  onAddBookmark,
  onDeleteBookmark,
  onToggleWatchLater,
  onEnqueue,
  onPlayQueueItem,
  onRemoveQueueItem,
  onListenInMusic,
  onCast,
  onProgress,
}: VideoPlayerPanelProps) {
  const effectiveStartSec = startMs > 0 ? Math.floor(startMs / 1000) : initialPositionSec;
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const [currentSec, setCurrentSec] = useState(effectiveStartSec);
  const [durationSec, setDurationSec] = useState(Math.max(0, (resolved?.duration_ms ?? video.duration_ms) / 1000));
  const [speed, setSpeed] = useState(settings.defaultSpeed);
  const [selectedAudioId, setSelectedAudioId] = useState("");
  const [selectedQualityIndex, setSelectedQualityIndex] = useState<number>(-1);
  const [selectedSubLang, setSelectedSubLang] = useState("off");
  const [showStats, setShowStats] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [toastSeg, setToastSeg] = useState<SponsorSegment | null>(null);
  const [undoInfo, setUndoInfo] = useState<{ fromSec: number; category: string } | null>(null);
  const skippedIdsRef = useRef<Set<string>>(new Set());

  const mergedMeta = useMemo(
    () => ({
      title: resolved?.title || video.title,
      thumbnail_url: resolved?.thumbnail_url || video.thumbnail_url,
      dearrow: resolved?.dearrow ?? video.dearrow,
      ryd: resolved?.ryd ?? video.ryd,
    }),
    [resolved, video],
  );

  const displayTitle = getDisplayVideoTitle(mergedMeta, settings);
  const displayThumb = getDisplayVideoThumbnail(mergedMeta, settings);
  const segments = resolved?.sponsor_segments ?? [];
  const chapters = resolved?.chapters ?? [];
  const audioTracks = resolved?.audio_tracks ?? [];
  const subtitles = resolved?.subtitles ?? [];
  const videoBookmarks = useMemo(() => bookmarks.filter((b) => b.video_id === video.video_id), [bookmarks, video.video_id]);

  useEffect(() => {
    skippedIdsRef.current = new Set();
    setToastSeg(null);
    setUndoInfo(null);
    setSpeed(settings.defaultSpeed);
    setSelectedSubLang("off");
    const tracks = resolved?.audio_tracks ?? [];
    if (settings.forceOriginalAudio && tracks.length > 0) {
      setSelectedAudioId((tracks.find((t) => t.is_original) ?? tracks[0]).id);
    } else if (tracks.length > 0) {
      setSelectedAudioId(tracks[0].id);
    } else {
      setSelectedAudioId("");
    }
  }, [video.video_id, resolved?.audio_tracks, settings.defaultSpeed, settings.forceOriginalAudio]);

  useEffect(() => {
    const el = videoRef.current;
    if (!el) return;
    el.playbackRate = speed;
    const withPitch = el as HTMLVideoElement & { preservesPitch?: boolean };
    if ("preservesPitch" in withPitch) withPitch.preservesPitch = settings.pitchLock;
  }, [speed, settings.pitchLock]);

  const adaptive = useMemo(() => {
    const canLazyAdaptive = typeof window !== "undefined";
    return selectAdaptiveVideoSource(resolved, canLazyAdaptive, canLazyAdaptive);
  }, [resolved]);

  useAdaptiveMediaAttach(
    videoRef,
    adaptive.url.startsWith("demo://") ? { url: "", kind: "none" } : adaptive,
    selectedAudioId,
    selectedQualityIndex,
  );

  const seekTo = (sec: number) => {
    const clamped = Math.max(0, sec);
    if (videoRef.current) videoRef.current.currentTime = clamped;
    setCurrentSec(clamped);
  };

  const nextVideo = useMemo(() => queue.find((q) => q.video_id !== video.video_id) ?? null, [queue, video.video_id]);
  const skipMarkers = useMemo<SkipMarker[]>(() => segments.filter((s) => s.category === "intro" || s.category === "outro").map((s) => ({
    kind: s.category === "outro" ? "outro" : "intro",
    label: s.category === "outro" ? "Skip Outro" : "Skip Intro",
    startSec: s.start_sec,
    endSec: s.end_sec,
  })), [segments]);
  const outroStartSec = useMemo(() => skipMarkers.find((m) => m.kind === "outro")?.startSec ?? null, [skipMarkers]);
  const seamless = useSeamlessVideoPlayer({
    itemId: video.video_id,
    currentSec,
    durationSec,
    streamUrl: adaptive.url,
    creditsStartSec: outroStartSec,
    markers: skipMarkers,
    nextItemId: nextVideo?.video_id ?? null,
    nextBackdropUrl: nextVideo?.thumbnail_url ?? null,
    preloadThresholdSec: 35,
    onSeek: seekTo,
    onSetCurrentSec: setCurrentSec,
    onAutoAdvance: nextVideo ? () => onPlayQueueItem(nextVideo) : undefined,
  });

  useVideoPlayerShortcuts(videoRef, {
    onSeek: seekTo,
    onCycleCaptions:
      subtitles.length > 0
        ? () => {
            const langs = ["off", ...subtitles.map((s) => s.language)];
            setSelectedSubLang((prev) => langs[(langs.indexOf(prev) + 1) % langs.length]);
          }
        : undefined,
  });

  const handleTimeUpdate = () => {
    const el = videoRef.current;
    if (!el) return;
    const t = el.currentTime;
    setCurrentSec(t);
    if (Number.isFinite(el.duration) && el.duration > 0) setDurationSec(el.duration);
    onProgress?.(t);

    const evalRes = evaluateSponsorSegment(t, segments, settings, skippedIdsRef.current);
    if (!evalRes) { setToastSeg(null); return; }
    if (evalRes.action === "auto_skip" && evalRes.jumpToSec !== null) {
      skippedIdsRef.current.add(evalRes.segment.uuid);
      setUndoInfo({ fromSec: t, category: SPONSOR_CATEGORY_META[evalRes.segment.category].label });
      el.currentTime = evalRes.jumpToSec;
      setToastSeg(null);
      window.setTimeout(() => setUndoInfo(null), 6000);
    } else if (evalRes.action === "toast") {
      setToastSeg(evalRes.segment);
    } else {
      setToastSeg(null);
    }
  };

  const rydTotal = (mergedMeta.ryd?.likes ?? 0) + (mergedMeta.ryd?.dislikes ?? 0);
  const likeRatio = rydTotal > 0 ? Math.round(((mergedMeta.ryd?.likes ?? 0) / rydTotal) * 100) : null;
  const activeTrack = audioTracks.find((t) => t.id === selectedAudioId);
  const activeSubtitle = subtitles.find((s) => s.language === selectedSubLang);
  const glass = settings.liquidGlassEnabled ? "border-border-strong bg-black/45 backdrop-blur-xl" : "border-border bg-bg";

  return (
    <div className={`space-y-3 rounded-2xl border p-3.5 ${glass}`}>
      <div className="relative aspect-video w-full overflow-hidden rounded-xl bg-bg">
        <video ref={seamless.standbyVideoRef} className="hidden" muted playsInline preload="auto" aria-hidden="true" />
        <div style={seamless.videoShrinkStyle} className={seamless.upNext.shouldShowUpNext ? "" : "h-full w-full"}>
          {loading ? (
            <div className="flex h-full items-center justify-center text-xs text-text-muted">Resolving video stream...</div>
          ) : seamless.isDemoStream ? (
            <div className="relative h-full w-full bg-black">
              {displayThumb && <img src={displayThumb} alt={displayTitle} className="h-full w-full object-cover opacity-85" />}
              <div className="absolute inset-0 bg-gradient-to-t from-black/80 via-transparent to-black/30" />
              <div className="absolute bottom-3 left-3 flex items-center gap-2">
                <button type="button" onClick={() => seamless.setDemoPlaying((v) => !v)} className="inline-flex h-8 w-8 items-center justify-center rounded-full bg-white text-slate-950 shadow" aria-label={seamless.demoPlaying ? "Pause" : "Play"}>
                  {seamless.demoPlaying ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4 fill-current" />}
                </button>
                <span className="font-mono text-[11px] text-white/90">{formatDurationSec(currentSec)} / {formatDurationSec(durationSec)}</span>
              </div>
            </div>
          ) : adaptive.url ? (
            <video
              ref={videoRef}
              poster={displayThumb}
              controls
              playsInline
              onLoadedMetadata={() => {
                const el = videoRef.current;
                if (el && Number.isFinite(el.duration)) setDurationSec(el.duration);
                if (el && effectiveStartSec > 0) el.currentTime = effectiveStartSec;
              }}
              onTimeUpdate={handleTimeUpdate}
              style={zoom > 1 ? { transform: `scale(${zoom})`, transformOrigin: "center" } : undefined}
              className="h-full w-full bg-bg object-contain transition-transform duration-150"
            >
              {activeSubtitle?.url && (
                <track
                  kind="subtitles"
                  src={activeSubtitle.url}
                  srcLang={activeSubtitle.language}
                  label={activeSubtitle.label || activeSubtitle.language}
                  default
                />
              )}
            </video>
          ) : (
            <div className="relative flex h-full items-center justify-center">
              {displayThumb && <img src={displayThumb} alt="" className="h-full w-full object-cover opacity-35" />}
              <div className="absolute rounded-xl bg-black/75 px-3 py-2 text-xs text-text">
                No direct stream resolved. Try another video or check sidecar status.
              </div>
            </div>
          )}
        </div>
        <EpisodeTitleCard visible={seamless.showTitleCard && !seamless.upNext.shouldShowUpNext} badge="Video" title={displayTitle} subtitle={video.channel_name} />
        <SkipMarkerPill label={toastSeg ? null : (seamless.upNext.activeSkip?.label ?? null)} onSkip={seamless.handleSkip} />
        <NetflixUpNextOverlay
          visible={seamless.upNext.shouldShowUpNext}
          item={nextVideo ? {
            id: nextVideo.video_id,
            title: nextVideo.title,
            subtitle: nextVideo.channel_name,
            badge: "Up Next",
            backdropUrl: nextVideo.thumbnail_url,
            durationLabel: formatDurationSec(nextVideo.duration_ms / 1000),
          } : null}
          countdownSec={seamless.upNext.countdownSec}
          countdownProgress={seamless.upNext.countdownProgress}
          onPlayNow={() => nextVideo && onPlayQueueItem(nextVideo)}
          onWatchCredits={seamless.dismissUpNext}
        />

        {undoInfo && (
          <div className="absolute bottom-14 left-3 flex items-center gap-2 rounded-xl border border-ok/40 bg-black/85 px-3 py-1.5 text-xs text-text backdrop-blur-md">
            <span>Skipped {undoInfo.category}</span>
            <button type="button" onClick={() => { seekTo(undoInfo.fromSec); setUndoInfo(null); }} className="flex items-center gap-1 rounded-lg bg-ok px-2 py-0.5 font-semibold text-on-accent">
              <Undo2 className="h-3 w-3" /> Undo
            </button>
          </div>
        )}
        {toastSeg && (
          <div className="absolute bottom-14 right-3 flex items-center gap-2 rounded-xl border border-warn/40 bg-black/85 px-3 py-1.5 text-xs text-text backdrop-blur-md">
            <span className="h-2 w-2 rounded-full" style={{ backgroundColor: SPONSOR_CATEGORY_META[toastSeg.category].color }} />
            <span>{SPONSOR_CATEGORY_META[toastSeg.category].label}</span>
            <button type="button" onClick={() => { skippedIdsRef.current.add(toastSeg.uuid); seekTo(toastSeg.end_sec); setToastSeg(null); }} className="flex items-center gap-1 rounded-lg bg-warn px-2 py-0.5 font-semibold text-on-accent">
              <SkipForward className="h-3 w-3" /> Skip
            </button>
          </div>
        )}
        {showStats && (
          <div className="pointer-events-none absolute left-3 top-3 rounded-xl border border-border-strong bg-black/80 px-3 py-2 font-mono text-[10px] text-ok backdrop-blur-md">
            <div>ID: {video.video_id} · Engine: {adaptive.kind} ({resolved?.source_tier ?? resolved?.source ?? "piped"})</div>
            <div>MIME: {resolved?.mime_type || "unknown"} · Speed: {speed}x ({settings.pitchLock ? "pitch-lock" : "raw"})</div>
            <div>SB Segments: {segments.length} · Time: {formatDurationSec(currentSec)} / {formatDurationSec(durationSec)}</div>
          </div>
        )}
      </div>

      {durationSec > 0 && (
        <div
          role="slider"
          aria-label="Timeline with SponsorBlock markers"
          aria-valuemin={0}
          aria-valuemax={Math.round(durationSec)}
          aria-valuenow={Math.round(currentSec)}
          tabIndex={0}
          onClick={(e) => {
            const rect = e.currentTarget.getBoundingClientRect();
            seekTo(Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width)) * durationSec);
          }}
          className="relative h-2.5 cursor-pointer overflow-hidden rounded-full bg-surface-2"
        >
          <div className="h-full bg-ok/80" style={{ width: `${Math.min(100, (currentSec / durationSec) * 100)}%` }} />
          {chapters.map((ch) => (
            <span
              key={`ch-${ch.start_sec}`}
              title={ch.title}
              className="pointer-events-none absolute top-0 h-full w-0.5 bg-white/75"
              style={{ left: `${Math.max(0, Math.min(100, (ch.start_sec / durationSec) * 100))}%` }}
            />
          ))}
          {settings.sponsorBlockEnabled &&
            segments.map((seg) => {
              const action = seg.action ?? settings.sponsorActions[seg.category];
              if (action === "off") return null;
              return (
                <span
                  key={seg.uuid || `${seg.category}-${seg.start_sec}`}
                  title={`${SPONSOR_CATEGORY_META[seg.category].label} (${action})`}
                  className="pointer-events-none absolute top-0 h-full opacity-85"
                  style={{
                    left: `${Math.max(0, (seg.start_sec / durationSec) * 100)}%`,
                    width: `${Math.max(0.8, ((seg.end_sec - seg.start_sec) / durationSec) * 100)}%`,
                    backgroundColor: SPONSOR_CATEGORY_META[seg.category].color,
                  }}
                />
              );
            })}
        </div>
      )}

      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0 flex-1 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="truncate text-sm font-semibold text-text">{displayTitle}</h3>
            {settings.deArrowEnabled && mergedMeta.dearrow?.title && (
              <span className="flex items-center gap-1 rounded-full bg-accent-soft px-2 py-0.5 text-[10px] text-accent-text">
                <Sparkles className="h-2.5 w-2.5" /> DeArrow
              </span>
            )}
          </div>
          <div className="flex flex-wrap items-center gap-2 text-[11px] text-text-muted">
            <span>{video.channel_name}</span>
            {activeTrack && (
              <span className="flex items-center gap-1 rounded-full bg-surface-2 px-2 py-0.5 text-[10px] text-text">
                <Volume2 className="h-2.5 w-2.5" /> {activeTrack.label || activeTrack.language}{activeTrack.is_original ? " · Original" : ""}
              </span>
            )}
          </div>
          {settings.rydEnabled && likeRatio !== null && (
            <div className="max-w-xs space-y-0.5 pt-0.5">
              <div className="flex items-center justify-between text-[10px] text-text-muted">
                <span className="flex items-center gap-1 text-ok"><ThumbsUp className="h-2.5 w-2.5" /> {mergedMeta.ryd?.likes.toLocaleString()}</span>
                <span className="flex items-center gap-1 text-err"><ThumbsDown className="h-2.5 w-2.5" /> {mergedMeta.ryd?.dislikes.toLocaleString()}</span>
              </div>
              <div className="h-1 w-full overflow-hidden rounded-full bg-err/50">
                <div className="h-full bg-ok" style={{ width: `${likeRatio}%` }} />
              </div>
            </div>
          )}
        </div>

        <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
          {onListenInMusic && (
            <button
              type="button"
              onClick={() => onListenInMusic(currentSec)}
              className="flex items-center gap-1 rounded-lg bg-[var(--faserf-accent)] px-2.5 py-1 font-semibold text-on-accent transition hover:brightness-110"
            >
              <Disc3 className="h-3 w-3" /> Listen in Music
            </button>
          )}
          <label className="flex items-center gap-1 rounded-lg border border-border bg-surface-2/70 px-2 py-1">
            <FastForward className="h-3 w-3 text-ok" />
            <select aria-label="Playback speed" value={String(speed)} onChange={(e) => setSpeed(Number(e.target.value))} className="bg-transparent text-[11px] outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] rounded">
              {SPEEDS.map((s) => <option key={s} value={String(s)} className="bg-surface">{s}x</option>)}
            </select>
          </label>
          <select aria-label="Stream quality" value={String(selectedQualityIndex)} onChange={(e) => setSelectedQualityIndex(Number(e.target.value))} className="rounded-lg border border-border bg-surface-2/70 px-2 py-1 text-[11px]">
            <option value="-1" className="bg-surface">Auto Quality</option>
            <option value="0" className="bg-surface">Low (360p/480p)</option>
            <option value="1" className="bg-surface">HD (720p)</option>
            <option value="2" className="bg-surface">Full HD (1080p)</option>
            <option value="3" className="bg-surface">4K (2160p)</option>
          </select>
          {audioTracks.length > 1 && (
            <select aria-label="Audio track" value={selectedAudioId} onChange={(e) => setSelectedAudioId(e.target.value)} className="rounded-lg border border-border bg-surface-2/70 px-2 py-1 text-[11px]">
              {audioTracks.map((t) => <option key={t.id} value={t.id} className="bg-surface">{t.label || t.language}{t.is_original ? " (Orig)" : ""}</option>)}
            </select>
          )}
          {subtitles.length > 0 && (
            <label className="flex items-center gap-1 rounded-lg border border-border bg-surface-2/70 px-2 py-1">
              <Captions className="h-3 w-3 text-ok" />
              <select aria-label="Video captions" value={selectedSubLang} onChange={(e) => setSelectedSubLang(e.target.value)} className="bg-transparent text-[11px] outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] rounded">
                <option value="off" className="bg-surface">CC Off</option>
                {subtitles.map((s) => <option key={s.language} value={s.language} className="bg-surface">{s.label || s.language}</option>)}
              </select>
            </label>
          )}
          <button type="button" onClick={() => onToggleWatchLater(video)} className={`flex items-center gap-1 rounded-lg px-2 py-1 ${inWatchLater ? "bg-ok font-medium text-on-accent" : "bg-surface-2 hover:bg-surface-3"}`}>
            <Clock className="h-3 w-3" /> {inWatchLater ? "Saved" : "Later"}
          </button>
          <button type="button" onClick={() => onEnqueue(video)} className="flex items-center gap-1 rounded-lg bg-surface-2 px-2 py-1 hover:bg-surface-3">
            <Plus className="h-3 w-3" /> Queue
          </button>
          <button type="button" onClick={() => onAddBookmark(currentSec, `At ${formatDurationSec(currentSec)}`)} className="flex items-center gap-1 rounded-lg bg-surface-2 px-2 py-1 hover:bg-surface-3">
            <Bookmark className="h-3 w-3" /> Bookmark
          </button>
          <button type="button" onClick={() => setZoom((z) => (z < 1.24 ? 1.25 : z < 1.49 ? 1.5 : z < 1.99 ? 2 : 1))} aria-label="Cycle zoom" className="rounded-lg bg-surface-2 px-2 py-1 text-[10px] hover:bg-surface-3">{zoom}x</button>
          <button type="button" onClick={() => setShowStats((s) => !s)} aria-label="Stats for nerds" className={`rounded-lg p-1.5 ${showStats ? "bg-ok-soft text-ok" : "bg-surface-2 hover:bg-surface-3"}`}><Activity className="h-3.5 w-3.5" /></button>
          <button type="button" onClick={() => { const el = videoRef.current as (HTMLVideoElement & { requestPictureInPicture?: () => Promise<void> }) | null; void el?.requestPictureInPicture?.().catch(() => undefined); }} aria-label="Picture in picture" className="rounded-lg bg-surface-2 p-1.5 hover:bg-surface-3"><PictureInPicture2 className="h-3.5 w-3.5" /></button>
          <button type="button" onClick={() => void videoRef.current?.requestFullscreen?.().catch(() => undefined)} aria-label="Fullscreen" className="rounded-lg bg-surface-2 p-1.5 hover:bg-surface-3"><Maximize2 className="h-3.5 w-3.5" /></button>
          {onCast && <button type="button" onClick={onCast} aria-label="Cast or handoff" className="rounded-lg bg-surface-2 p-1.5 hover:bg-surface-3"><Cast className="h-3.5 w-3.5" /></button>}
        </div>
      </div>

      <VideoInfoTabs
        chapters={chapters}
        comments={comments}
        videoBookmarks={videoBookmarks}
        queue={queue}
        currentSec={currentSec}
        settings={settings}
        onSeek={seekTo}
        onAddBookmark={onAddBookmark}
        onDeleteBookmark={onDeleteBookmark}
        onPlayQueueItem={onPlayQueueItem}
        onRemoveQueueItem={onRemoveQueueItem}
      />
    </div>
  );
}
