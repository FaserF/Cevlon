// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { motion } from "framer-motion";
import { Bot, Disc3, Film, Home, Image, Monitor, Play, Settings, Store, Tv } from "lucide-react";
import { fetchCinemaContinueWatching, type CinemaItem } from "../media/cinemaApi";
import { WebTvHaDrawer } from "./WebTvHaDrawer";
import "../styles/tv-mode.css";

interface TvTile {
  id: string;
  label: string;
  icon: typeof Film;
  accent: string;
}

interface WebTvShellProps {
  onNavigate: (tab: string) => void;
  onSwitchToCastOnly?: () => void;
  onExitTvMode: () => void;
}

const TABS = [
  { id: "for_you", label: "For You" },
  { id: "movies", label: "Movies & TV" },
  { id: "music", label: "Music" },
  { id: "ha", label: "Home Assistant" },
  { id: "hermes", label: "Hermes AI" },
  { id: "apps", label: "Apps" },
];

const DOCK_TILES: TvTile[] = [
  { id: "media", label: "Cinema", icon: Film, accent: "rgba(30, 58, 138, 0.78)" },
  { id: "music", label: "Music", icon: Disc3, accent: "rgba(6, 95, 70, 0.78)" },
  { id: "smarthome", label: "Home", icon: Home, accent: "rgba(120, 53, 15, 0.75)" },
  { id: "hermes", label: "Hermes", icon: Bot, accent: "rgba(76, 29, 149, 0.78)" },
  { id: "plugins", label: "Store", icon: Store, accent: "rgba(131, 24, 67, 0.75)" },
  { id: "settings", label: "Settings", icon: Settings, accent: "rgba(30, 41, 59, 0.85)" },
];

const WALLPAPERS = [
  { name: "Deep Current", url: "./assets/wallpapers/flick-deep-current-4k.webp" },
  { name: "Midnight Ribbon", url: "./assets/wallpapers/flick-midnight-ribbon-4k.webp" },
  { name: "Ember Arc", url: "./assets/wallpapers/flick-ember-arc-4k.webp" },
  { name: "Twilight Islands", url: "./assets/wallpapers/flick-twilight-floating-islands-4k.webp" },
];

export function WebTvShell({ onNavigate, onSwitchToCastOnly, onExitTvMode }: WebTvShellProps) {
  const [selectedTab, setSelectedTab] = useState("for_you");
  const [wpIdx, setWpIdx] = useState(0);
  const [haDrawerOpen, setHaDrawerOpen] = useState(false);
  const [cinemaItems, setCinemaItems] = useState<CinemaItem[]>([]);
  const [now, setNow] = useState(() => new Date());

  useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), 30_000);
    return () => window.clearInterval(id);
  }, []);

  useEffect(() => {
    void fetchCinemaContinueWatching(8).then((res) => setCinemaItems(res.items ?? [])).catch(() => undefined);
  }, []);

  const wp = WALLPAPERS[wpIdx % WALLPAPERS.length];
  const heroItem = cinemaItems[0] ?? null;
  const bgUrl = selectedTab === "movies" && heroItem?.backdrop_url ? heroItem.backdrop_url : wp.url;
  const timeStr = now.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  const dateStr = now.toLocaleDateString([], { weekday: "short", day: "numeric", month: "short" });

  const openRoute = (route: string) => {
    onExitTvMode();
    onNavigate(route);
  };

  return (
    <div
      className="cevlon-tv-root"
      role="region"
      aria-label="Cevlon TV Mode"
    >
      <img
        src={bgUrl}
        alt=""
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 h-full w-full object-cover transition-opacity duration-500"
      />
      <div className="cevlon-tv-scrim-v" />
      <div className="cevlon-tv-scrim-h" />

      <header className="cevlon-tv-header">
        <div className="flex items-center gap-2 mr-1">
          <div className="flex h-8 w-8 items-center justify-center rounded-full bg-gradient-to-br from-sky-400 to-indigo-600 text-xs font-bold text-white shadow">
            <Tv className="h-4 w-4" aria-hidden="true" />
          </div>
        </div>
        <nav className="cevlon-tv-tabs" aria-label="TV Tabs">
          {TABS.map((t) => (
            <button
              key={t.id}
              type="button"
              className="cevlon-tv-tab"
              data-active={selectedTab === t.id}
              onClick={() => {
                if (t.id === "ha") setHaDrawerOpen(true);
                else setSelectedTab(t.id);
              }}
            >
              {t.label}
            </button>
          ))}
        </nav>

        <button type="button" className="cevlon-tv-action" aria-label="Cycle wallpaper" title={`Wallpaper: ${wp.name}`} onClick={() => setWpIdx((i) => (i + 1) % WALLPAPERS.length)}>
          <Image className="h-4 w-4" />
        </button>
        <button type="button" className="cevlon-tv-action" aria-label="Home Assistant Drawer" onClick={() => setHaDrawerOpen((v) => !v)}>
          <Home className="h-4 w-4" />
        </button>
        <button type="button" className="cevlon-tv-action" aria-label="Exit TV Mode" title="Switch to Desktop UI" onClick={onExitTvMode}>
          <Monitor className="h-4 w-4" />
        </button>
        {onSwitchToCastOnly && (
          <button type="button" className="cevlon-tv-action text-[11px] font-bold" aria-label="Cast-Only Mode" title="Cast-Only Mode" onClick={onSwitchToCastOnly}>
            C
          </button>
        )}
        <div className="cevlon-tv-clock-group">
          <div className="cevlon-tv-clock">{timeStr}</div>
          <div className="cevlon-tv-date">{dateStr}</div>
        </div>
      </header>

      <main className="cevlon-tv-body">
        <motion.div
          key={selectedTab}
          initial={{ opacity: 0, y: 12 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
          className="space-y-4"
        >
          {selectedTab === "movies" && cinemaItems.length > 0 ? (
            <>
              <div className="max-w-xl space-y-2">
                <div className="inline-flex items-center gap-1.5 rounded-full border border-sky-300/35 bg-sky-500/20 px-3 py-1 text-[11px] font-bold tracking-wide text-sky-200">
                  4K Dolby Vision · libmpv · AFR 23.976Hz
                </div>
                <h1 className="cevlon-tv-hero-title">{heroItem?.series_name ? `${heroItem.series_name} · ${heroItem.title}` : heroItem?.title}</h1>
                <p className="cevlon-tv-hero-sub">{heroItem?.overview || "Seamless preloading & Netflix-style Up-Next transitions."}</p>
                <button type="button" onClick={() => openRoute("media")} className="mt-2 inline-flex items-center gap-2 rounded-full bg-white px-5 py-2.5 text-sm font-bold text-slate-950 hover:scale-105 transition-transform">
                  <Play className="h-4 w-4 fill-current" /> Watch in Cinema
                </button>
              </div>
              <div className="cevlon-tv-dock" role="list" aria-label="Cinema Posters">
                {cinemaItems.slice(0, 5).map((item) => (
                  <button key={item.id} type="button" onClick={() => openRoute("media")} className="group relative h-28 w-44 shrink-0 overflow-hidden rounded-xl border border-white/15 bg-[var(--faserf-surface-2)] text-left transition-transform hover:scale-105 hover:border-sky-300">
                    {item.backdrop_url || item.image_url ? (
                      <img src={item.backdrop_url || item.image_url} alt={item.title} className="h-full w-full object-cover opacity-80 group-hover:opacity-100 transition-opacity" />
                    ) : null}
                    <div className="absolute inset-0 bg-gradient-to-t from-black/90 via-black/25 to-transparent p-2.5 flex flex-col justify-end">
                      <span className="truncate text-xs font-bold text-white">{item.series_name || item.title}</span>
                      <span className="truncate text-[10px] text-slate-300">{item.season_number ? `S${item.season_number}E${item.episode_number} · ${item.title}` : item.type}</span>
                    </div>
                  </button>
                ))}
              </div>
            </>
          ) : (
            <>
              <div className="max-w-xl">
                <h1 className="cevlon-tv-hero-title">
                  {selectedTab === "hermes" ? "Hermes AI" : selectedTab === "music" ? "Music Hub" : selectedTab === "apps" ? "Apps & Plugins" : "Cevlon"}
                </h1>
                <p className="cevlon-tv-hero-sub">
                  {selectedTab === "music"
                    ? "Gapless dual-deck audio, synced lyrics & ambient artwork mesh."
                    : "Unified Cinema, Music, Home Assistant & Plugins across every screen."}
                </p>
              </div>
              <div className="cevlon-tv-dock" role="list" aria-label="Your Apps">
                {DOCK_TILES.map((tile) => {
                  const Icon = tile.icon;
                  return (
                    <button
                      key={tile.id}
                      type="button"
                      className="cevlon-tv-tile"
                      style={{ backgroundColor: tile.accent }}
                      onClick={() => openRoute(tile.id)}
                    >
                      <Icon className="h-6 w-6" aria-hidden="true" />
                      <span>{tile.label}</span>
                    </button>
                  );
                })}
              </div>
            </>
          )}
        </motion.div>
      </main>

      <WebTvHaDrawer open={haDrawerOpen} onClose={() => setHaDrawerOpen(false)} onOpenFullSmartHome={() => openRoute("smarthome")} />
    </div>
  );
}
