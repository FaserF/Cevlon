// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";

export interface CastOnlyPrefs {
  keepAwake: boolean;
  autoDimSeconds: number;
  showClock: boolean;
  showSmartHomePills: boolean;
  showPhoneHint: boolean;
  customDeviceName: string;
  idleAutoCastMinutes: number;
  youtubeTargetApp: "video_hub" | "cinema";
  spotifyTargetApp: "music_hub";
  dlnaTargetApp: "auto" | "cinema" | "music_hub" | "video_hub";
  returnOnStopSec: number;
  returnOnPauseSec: number;
  enableWebMediaSession: boolean;
  enableW3cRemotePlayback: boolean;
  enablePresentationReceiver: boolean;
  liveConnectMirror: boolean;
}

export const DEFAULT_CAST_ONLY_PREFS: CastOnlyPrefs = {
  keepAwake: true,
  autoDimSeconds: 120,
  showClock: true,
  showSmartHomePills: true,
  showPhoneHint: true,
  customDeviceName: "",
  idleAutoCastMinutes: 0,
  youtubeTargetApp: "video_hub",
  spotifyTargetApp: "music_hub",
  dlnaTargetApp: "auto",
  returnOnStopSec: 30,
  returnOnPauseSec: 300,
  enableWebMediaSession: true,
  enableW3cRemotePlayback: true,
  enablePresentationReceiver: true,
  liveConnectMirror: true,
};

const STORAGE_KEY = "cevlon_cast_only_prefs";
const CHANGE_EVENT = "cevlon:cast_only_prefs_changed";

export function readCastOnlyPrefs(): CastOnlyPrefs {
  try {
    const raw = globalThis.localStorage?.getItem(STORAGE_KEY);
    if (!raw) return DEFAULT_CAST_ONLY_PREFS;
    const parsed = JSON.parse(raw) as Partial<CastOnlyPrefs>;
    return {
      keepAwake: typeof parsed.keepAwake === "boolean" ? parsed.keepAwake : DEFAULT_CAST_ONLY_PREFS.keepAwake,
      autoDimSeconds:
        typeof parsed.autoDimSeconds === "number" && parsed.autoDimSeconds >= 0
          ? parsed.autoDimSeconds
          : DEFAULT_CAST_ONLY_PREFS.autoDimSeconds,
      showClock: typeof parsed.showClock === "boolean" ? parsed.showClock : DEFAULT_CAST_ONLY_PREFS.showClock,
      showSmartHomePills:
        typeof parsed.showSmartHomePills === "boolean"
          ? parsed.showSmartHomePills
          : DEFAULT_CAST_ONLY_PREFS.showSmartHomePills,
      showPhoneHint:
        typeof parsed.showPhoneHint === "boolean" ? parsed.showPhoneHint : DEFAULT_CAST_ONLY_PREFS.showPhoneHint,
      customDeviceName: typeof parsed.customDeviceName === "string" ? parsed.customDeviceName : "",
      idleAutoCastMinutes:
        typeof parsed.idleAutoCastMinutes === "number" && parsed.idleAutoCastMinutes >= 0
          ? parsed.idleAutoCastMinutes
          : 0,
      youtubeTargetApp: parsed.youtubeTargetApp === "cinema" ? "cinema" : "video_hub",
      spotifyTargetApp: "music_hub",
      dlnaTargetApp:
        parsed.dlnaTargetApp === "cinema" || parsed.dlnaTargetApp === "music_hub" || parsed.dlnaTargetApp === "video_hub"
          ? parsed.dlnaTargetApp
          : "auto",
      returnOnStopSec:
        typeof parsed.returnOnStopSec === "number" && parsed.returnOnStopSec >= 0 ? parsed.returnOnStopSec : 30,
      returnOnPauseSec:
        typeof parsed.returnOnPauseSec === "number" && parsed.returnOnPauseSec >= 0 ? parsed.returnOnPauseSec : 300,
      enableWebMediaSession:
        typeof parsed.enableWebMediaSession === "boolean" ? parsed.enableWebMediaSession : true,
      enableW3cRemotePlayback:
        typeof parsed.enableW3cRemotePlayback === "boolean" ? parsed.enableW3cRemotePlayback : true,
      enablePresentationReceiver:
        typeof parsed.enablePresentationReceiver === "boolean" ? parsed.enablePresentationReceiver : true,
      liveConnectMirror: typeof parsed.liveConnectMirror === "boolean" ? parsed.liveConnectMirror : true,
    };
  } catch {
    return DEFAULT_CAST_ONLY_PREFS;
  }
}

export function saveCastOnlyPrefs(next: CastOnlyPrefs): CastOnlyPrefs {
  try {
    globalThis.localStorage?.setItem(STORAGE_KEY, JSON.stringify(next));
    if (typeof window !== "undefined") {
      window.dispatchEvent(new CustomEvent(CHANGE_EVENT, { detail: next }));
    }
  } catch {
    // Storage unavailable
  }
  return next;
}

export function shouldWebAutoEnterCastOnly(
  idleMinutes: number,
  idleMs: number,
  isMediaPlaying: boolean,
): boolean {
  return idleMinutes > 0 && !isMediaPlaying && idleMs >= idleMinutes * 60_000;
}

export function useCastOnlyPrefs() {
  const [prefs, setPrefs] = useState<CastOnlyPrefs>(() => readCastOnlyPrefs());

  useEffect(() => {
    const onChange = (ev: Event) => {
      const detail = (ev as CustomEvent<CastOnlyPrefs>).detail;
      setPrefs(detail ?? readCastOnlyPrefs());
    };
    window.addEventListener(CHANGE_EVENT, onChange);
    return () => window.removeEventListener(CHANGE_EVENT, onChange);
  }, []);

  const updatePrefs = (patch: Partial<CastOnlyPrefs>) => {
    setPrefs((prev) => saveCastOnlyPrefs({ ...prev, ...patch }));
  };

  return { prefs, updatePrefs };
}

export function shouldCastOnlyReturnToAmbient(
  isPlaying: boolean,
  isPaused: boolean,
  idleMs: number,
  returnOnStopSec: number,
  returnOnPauseSec: number,
): boolean {
  if (isPlaying) return false;
  const threshold = isPaused ? returnOnPauseSec : returnOnStopSec;
  if (threshold <= 0) return false;
  return idleMs >= threshold * 1_000;
}

export function useCastOnlyAmbientReturn(options: {
  inCastOnly: boolean;
  hasActiveSession: boolean;
  isPlaying: boolean;
  isPaused: boolean;
  returnOnStopSec: number;
  returnOnPauseSec: number;
}): boolean {
  const { inCastOnly, hasActiveSession, isPlaying, isPaused, returnOnStopSec, returnOnPauseSec } = options;
  const [showAmbient, setShowAmbient] = useState(true);
  const idleSinceRef = useRef<number>(Date.now());

  useEffect(() => {
    if (!inCastOnly) return undefined;
    if (isPlaying) {
      setShowAmbient(false);
      idleSinceRef.current = Date.now();
      return undefined;
    }
    if (!hasActiveSession) {
      idleSinceRef.current = Date.now();
      const id = window.setInterval(() => {
        if (shouldCastOnlyReturnToAmbient(false, false, Date.now() - idleSinceRef.current, returnOnStopSec, returnOnPauseSec)) {
          setShowAmbient(true);
        }
      }, 2_000);
      return () => window.clearInterval(id);
    }
    setShowAmbient(false);
    idleSinceRef.current = Date.now();
    const id = window.setInterval(() => {
      if (shouldCastOnlyReturnToAmbient(false, isPaused, Date.now() - idleSinceRef.current, returnOnStopSec, returnOnPauseSec)) {
        setShowAmbient(true);
      }
    }, 5_000);
    return () => window.clearInterval(id);
  }, [hasActiveSession, inCastOnly, isPaused, isPlaying, returnOnPauseSec, returnOnStopSec]);

  return showAmbient;
}

export function useWebIdleAutoCast(options: {
  idleMinutes: number;
  active: boolean;
  isMediaPlaying: boolean;
  onEnterCastOnly: () => void;
}) {
  const { idleMinutes, active, isMediaPlaying, onEnterCastOnly } = options;
  const lastActivityRef = useRef(Date.now());

  useEffect(() => {
    if (!active || idleMinutes <= 0) return undefined;
    lastActivityRef.current = Date.now();
    const bump = () => { lastActivityRef.current = Date.now(); };
    const events = ["pointermove", "pointerdown", "keydown", "touchstart"] as const;
    for (const ev of events) window.addEventListener(ev, bump, { passive: true });
    const id = window.setInterval(() => {
      if (shouldWebAutoEnterCastOnly(idleMinutes, Date.now() - lastActivityRef.current, isMediaPlaying)) {
        onEnterCastOnly();
      }
    }, 15_000);
    return () => {
      window.clearInterval(id);
      for (const ev of events) window.removeEventListener(ev, bump);
    };
  }, [active, idleMinutes, isMediaPlaying, onEnterCastOnly]);
}
