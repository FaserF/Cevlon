// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Maximize2, Minimize2, Monitor, Tv } from "lucide-react";
import { DEFAULT_CAST_ONLY_PREFS, type CastOnlyPrefs } from "../lib/castOnlyPrefs";

export interface AmbientEntitySummary {
  entity_id?: string;
  friendly_name?: string;
  state?: string;
  unit?: string;
}

export interface AmbientNowPlaying {
  title: string;
  artist?: string;
  artworkUrl?: string | null;
  isPlaying: boolean;
}

export interface WebAmbientScreensaverProps {
  deviceName?: string;
  nowPlaying?: AmbientNowPlaying | null;
  activeCastTitle?: string | null;
  entities?: AmbientEntitySummary[];
  prefs?: CastOnlyPrefs;
  onSwitchToTv: () => void;
  onExitToDesktop: () => void;
}

const HUD_HIDE_MS = 4_000;

export function WebAmbientScreensaver({
  deviceName = "Cevlon Web",
  nowPlaying = null,
  activeCastTitle = null,
  entities = [],
  prefs = DEFAULT_CAST_ONLY_PREFS,
  onSwitchToTv,
  onExitToDesktop,
}: WebAmbientScreensaverProps) {
  const [now, setNow] = useState(() => new Date());
  const [hudVisible, setHudVisible] = useState(true);
  const [dimmed, setDimmed] = useState(false);
  const [isFullscreen, setIsFullscreen] = useState(() =>
    typeof document !== "undefined" ? Boolean(document.fullscreenElement) : false,
  );
  const lastActivityRef = useRef(Date.now());

  const bumpActivity = useCallback(() => {
    lastActivityRef.current = Date.now();
    setHudVisible(true);
    setDimmed(false);
  }, []);

  const toggleFullscreen = useCallback(async () => {
    bumpActivity();
    if (typeof document === "undefined") return;
    try {
      if (document.fullscreenElement) {
        await document.exitFullscreen?.();
      } else {
        await document.documentElement.requestFullscreen?.();
      }
    } catch {
      // Browser rejected fullscreen request (e.g. non-gesture call); user can press F11.
    }
  }, [bumpActivity]);

  useEffect(() => {
    const id = window.setInterval(() => {
      setNow(new Date());
      const idleMs = Date.now() - lastActivityRef.current;
      if (idleMs >= HUD_HIDE_MS) setHudVisible(false);
      if (prefs.autoDimSeconds > 0 && idleMs >= prefs.autoDimSeconds * 1_000) setDimmed(true);
    }, 1_000);
    return () => window.clearInterval(id);
  }, [prefs.autoDimSeconds]);

  useEffect(() => {
    const onFsChange = () => setIsFullscreen(Boolean(document.fullscreenElement));
    const onKeyDown = (e: KeyboardEvent) => {
      bumpActivity();
      if (e.key === "Escape" && !document.fullscreenElement) {
        e.preventDefault();
        onExitToDesktop();
      } else if (e.shiftKey && e.key.toLowerCase() === "d") {
        e.preventDefault();
        onExitToDesktop();
      } else if (e.key.toLowerCase() === "f" && !e.ctrlKey && !e.metaKey && !e.altKey) {
        e.preventDefault();
        void toggleFullscreen();
      }
    };
    document.addEventListener("fullscreenchange", onFsChange);
    window.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("fullscreenchange", onFsChange);
      window.removeEventListener("keydown", onKeyDown);
    };
  }, [bumpActivity, onExitToDesktop, toggleFullscreen]);

  const timeStr = now.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  const dateStr = now.toLocaleDateString([], { weekday: "short", day: "numeric", month: "short" });
  const quietPills = entities
    .filter((e) => e.state && e.state !== "unknown" && e.state !== "unavailable")
    .slice(0, 3);
  const bgImage = nowPlaying?.artworkUrl || "./wallpapers/cevlon_tv_default.webp";

  const content = (
    <div
      role="region"
      aria-label="Cevlon Cast-Only Ambient Mode"
      className="fixed inset-0 z-50 overflow-hidden bg-[#060a12] text-[#f3f6fb] select-none"
      onMouseMove={bumpActivity}
      onTouchStart={bumpActivity}
      onDoubleClick={onExitToDesktop}
      style={{ fontFamily: 'system-ui, -apple-system, "Segoe UI", Roboto, sans-serif' }}
    >
      <div
        className="absolute inset-0 bg-cover bg-center transition-all duration-1000"
        style={{
          backgroundImage: `url(${bgImage})`,
          filter: nowPlaying?.artworkUrl ? "blur(28px) saturate(1.15)" : undefined,
          transform: nowPlaying?.artworkUrl ? "scale(1.08)" : undefined,
        }}
      />
      <div
        className="absolute inset-0 pointer-events-none transition-opacity duration-1000"
        style={{
          background:
            "linear-gradient(to bottom, rgba(2,6,23,0.45) 0%, rgba(2,6,23,0.18) 38%, rgba(2,6,23,0.82) 100%)",
          opacity: dimmed ? 1 : 0.85,
        }}
      />
      {dimmed && (
        <div
          className="absolute inset-0 pointer-events-none bg-black/45 transition-opacity duration-1000"
          aria-hidden="true"
        />
      )}

      {/* Subtle top-right action bar shown on interaction */}
      <div
        className={`relative z-10 flex items-center justify-end gap-2 p-6 transition-opacity duration-500 ${
          hudVisible ? "opacity-100" : "opacity-0 pointer-events-none"
        }`}
      >
        <button
          type="button"
          onClick={() => void toggleFullscreen()}
          className="inline-flex min-h-[42px] items-center gap-2 rounded-full border border-white/20 bg-black/45 px-4 text-xs font-medium text-white backdrop-blur-md transition hover:bg-white/20"
          aria-label={isFullscreen ? "Exit Fullscreen" : "Enter Fullscreen"}
        >
          {isFullscreen ? <Minimize2 className="h-4 w-4" aria-hidden="true" /> : <Maximize2 className="h-4 w-4" aria-hidden="true" />}
          <span>{isFullscreen ? "Exit Fullscreen" : "Fullscreen (F11)"}</span>
        </button>
        <button
          type="button"
          onClick={onSwitchToTv}
          className="inline-flex min-h-[42px] items-center gap-2 rounded-full border border-white/20 bg-black/45 px-4 text-xs font-medium text-white backdrop-blur-md transition hover:bg-white/20"
        >
          <Tv className="h-4 w-4" aria-hidden="true" />
          <span>TV Mode</span>
        </button>
        <button
          type="button"
          onClick={onExitToDesktop}
          className="inline-flex min-h-[42px] items-center gap-2 rounded-full border border-white/20 bg-black/45 px-4 text-xs font-medium text-white backdrop-blur-md transition hover:bg-white/20"
        >
          <Monitor className="h-4 w-4" aria-hidden="true" />
          <span>Desktop</span>
        </button>
      </div>

      {/* Active Cast / Handoff Banner */}
      {(activeCastTitle || nowPlaying) && (
        <div className="relative z-10 flex flex-1 flex-col justify-end px-8 pb-6 sm:px-12">
          <div className="inline-flex max-w-xl items-center gap-4 rounded-3xl border border-white/15 bg-black/45 p-4 backdrop-blur-xl">
            {nowPlaying?.artworkUrl && (
              <img
                src={nowPlaying.artworkUrl}
                alt=""
                className="h-16 w-16 rounded-2xl object-cover shadow-lg"
              />
            )}
            <div className="min-w-0">
              <div className="text-[11px] font-semibold uppercase tracking-widest text-sky-300">
                {activeCastTitle ? "Active Cast" : nowPlaying?.isPlaying ? "Now Playing" : nowPlaying?.title ? "Paused" : "Idle"}
              </div>
              <div className="truncate text-lg font-semibold text-white">
                {activeCastTitle || nowPlaying?.title}
              </div>
              {nowPlaying?.artist && (
                <div className="truncate text-sm text-white/75">{nowPlaying.artist}</div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Bottom Chromecast-style Clock + Quiet HA Pills + Phone Control Hint */}
      <footer className="absolute inset-x-0 bottom-0 z-10 flex flex-wrap items-end justify-between gap-6 px-8 pb-8 sm:px-12 sm:pb-10">
        <div className="space-y-2">
          {prefs.showClock && (
            <>
              <div
                className="text-[46px] font-bold leading-none tracking-tight text-white tabular-nums"
                style={{ textShadow: "0 4px 24px rgba(0,0,0,0.65)" }}
              >
                {timeStr}
              </div>
              <div
                className="text-base font-medium text-white/85"
                style={{ textShadow: "0 2px 12px rgba(0,0,0,0.65)" }}
              >
                {dateStr}
              </div>
            </>
          )}
          {prefs.showSmartHomePills && quietPills.length > 0 && (
            <div className="flex flex-wrap gap-2 pt-1">
              {quietPills.map((p, idx) => (
                <span
                  key={p.entity_id ?? idx}
                  className="rounded-full border border-white/15 bg-black/35 px-3 py-1 text-xs text-white/85 backdrop-blur-md"
                >
                  {p.friendly_name ? `${p.friendly_name}: ` : ""}
                  {p.state}
                  {p.unit ? ` ${p.unit}` : ""}
                </span>
              ))}
            </div>
          )}
        </div>

        <div className="space-y-1 text-right">
          <div className="inline-flex items-center gap-2 rounded-full border border-white/15 bg-black/35 px-3.5 py-1.5 text-xs text-white/80 backdrop-blur-md">
            <span className="h-2 w-2 rounded-full bg-emerald-400" aria-hidden="true" />
            <span>{deviceName}</span>
          </div>
          {prefs.showPhoneHint && (
            <p
              className="text-xs text-white/65"
              style={{ textShadow: "0 2px 10px rgba(0,0,0,0.75)" }}
            >
              Cast or control from Cevlon on your phone · Esc or double-click to exit
            </p>
          )}
        </div>
      </footer>
    </div>
  );

  return typeof document !== "undefined" ? createPortal(content, document.body) : content;
}
