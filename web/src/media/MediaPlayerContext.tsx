// SPDX-License-Identifier: GPL-3.0-only
import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { buildDefaultAudioLabConfig, clampPlaybackSpeed, computeSleepFadeMultiplier, effectiveAbLoopAction, type AudioLabConfig } from "./audioLabEngine";
import { DualDeckStateMachine, type AutomixMode, type DeckId } from "./deckStateMachine";
import { fetchLyrics, fetchSongMeaning, fetchTrackInfo, fetchUserLikes, proxiedStreamUrl, resolveAudioStream, setTrackLiked } from "./mediaHubApi";
import { DEFAULT_APPEARANCE_PREFS, type DrawerTab, type LyricsPayload, type MediaAppearancePrefs, type MediaTrack, type RadioStation, type RepeatMode, type SongMeaning } from "./mediaTypes";
import { buildSignalPathReport } from "./spectralCheck";
import { useArtworkPalette } from "./useArtworkPalette";
import { usePlaybackSocketSync } from "./usePlaybackSocketSync";
import { WebAudioDspGraph } from "./webAudioGraph";
import { readMediaStorage, useMediaKeyboardShortcuts, useMediaSessionSync, writeMediaStorage } from "./mediaPlayerHelpers";
import { useMediaLookahead } from "./useMediaLookahead";
import { sharedPreloadManager } from "./seamlessTransitionEngine";
import { MediaPlaybackTimeProvider } from "./MediaPlaybackTimeContext";
import type { MediaPlayerContextValue, PendingVideoSwitch } from "./mediaPlayerTypes";
export type { MediaPlayerContextValue, PendingVideoSwitch } from "./mediaPlayerTypes";
export { useMediaPlaybackTime } from "./MediaPlaybackTimeContext";

const APPEARANCE_KEY = "shl_media_appearance_v1";
const RECENT_SEARCH_KEY = "shl_media_recent_searches_v1";

const MediaPlayerContext = createContext<MediaPlayerContextValue | null>(null);

export function MediaPlayerProvider({ children }: { children: React.ReactNode }) {
  const deckARef = useRef<HTMLAudioElement | null>(null);
  const deckBRef = useRef<HTMLAudioElement | null>(null);
  const activeDeckRef = useRef<DeckId>("A");
  const deckMachineRef = useRef(new DualDeckStateMachine());
  const dspRef = useRef(new WebAudioDspGraph());
  const playReqGenRef = useRef(0);
  const metaReqGenRef = useRef(0);
  const crossfadePauseTimerRef = useRef<number | null>(null);
  const consecutiveSkipRef = useRef(0);

  const getActiveAudio = () => (activeDeckRef.current === "A" ? deckARef.current : deckBRef.current);
  const getStandbyAudio = () => (activeDeckRef.current === "A" ? deckBRef.current : deckARef.current);

  const [currentTrack, setCurrentTrack] = useState<MediaTrack | null>(null);
  const [queue, setQueue] = useState<MediaTrack[]>([]);
  const [queueIndex, setQueueIndex] = useState(0);
  const queueRef = useRef<MediaTrack[]>([]);
  queueRef.current = queue;
  const [isPlaying, setIsPlaying] = useState(false);
  const [isLoading, setIsLoading] = useState(false);
  const [positionSec, setPositionSec] = useState(0);
  const [durationSec, setDurationSec] = useState(0);
  const [volume, setVolumeState] = useState(0.85);
  const [muted, setMuted] = useState(false);
  const [shuffle, setShuffle] = useState(false);
  const [repeat, setRepeat] = useState<RepeatMode>("off");
  const [likedIds, setLikedIds] = useState<Set<string>>(() => new Set());
  const [lyrics, setLyrics] = useState<LyricsPayload>({ synced: [] });
  const [lyricsOffsetMs, setLyricsOffsetMs] = useState(0);
  const [showRomanization, setShowRomanization] = useState(true);
  const [showTranslation, setShowTranslation] = useState(true);
  const [duetMode, setDuetMode] = useState(false);
  const [meaning, setMeaning] = useState<SongMeaning | null>(null);
  const [trackInfo, setTrackInfo] = useState<Record<string, unknown> | null>(null);
  const [audioLab, setAudioLab] = useState<AudioLabConfig>(() => buildDefaultAudioLabConfig());
  const [automixMode, setAutomixMode] = useState<AutomixMode>("album_gapless_aware");
  const [crossfadeSec, setCrossfadeSec] = useState(0);
  const [liveFft, setLiveFft] = useState<{ bins: Float32Array; sampleRateHz: number } | null>(null);
  const [appearance, setAppearanceState] = useState<MediaAppearancePrefs>(() => ({
    ...DEFAULT_APPEARANCE_PREFS,
    ...readMediaStorage<Partial<MediaAppearancePrefs>>(APPEARANCE_KEY, {}),
  }));
  const [immersiveOpen, setImmersiveOpen] = useState(false);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [drawerTab, setDrawerTab] = useState<DrawerTab>("queue");
  const [castModalOpen, setCastModalOpen] = useState(false);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [recentSearches, setRecentSearches] = useState<string[]>(() => readMediaStorage<string[]>(RECENT_SEARCH_KEY, []));
  const [sleepRemainingSec, setSleepRemainingSec] = useState<number | null>(null);
  const [pendingVideoSwitch, setPendingVideoSwitch] = useState<PendingVideoSwitch | null>(null);

  const { phase: socketPhase } = usePlaybackSocketSync({ enabled: true });
  const artworkPalette = useArtworkPalette(currentTrack?.artwork, appearance.accentHex, appearance.meshEnabled);

  useEffect(() => {
    const dsp = dspRef.current;
    return () => {
      if (crossfadePauseTimerRef.current !== null) { window.clearTimeout(crossfadePauseTimerRef.current); crossfadePauseTimerRef.current = null; }
      dsp.dispose();
    };
  }, []);

  useEffect(() => {
    void fetchUserLikes().then((res) => setLikedIds(new Set((res.items ?? []).map((it) => it.id)))).catch(() => undefined);
  }, []);

  useEffect(() => {
    dspRef.current.applyConfig(audioLab);
  }, [audioLab]);

  useEffect(() => {
    if (!isPlaying) return;
    const id = window.setInterval(() => {
      const snap = dspRef.current.readSpectrum();
      if (snap) setLiveFft({ bins: new Float32Array(snap.fftMagnitudesDb), sampleRateHz: snap.sampleRateHz });
    }, 1200);
    return () => window.clearInterval(id);
  }, [isPlaying]);

  useEffect(() => {
    setSleepRemainingSec(audioLab.sleepTimerMinutes && audioLab.sleepTimerMinutes > 0 ? Math.round(audioLab.sleepTimerMinutes * 60) : null);
  }, [audioLab.sleepTimerMinutes]);

  useEffect(() => {
    if (sleepRemainingSec === null || !isPlaying) return;
    const id = window.setInterval(() => {
      setSleepRemainingSec((prev) => {
        if (prev === null) return null;
        if (prev <= 1) {
          getActiveAudio()?.pause();
          setIsPlaying(false);
          setAudioLab((cfg) => ({ ...cfg, sleepTimerMinutes: null }));
          return null;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, [sleepRemainingSec !== null, isPlaying]);

  useEffect(() => {
    const fade = sleepRemainingSec !== null ? computeSleepFadeMultiplier(sleepRemainingSec, 15) : 1;
    const effVol = muted ? 0 : Math.max(0, Math.min(1, volume * fade));
    if (deckARef.current) deckARef.current.volume = effVol; if (deckBRef.current) deckBRef.current.volume = effVol;
  }, [volume, muted, sleepRemainingSec]);
  useEffect(() => {
    const rate = clampPlaybackSpeed(audioLab.speedRate);
    if (deckARef.current) deckARef.current.playbackRate = rate; if (deckBRef.current) deckBRef.current.playbackRate = rate;
  }, [audioLab.speedRate]);

  useEffect(() => {
    const base = clampPlaybackSpeed(audioLab.speedRate);
    if (!isPlaying || !audioLab.silenceTrimmerEnabled || currentTrack?.type === "radio") { dspRef.current.evaluateSilenceSkip(false, 0); return; }
    let lastTs = performance.now();
    const id = window.setInterval(() => {
      const now = performance.now(), rate = dspRef.current.evaluateSilenceSkip(true, Math.min(500, Math.max(0, now - lastTs))) ? Math.max(base, 1.75) : base;
      lastTs = now;
      if (deckARef.current) deckARef.current.playbackRate = rate; if (deckBRef.current) deckBRef.current.playbackRate = rate;
    }, 150);
    return () => { window.clearInterval(id); dspRef.current.evaluateSilenceSkip(false, 0); if (deckARef.current) deckARef.current.playbackRate = base; if (deckBRef.current) deckBRef.current.playbackRate = base; };
  }, [audioLab.silenceTrimmerEnabled, audioLab.speedRate, currentTrack?.type, isPlaying]);

  const loadMetadata = useCallback(async (track: MediaTrack) => {
    const reqGen = ++metaReqGenRef.current;
    setLyrics({ synced: [] }); setLyricsOffsetMs(0); setMeaning(null);
    if (track.type === "radio") {
      setTrackInfo({ type: "radio", codec: track.codec ?? "MP3", bitrate_kbps: track.bitrate_kbps ?? 0 });
      return;
    }
    setTrackInfo(null);
    const [lyr, mng, inf] = await Promise.allSettled([
      fetchLyrics(track), fetchSongMeaning(track.title, track.artist), fetchTrackInfo(track),
    ]);
    if (metaReqGenRef.current !== reqGen) return;
    if (lyr.status === "fulfilled") { setLyrics(lyr.value); setLyricsOffsetMs(lyr.value.offsetMs ?? 0); }
    if (mng.status === "fulfilled") setMeaning(mng.value);
    if (inf.status === "fulfilled") setTrackInfo(inf.value.metadata ?? null);
  }, []);

  const playTrack = useCallback(
    async (track: MediaTrack, newQueue?: MediaTrack[], startSec = 0) => {
      const reqGen = ++playReqGenRef.current;
      if (crossfadePauseTimerRef.current !== null) { window.clearTimeout(crossfadePauseTimerRef.current); crossfadePauseTimerRef.current = null; }
      setCurrentTrack(track);
      setLiveFft(null);
      if (newQueue && newQueue.length > 0) {
        queueRef.current = newQueue;
        setQueue(newQueue);
        const idx = newQueue.findIndex((t) => t.id === track.id);
        setQueueIndex(idx >= 0 ? idx : 0);
      } else {
        const cur = queueRef.current;
        const existing = cur.findIndex((t) => t.id === track.id);
        if (existing >= 0) { setQueueIndex(existing); }
        else { const next = [...cur, track]; queueRef.current = next; setQueue(next); setQueueIndex(cur.length); }
      }
      setIsLoading(true);
      void loadMetadata(track);
      try {
        dspRef.current.attachDecks(deckARef.current, deckBRef.current);
        dspRef.current.applyConfig(audioLab); void dspRef.current.resume();
        let streamUrl = track.stream_url ? proxiedStreamUrl(track.stream_url) : "";
        if (!streamUrl) { const c = sharedPreloadManager.get(track.id)?.streamUrl; streamUrl = c ? proxiedStreamUrl(c) : ""; }
        if (!streamUrl) {
          const resolved = await resolveAudioStream(track);
          if (playReqGenRef.current !== reqGen) return;
          streamUrl = proxiedStreamUrl(resolved.source?.result?.url ?? "");
        }

        const curEl = getActiveAudio();
        const standbyEl = getStandbyAudio();
        const canCrossfade = Boolean(curEl && !curEl.paused && standbyEl && automixMode !== "off" && crossfadeSec > 0 && startSec === 0);
        const targetEl = canCrossfade ? standbyEl : curEl;

        if (targetEl && streamUrl) {
          if (streamUrl.startsWith("demo://")) {
            curEl?.pause();
            deckMachineRef.current.loadActive({ id: track.id, title: track.title, artist: track.artist, album: track.album, durationSec: track.duration_s ?? 45 });
            setDurationSec(track.duration_s ?? 45); setPositionSec(startSec); setIsPlaying(true); return;
          }
          targetEl.crossOrigin = "anonymous"; targetEl.src = streamUrl;
          if (startSec > 0) {
            if (targetEl.readyState >= 1) { try { targetEl.currentTime = startSec; } catch { /* seek after metadata */ } }
            else targetEl.addEventListener("loadedmetadata", () => { if (playReqGenRef.current === reqGen) try { targetEl.currentTime = startSec; } catch { /* ignore */ } }, { once: true });
          }
          await targetEl.play().catch(() => undefined);
          if (playReqGenRef.current !== reqGen) { if (canCrossfade) targetEl.pause(); return; }
          if (canCrossfade && curEl && !targetEl.paused) {
            const sm = deckMachineRef.current;
            sm.queueLookahead({ id: track.id, title: track.title, artist: track.artist, album: track.album, durationSec: track.duration_s ?? 180 });
            const { effectiveCrossfadeSec } = sm.beginTransition(automixMode, crossfadeSec);
            const nextDeck: DeckId = activeDeckRef.current === "A" ? "B" : "A";
            dspRef.current.crossfadeTo(nextDeck, effectiveCrossfadeSec);
            activeDeckRef.current = sm.completeSwap();
            crossfadePauseTimerRef.current = window.setTimeout(() => { crossfadePauseTimerRef.current = null; curEl.pause(); }, Math.max(150, effectiveCrossfadeSec * 1000));
          } else {
            if (canCrossfade) targetEl.pause();
            const deckEl = canCrossfade ? curEl : targetEl;
            if (deckEl && canCrossfade) { deckEl.src = streamUrl; await deckEl.play().catch(() => undefined); }
            deckMachineRef.current.loadActive({ id: track.id, title: track.title, artist: track.artist, album: track.album, durationSec: track.duration_s ?? 180 });
            dspRef.current.crossfadeTo(activeDeckRef.current, 0);
          }
          setPositionSec(startSec); setIsPlaying(!targetEl.paused || Boolean(canCrossfade && curEl && !curEl.paused));
        } else { curEl?.pause(); setIsPlaying(false); }
      } catch {
        if (playReqGenRef.current === reqGen) setIsPlaying(false);
      } finally {
        if (playReqGenRef.current === reqGen) setIsLoading(false);
      }
    },
    [audioLab, automixMode, crossfadeSec, loadMetadata],
  );

  const playRadioStation = useCallback(
    async (station: RadioStation) => {
      const track: MediaTrack = {
        id: `radio:${station.stationuuid}`,
        title: station.name,
        artist: station.country || "Live Radio",
        artwork: station.favicon,
        provider: "radio_browser",
        type: "radio",
        stream_url: station.stream_url,
        codec: station.codec ?? "MP3",
        bitrate_kbps: station.bitrate ?? 0,
      };
      await playTrack(track, [track]);
    },
    [playTrack],
  );

  const togglePlayPause = useCallback(() => {
    const el = getActiveAudio();
    if (!el || !currentTrack) return;
    dspRef.current.attachDecks(deckARef.current, deckBRef.current);
    void dspRef.current.resume();
    if (el.paused) {
      void el.play().then(() => setIsPlaying(true)).catch(() => setIsPlaying(false));
    } else {
      el.pause();
      setIsPlaying(false);
    }
  }, [currentTrack]);

  const nextTrack = useCallback(() => {
    if (queue.length === 0) return;
    if (repeat === "one") {
      const el = getActiveAudio();
      if (el) {
        el.currentTime = 0;
        void el.play().catch(() => undefined);
      }
      return;
    }
    const nextIdx = shuffle ? Math.floor(Math.random() * queue.length) : (queueIndex + 1) % queue.length;
    if (!shuffle && nextIdx === 0 && repeat === "off" && queueIndex === queue.length - 1) {
      setIsPlaying(false);
      return;
    }
    setQueueIndex(nextIdx);
    const next = queue[nextIdx];
    if (next) void playTrack(next);
  }, [queue, queueIndex, repeat, shuffle, playTrack]);

  const prevTrack = useCallback(() => {
    const el = getActiveAudio();
    if (el && el.currentTime > 4) {
      el.currentTime = 0;
      setPositionSec(0);
      return;
    }
    if (queue.length === 0) return;
    const prevIdx = (queueIndex - 1 + queue.length) % queue.length;
    setQueueIndex(prevIdx);
    const prev = queue[prevIdx];
    if (prev) void playTrack(prev);
  }, [queue, queueIndex, playTrack]);

  const positionSecRef = useRef(0);
  const durationSecRef = useRef(0);
  positionSecRef.current = positionSec;
  durationSecRef.current = durationSec;

  const seekTo = useCallback((sec: number) => {
    const el = getActiveAudio();
    const clamped = Math.max(0, sec);
    if (el && Number.isFinite(el.duration)) el.currentTime = Math.min(el.duration, clamped);
    setPositionSec(clamped);
  }, []);

  const setVolume = useCallback((vol: number) => {
    const next = Math.max(0, Math.min(1, vol));
    setVolumeState(next);
    if (next > 0) setMuted(false);
  }, []);

  const toggleMute = useCallback(() => setMuted((m) => !m), []);
  const toggleShuffle = useCallback(() => setShuffle((s) => !s), []);
  const cycleRepeat = useCallback(() => setRepeat((r) => (r === "off" ? "all" : r === "all" ? "one" : "off")), []);

  const toggleLike = useCallback(async (track: MediaTrack) => {
    const willLike = !likedIds.has(track.id);
    setLikedIds((prev) => {
      const next = new Set(prev);
      if (willLike) next.add(track.id);
      else next.delete(track.id);
      return next;
    });
    await setTrackLiked(track, willLike).catch(() => undefined);
  }, [likedIds]);

  const enqueueTrack = useCallback((track: MediaTrack) => {
    const prev = queueRef.current;
    if (prev.some((t) => t.id === track.id)) return;
    const next = [...prev, track]; queueRef.current = next; setQueue(next);
  }, []);

  const removeQueueItem = useCallback((index: number) => {
    const prev = queueRef.current;
    if (index < 0 || index >= prev.length) return;
    const next = prev.filter((_, i) => i !== index);
    queueRef.current = next;
    setQueue(next);
    setQueueIndex((cur) => (index < cur ? Math.max(0, cur - 1) : index === cur ? Math.max(0, Math.min(cur, Math.max(0, next.length - 1))) : cur));
  }, []);

  const reorderQueue = useCallback((fromIdx: number, toIdx: number) => {
    const prev = queueRef.current;
    if (fromIdx < 0 || toIdx < 0 || fromIdx >= prev.length || toIdx >= prev.length || fromIdx === toIdx) return;
    const copy = [...prev];
    const [moved] = copy.splice(fromIdx, 1);
    if (!moved) return;
    copy.splice(toIdx, 0, moved);
    queueRef.current = copy;
    setQueue(copy);
    setQueueIndex((cur) => (cur === fromIdx ? toIdx : fromIdx < cur && toIdx >= cur ? cur - 1 : fromIdx > cur && toIdx <= cur ? cur + 1 : cur));
  }, []);

  const clearQueue = useCallback(() => {
    const next = currentTrack ? [currentTrack] : [];
    queueRef.current = next; setQueue(next); setQueueIndex(0);
  }, [currentTrack]);

  const setAppearance = useCallback((patch: Partial<MediaAppearancePrefs>) => {
    setAppearanceState((prev) => {
      const next = { ...prev, ...patch };
      writeMediaStorage(APPEARANCE_KEY, next);
      return next;
    });
  }, []);

  const openDrawer = useCallback((tab: DrawerTab) => {
    setDrawerTab(tab);
    setDrawerOpen(true);
  }, []);

  const recordSearch = useCallback((q: string) => {
    const clean = q.trim();
    if (!clean) return;
    setRecentSearches((prev) => {
      const next = [clean, ...prev.filter((item) => item.toLowerCase() !== clean.toLowerCase())].slice(0, 12);
      writeMediaStorage(RECENT_SEARCH_KEY, next);
      return next;
    });
  }, []);

  const clearRecentSearches = useCallback(() => {
    setRecentSearches([]);
    writeMediaStorage(RECENT_SEARCH_KEY, []);
  }, []);

  const switchToVideoAt = useCallback((sec?: number) => {
    if (!currentTrack) return;
    getActiveAudio()?.pause();
    setIsPlaying(false);
    setImmersiveOpen(false);
    setPendingVideoSwitch({
      videoId: currentTrack.id.startsWith("yt:") ? currentTrack.id.slice(3) : undefined,
      title: currentTrack.title,
      artist: currentTrack.artist,
      positionSec: sec ?? positionSecRef.current,
    });
    window.dispatchEvent(new CustomEvent("shl:switch-media-tab", { detail: { tab: "video" } }));
  }, [currentTrack]);

  const clearPendingVideoSwitch = useCallback(() => setPendingVideoSwitch(null), []);

  const switchToMusicFromVideo = useCallback(
    async (payload: { videoId: string; title: string; artist: string; artwork?: string; streamUrl?: string; positionSec: number }) => {
      const track: MediaTrack = {
        id: `yt:${payload.videoId}`,
        title: payload.title,
        artist: payload.artist || "YouTube",
        artwork: payload.artwork,
        provider: "youtube",
        type: "track",
        stream_url: payload.streamUrl,
      };
      await playTrack(track, undefined, payload.positionSec);
      setImmersiveOpen(true);
      window.dispatchEvent(new CustomEvent("shl:switch-media-tab", { detail: { tab: "discover" } }));
    },
    [playTrack],
  );

  useMediaLookahead({
    currentTrack, queue, queueIndex, isPlaying, positionSec, durationSec, getStandbyAudio,
    onDemoTick: setPositionSec, onDemoEnded: nextTrack,
  });
  const getPosSec = useCallback(() => positionSecRef.current, []);
  useMediaSessionSync({ track: currentTrack, isPlaying, onTogglePlayPause: togglePlayPause, onNext: nextTrack, onPrev: prevTrack, onSeekBackward: () => seekTo(positionSecRef.current - 10), onSeekForward: () => seekTo(positionSecRef.current + 10) });
  useMediaKeyboardShortcuts({ getPositionSec: getPosSec, onTogglePlayPause: togglePlayPause, onSeekTo: seekTo, onNext: nextTrack, onPrev: prevTrack, onToggleMute: toggleMute, onToggleImmersive: () => setImmersiveOpen((v) => !v), onToggleShortcuts: () => setShortcutsOpen((v) => !v) });

  const signalPath = useMemo(
    () =>
      buildSignalPathReport({
        codec: currentTrack?.codec ?? "flac",
        sampleRateHz: liveFft?.sampleRateHz ?? currentTrack?.sample_rate_hz ?? 44_100,
        bitrateKbps: currentTrack?.bitrate_kbps ?? 0,
        fftMagnitudesDb: liveFft?.bins,
      }),
    [currentTrack, liveFft],
  );

  const handleTimeUpdate = (deck: DeckId, e: React.SyntheticEvent<HTMLAudioElement>) => {
    if (activeDeckRef.current !== deck) return;
    const cur = e.currentTarget.currentTime;
    const jumpTo = effectiveAbLoopAction(cur, audioLab.abLoop);
    if (jumpTo !== null) {
      e.currentTarget.currentTime = jumpTo;
      setPositionSec(jumpTo);
      return;
    }
    setPositionSec(cur);
  };

  const value = useMemo<MediaPlayerContextValue>(() => ({ currentTrack, queue, queueIndex, isPlaying, isLoading, positionSec, durationSec, volume, muted, shuffle, repeat, likedIds, lyrics, lyricsOffsetMs, showRomanization, showTranslation, duetMode, meaning, trackInfo, signalPath, audioLab, automixMode, crossfadeSec, appearance, artworkPalette, socketPhase, immersiveOpen, drawerOpen, drawerTab, castModalOpen, shortcutsOpen, recentSearches, sleepRemainingSec, pendingVideoSwitch, playTrack, playRadioStation, togglePlayPause, nextTrack, prevTrack, seekTo, setVolume, toggleMute, toggleShuffle, cycleRepeat, toggleLike, enqueueTrack, removeQueueItem, reorderQueue, clearQueue, setAudioLab, setAutomixMode, setCrossfadeSec, setAppearance, setLyricsOffsetMs, setShowRomanization, setShowTranslation, setDuetMode, setImmersiveOpen, openDrawer, setDrawerOpen, setCastModalOpen, setShortcutsOpen, recordSearch, clearRecentSearches, switchToVideoAt, clearPendingVideoSwitch, switchToMusicFromVideo }), [currentTrack, queue, queueIndex, isPlaying, isLoading, positionSec, durationSec, volume, muted, shuffle, repeat, likedIds, lyrics, lyricsOffsetMs, showRomanization, showTranslation, duetMode, meaning, trackInfo, signalPath, audioLab, automixMode, crossfadeSec, appearance, artworkPalette, socketPhase, immersiveOpen, drawerOpen, drawerTab, castModalOpen, shortcutsOpen, recentSearches, sleepRemainingSec, pendingVideoSwitch, playTrack, playRadioStation, togglePlayPause, nextTrack, prevTrack, seekTo, setVolume, toggleMute, toggleShuffle, cycleRepeat, toggleLike, enqueueTrack, removeQueueItem, reorderQueue, clearQueue, setAudioLab, setAutomixMode, setCrossfadeSec, setAppearance, setLyricsOffsetMs, setShowRomanization, setShowTranslation, setDuetMode, setImmersiveOpen, openDrawer, setDrawerOpen, setCastModalOpen, setShortcutsOpen, recordSearch, clearRecentSearches, switchToVideoAt, clearPendingVideoSwitch, switchToMusicFromVideo]);

  return (
    <MediaPlayerContext.Provider value={value}>
      <MediaPlaybackTimeProvider positionSec={positionSec} durationSec={durationSec} liveFft={liveFft}>
        {children}
      </MediaPlaybackTimeProvider>
      <audio
        ref={deckARef}
        className="hidden"
        onTimeUpdate={(e) => handleTimeUpdate("A", e)}
        onLoadedMetadata={(e) => activeDeckRef.current === "A" && setDurationSec(Number.isFinite(e.currentTarget.duration) ? e.currentTarget.duration : 0)}
        onCanPlay={() => { if (activeDeckRef.current === "A") consecutiveSkipRef.current = 0; }}
        onEnded={() => activeDeckRef.current === "A" && nextTrack()}
        onError={() => { if (activeDeckRef.current === "A" && queue.length > 1 && consecutiveSkipRef.current < 5) { consecutiveSkipRef.current += 1; nextTrack(); } else if (activeDeckRef.current === "A") { setIsPlaying(false); } }}
      />
      <audio
        ref={deckBRef}
        className="hidden"
        onTimeUpdate={(e) => handleTimeUpdate("B", e)}
        onLoadedMetadata={(e) => activeDeckRef.current === "B" && setDurationSec(Number.isFinite(e.currentTarget.duration) ? e.currentTarget.duration : 0)}
        onCanPlay={() => { if (activeDeckRef.current === "B") consecutiveSkipRef.current = 0; }}
        onEnded={() => activeDeckRef.current === "B" && nextTrack()}
        onError={() => { if (activeDeckRef.current === "B" && queue.length > 1 && consecutiveSkipRef.current < 5) { consecutiveSkipRef.current += 1; nextTrack(); } else if (activeDeckRef.current === "B") { setIsPlaying(false); } }}
      />
    </MediaPlayerContext.Provider>
  );
}

export function useMediaPlayer(): MediaPlayerContextValue {
  const ctx = useContext(MediaPlayerContext);
  if (!ctx) throw new Error("useMediaPlayer must be used inside MediaPlayerProvider");
  return ctx;
}

export function useOptionalMediaPlayer(): MediaPlayerContextValue | null {
  return useContext(MediaPlayerContext);
}
