// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import type { TVAppearance, TVChannel, TVPinnedApp, TVWallpaper } from "./tvStudioTypes";
import { DEFAULT_APPEARANCE, DEFAULT_CHANNELS, DEFAULT_WALLPAPER } from "./tvStudioTypes";

export interface TvLivePreviewCanvasProps {
  deviceName?: string;
  channels?: TVChannel[];
  pinnedApps?: TVPinnedApp[];
  wallpaper?: TVWallpaper | null;
  appearance?: TVAppearance;
  screenshotUrl?: string | null;
  showScreenshot?: boolean;
  onSelectChannel?: (channelId: string) => void;
}

const SIZE_WIDTH_CLASSES: Record<"S" | "M" | "L", string> = {
  S: "w-24 h-14",
  M: "w-32 h-20",
  L: "w-44 h-24",
};

export const TvLivePreviewCanvas = ({
  deviceName = "Living Room TV",
  channels = DEFAULT_CHANNELS,
  pinnedApps = [],
  wallpaper = DEFAULT_WALLPAPER,
  appearance = DEFAULT_APPEARANCE,
  screenshotUrl = null,
  showScreenshot = false,
  onSelectChannel,
}: TvLivePreviewCanvasProps) => {
  const [clock, setClock] = useState(() =>
    new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }),
  );
  const [slideIdx, setSlideIdx] = useState(0);

  useEffect(() => {
    const id = setInterval(() => {
      setClock(new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }));
    }, 30_000);
    return () => clearInterval(id);
  }, []);

  const sources = wallpaper?.sources?.filter(Boolean) ?? [];
  useEffect(() => {
    if (wallpaper?.mode !== "carousel" || sources.length < 2) return;
    const ms = Math.max(5, wallpaper.interval || 30) * 1000;
    const id = setInterval(() => setSlideIdx((p) => (p + 1) % sources.length), ms);
    return () => clearInterval(id);
  }, [wallpaper?.mode, wallpaper?.interval, sources.length]);

  const visibleChannels = [...channels]
    .filter((ch) => ch.visible)
    .sort((a, b) => a.order - b.order);
  const activePinned = [...pinnedApps]
    .filter((a) => a.pinned)
    .sort((a, b) => a.order - b.order);
  const bgUrl = !appearance.oled && wallpaper?.mode !== "solid" && sources.length > 0
    ? sources[slideIdx % sources.length]
    : null;
  const filterStyle = `brightness(${Math.max(40, (Number.isFinite(appearance.brightness) ? appearance.brightness : 50) + 50)}%) contrast(${Math.max(60, Number.isFinite(appearance.contrast) ? appearance.contrast : 100)}%)`;

  return (
    <div
      // @allow-hardcoded-dark simulated 16:9 TV screen bezel preview
      className="relative aspect-video w-full overflow-hidden rounded-2xl border border-white/15 bg-slate-950 text-white shadow-2xl"
      data-testid="tv-live-preview-canvas"
      style={{
        filter: filterStyle,
        backgroundColor: appearance.oled ? "#000000" : "#070b14",
        fontSize: appearance.largeText ? "1.08em" : "1em",
      }}
    >
      {showScreenshot && screenshotUrl ? (
        <img
          src={screenshotUrl}
          alt={`${deviceName} live screenshot`}
          className="h-full w-full object-contain bg-black"
        />
      ) : (
        <>
          {bgUrl && (
            <div
              className="absolute inset-0 bg-cover bg-center opacity-50 transition-all duration-700"
              style={{ backgroundImage: `url("${bgUrl}")` }}
            />
          )}
          {!appearance.oled && (
            <div className="absolute inset-0 bg-gradient-to-b from-slate-950/60 via-slate-950/75 to-slate-950/95" />
          )}

          <div className="relative z-10 flex h-full flex-col p-4 sm:p-5">
            <header className="flex items-center justify-between gap-3 pb-3">
              <nav className="flex items-center gap-2 text-xs font-medium">
                <span className="rounded-full bg-white/20 px-3 py-1 text-white">Home</span>
                <span className="rounded-full px-2.5 py-1 text-white/70">Media</span>
                <span className="rounded-full px-2.5 py-1 text-white/70">Control</span>
                <span className="rounded-full px-2.5 py-1 text-white/70">Apps</span>
              </nav>
              <div className="flex items-center gap-2 text-xs text-white/85">
                <span className="hidden sm:inline opacity-75">{deviceName}</span>
                <span id="tv-studio-clock" className="font-semibold tabular-nums">
                  {clock}
                </span>
              </div>
            </header>

            <div className="flex-1 space-y-3 overflow-y-auto pr-1">
              {visibleChannels.slice(0, 5).map((ch) => {
                if (ch.id === "hero_carousel") {
                  return (
                    <div
                      key={ch.id}
                      onClick={() => onSelectChannel?.(ch.id)}
                      className="cursor-pointer rounded-xl border border-white/15 bg-gradient-to-r from-sky-500/20 via-indigo-500/15 to-transparent p-3"
                    >
                      <p className="text-[10px] uppercase tracking-wider text-sky-300">{ch.title}</p>
                      <p className="mt-0.5 text-sm font-semibold">Featured Wallpaper &amp; Picks</p>
                    </div>
                  );
                }
                const items = ch.id === "your_apps" && activePinned.length > 0
                  ? activePinned.slice(0, ch.maxItems)
                  : Array.from({ length: Math.min(ch.maxItems, ch.size === "S" ? 6 : 5) }, (_, idx) => ({
                      id: `${ch.id}-${idx}`,
                      name: `${ch.title.split(" ")[0]} ${idx + 1}`,
                    }));
                return (
                  <section key={ch.id} onClick={() => onSelectChannel?.(ch.id)} className="cursor-pointer">
                    <div className="mb-1 flex items-center justify-between text-[11px] font-medium text-white/85">
                      <span>{ch.title}</span>
                      <span className="text-[9px] uppercase text-white/50">
                        {ch.size} · {ch.layout}
                      </span>
                    </div>
                    <div
                      className={
                        ch.layout === "grid"
                          ? "grid grid-cols-4 gap-1.5"
                          : "flex gap-1.5 overflow-hidden"
                      }
                    >
                      {items.map((item) => (
                        <div
                          key={item.id}
                          className={`${SIZE_WIDTH_CLASSES[ch.size]} ${
                            appearance.compactTiles ? "p-1" : "p-2"
                          } flex shrink-0 flex-col justify-end rounded-lg border border-white/10 bg-white/10`}
                        >
                          <span className="truncate text-[10px] text-white/90">{item.name}</span>
                        </div>
                      ))}
                    </div>
                  </section>
                );
              })}
              {visibleChannels.length === 0 && (
                <div className="flex h-32 items-center justify-center rounded-xl border border-dashed border-white/20 text-xs text-white/60">
                  All channels hidden — toggle visibility in the editor
                </div>
              )}
            </div>
          </div>
        </>
      )}
    </div>
  );
};
