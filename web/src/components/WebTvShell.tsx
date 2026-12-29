// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import "../styles/tv-mode.css";

interface TvTile {
  id: string;
  label: string;
  color: string;
  badge?: string;
}

interface WebTvShellProps {
  onNavigate: (tab: string) => void;
  onSwitchToCastOnly?: () => void;
  onExitTvMode: () => void;
}

const TABS = [
  { id: "start", label: "Start" },
  { id: "movies", label: "Movies" },
  { id: "series", label: "Series" },
  { id: "live_tv", label: "Live TV" },
  { id: "music", label: "Music" },
  { id: "home", label: "Home" },
  { id: "hermes", label: "Hermes" },
  { id: "store", label: "Store" },
];

const DOCK_TILES: TvTile[] = [
  { id: "media", label: "Cinema", color: "#1a2e4b" },
  { id: "music", label: "Music", color: "#173832" },
  { id: "smarthome", label: "Home", color: "#332a16" },
  { id: "hermes", label: "Hermes", color: "#282047" },
  { id: "plugins", label: "Store", color: "#3a1d2f" },
  { id: "video", label: "Live TV", color: "#16324a" },
];

export function WebTvShell({ onNavigate, onSwitchToCastOnly, onExitTvMode }: WebTvShellProps) {
  const [selectedTab, setSelectedTab] = useState("start");
  const [layout, setLayout] = useState<"google_tv_tabs" | "classic_dock">("google_tv_tabs");
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [now, setNow] = useState(() => new Date());

  useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), 30_000);
    return () => window.clearInterval(id);
  }, []);

  const timeStr = now.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  const dateStr = now.toLocaleDateString([], { weekday: "short", day: "numeric", month: "short" });

  return (
    <div className="cevlon-tv-root" role="region" aria-label="Cevlon TV Mode">
      <div className="cevlon-tv-scrim-v" />
      <div className="cevlon-tv-scrim-h" />

      <header className="cevlon-tv-header">
        {layout === "google_tv_tabs" ? (
          <nav className="cevlon-tv-tabs" aria-label="TV Tabs">
            {TABS.map((t) => (
              <button
                key={t.id}
                type="button"
                className="cevlon-tv-tab"
                data-active={selectedTab === t.id}
                onClick={() => setSelectedTab(t.id)}
              >
                {t.label}
              </button>
            ))}
          </nav>
        ) : (
          <div style={{ flex: 1 }} />
        )}
        <button
          type="button"
          className="cevlon-tv-action"
          aria-label="Home Assistant"
          onClick={() => {
            onExitTvMode();
            onNavigate("smarthome");
          }}
        >
          ⌂
        </button>
        <button
          type="button"
          className="cevlon-tv-action"
          aria-label="Settings"
          onClick={() => setDrawerOpen((v) => !v)}
        >
          ⚙
        </button>
        <div className="cevlon-tv-clock-group">
          <div className="cevlon-tv-date">{dateStr}</div>
          <div className="cevlon-tv-clock">{timeStr}</div>
        </div>
      </header>

      <main className="cevlon-tv-body">
        {layout === "google_tv_tabs" && (
          <div>
            <h1 className="cevlon-tv-hero-title">Cevlon TV</h1>
            <p className="cevlon-tv-hero-sub">
              Unified Cinema, Music, Home Assistant &amp; Plugins across every screen.
            </p>
          </div>
        )}
        <div className="cevlon-tv-dock" role="list" aria-label="Your Apps">
          {DOCK_TILES.map((tile) => (
            <button
              key={tile.id}
              type="button"
              className="cevlon-tv-tile"
              style={{ backgroundColor: tile.color }}
              onClick={() => {
                onExitTvMode();
                onNavigate(tile.id);
              }}
            >
              {tile.badge && <span className="cevlon-tv-badge">{tile.badge}</span>}
              <span>{tile.label}</span>
            </button>
          ))}
          <button
            type="button"
            className="cevlon-tv-tile"
            style={{ backgroundColor: "rgba(32, 41, 56, 0.85)" }}
            aria-label="All apps"
            onClick={() => setDrawerOpen(true)}
          >
            ⊞
          </button>
        </div>
      </main>

      {drawerOpen && (
        <aside className="cevlon-tv-drawer" aria-label="TV Settings">
          <h2 className="cevlon-tv-drawer-title">Settings</h2>
          <button
            type="button"
            className="cevlon-tv-row"
            onClick={() => setLayout(layout === "google_tv_tabs" ? "classic_dock" : "google_tv_tabs")}
          >
            <span>Home screen</span>
            <span>{layout === "google_tv_tabs" ? "Tabs" : "Classic"}</span>
          </button>
          {onSwitchToCastOnly && (
            <button
              type="button"
              className="cevlon-tv-row"
              onClick={() => {
                setDrawerOpen(false);
                onSwitchToCastOnly();
              }}
            >
              <span>Switch to Cast-Only Mode</span>
              <span>›</span>
            </button>
          )}
          <button
            type="button"
            className="cevlon-tv-row"
            onClick={() => {
              setDrawerOpen(false);
              onExitTvMode();
            }}
          >
            <span>Switch to Desktop UI</span>
            <span>›</span>
          </button>
          <button type="button" className="cevlon-tv-row" onClick={() => setDrawerOpen(false)}>
            <span>Close</span>
            <span>×</span>
          </button>
        </aside>
      )}
    </div>
  );
}
