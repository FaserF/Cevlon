// SPDX-License-Identifier: GPL-3.0-only
import React, { useState, useCallback, useEffect } from "react";
import { createPortal } from "react-dom";
import { TvLivePreviewCanvas } from "./TvLivePreviewCanvas";
import { useDialogA11y } from "../../lib/useDialogA11y";
import * as TvStudioTypes from "./tvStudioTypes";
import { fetchDevices, fetchDeviceState, applyDeviceUpdates, captureDeviceScreenshot, toggleChannelVisibility } from "./tvStudioTypes";

const CARD_SIZES = ["S", "M", "L"] as const;

export const TvStudioView = ({
  initialDeviceId,
}: {
  initialDeviceId?: string;
}) => {
  const [deviceId, setDeviceId] = useState<string | undefined>(initialDeviceId);
  const [devices, setDevices] = useState<{ device_id: string; name: string }[]>([]);
  const [loadingDevices, setLoadingDevices] = useState(true);
  const [devicesError, setDevicesError] = useState<string | null>(null);
  const [devicesRetry, setDevicesRetry] = useState(0);
  const [deviceState, setDeviceState] = useState<any>(null);
  const [channels, setChannels] = useState<any[]>([]);
  const [pinnedApps, setPinnedApps] = useState<any[]>([]);
  const [newPinnedApp, setNewPinnedApp] = useState("");
  const [appearance, setAppearance] = useState<TvStudioTypes.TVAppearance>(TvStudioTypes.DEFAULT_APPEARANCE);
  const [wallpaper, setWallpaper] = useState<TvStudioTypes.TVWallpaper>(TvStudioTypes.DEFAULT_WALLPAPER);
  const [maxItems, setMaxItems] = useState(10);
  const [cardSize, setCardSize] = useState<TvStudioTypes.CardSize>("M");
  const [layout, setLayout] = useState<"row" | "grid">("row");
  const [isPushingLive, setIsPushingLive] = useState(false);
  const [autoSync, setAutoSync] = useState(false);
  const [showScreenshot, setShowScreenshot] = useState(false);
  const [screenshotUrl, setScreenshotUrl] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const screenshotDialogRef = useDialogA11y({ open: showScreenshot, onClose: () => setShowScreenshot(false) });

  useEffect(() => {
    let mounted = true;
    setLoadingDevices(true); setDevicesError(null);
    fetchDevices()
      .then((data) => { if (!mounted) return; setDevices(data.devices); if (!initialDeviceId && data.devices.length > 0) setDeviceId(data.devices[0].device_id); })
      .catch((err) => { if (!mounted) return; setDevices([]); setDevicesError(err instanceof Error ? err.message : "Failed to load TV devices"); })
      .finally(() => { if (mounted) setLoadingDevices(false); });
    return () => { mounted = false; };
  }, [initialDeviceId, devicesRetry]);

  // Load device state when device changes
  useEffect(() => {
    let mounted = true;
    if (deviceId) {
      fetchDeviceState(deviceId)
        .then((state) => {
          if (mounted && state) {
            setDeviceState(state);
            setChannels(state.channels || []);
            setPinnedApps(state.pinned_apps || []);
            setAppearance(state.appearance || TvStudioTypes.DEFAULT_APPEARANCE);
            setWallpaper(state.wallpaper || TvStudioTypes.DEFAULT_WALLPAPER);
          }
        })
        .catch(() => {
          if (mounted) {
            setDeviceState(null);
          }
        });
    } else {
      setDeviceState(null);
      setChannels([]);
      setPinnedApps([]);
    }
    return () => { mounted = false; };
  }, [deviceId]);

  const handleApply = useCallback(async (_updates: any) => {
    if (!deviceId) return;
    setIsPushingLive(true);
    setActionError(null);
    try {
      const result = await applyDeviceUpdates(deviceId, {
        channels,
        pinned_apps: pinnedApps,
        wallpaper,
        appearance,
      });
      const refreshed = await fetchDeviceState(deviceId);
      if (refreshed) setDeviceState(refreshed);
      return result;
    } catch (err) {
      setActionError(err instanceof Error ? err.message : "Failed to apply TV updates");
      return null;
    } finally {
      setIsPushingLive(false);
    }
  }, [deviceId, channels, pinnedApps, appearance, wallpaper]);

  const handleCaptureScreenshot = useCallback(async () => {
    if (!deviceId) return;
    setActionError(null);
    try {
      const result = await captureDeviceScreenshot(deviceId);
      setScreenshotUrl(result.url);
      setShowScreenshot(true);
    } catch (err) {
      setActionError(err instanceof Error ? err.message : "Failed to capture screenshot");
    }
  }, [deviceId]);

  // Auto-sync effect
  useEffect(() => {
    if (autoSync && deviceId && deviceState) {
      const interval = setInterval(() => {
        void handleApply({});
      }, 30000);
      return () => clearInterval(interval);
    }
  }, [autoSync, deviceId, deviceState, handleApply]);

  if (!deviceId || !deviceState) {
    return (
      <div className="p-8 text-center">
        <h2>TV Studio</h2>
        {loadingDevices ? (
          <p className="mt-2 text-sm text-[var(--faserf-text-muted)]">Loading TV devices…</p>
        ) : devicesError ? (
          <div role="alert" className="mt-2 space-y-2">
            <p className="text-sm text-[var(--faserf-err)]">{devicesError}</p>
            <button type="button" onClick={() => setDevicesRetry((n) => n + 1)} className="rounded border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 py-1.5 text-sm text-[var(--faserf-text)] hover:bg-[var(--faserf-surface-3)]">Retry</button>
          </div>
        ) : devices.length > 0 ? (
          <><p>Select a device to begin</p><select aria-label="Select TV device" value={deviceId ?? ""} onChange={(e) => { if (e.target.value) setDeviceId(e.target.value); }} className="mt-2 rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 py-2 text-sm text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"><option value="">Select a TV…</option>{devices.map((d) => (<option key={d.device_id} value={d.device_id}>{d.name}</option>))}</select></>
        ) : (
          <p className="mt-2 text-sm text-[var(--faserf-text-muted)]">No devices available</p>
        )}
      </div>
    );
  }

  const visibleChannels = channels.filter((c: any) => c.visible);
  const allChannels = channels;

  return (
    <div className="bg-[var(--faserf-bg)] text-[var(--faserf-text)] min-h-0 flex-1 rounded-2xl">
      {/* Header */}
      <header className="border-b border-[var(--faserf-border)] p-4 bg-[var(--faserf-surface-1)]">
        <h1 className="text-xl font-medium">TV Studio</h1>
        <div className="flex items-center gap-4">
          <span className="text-sm text-[var(--faserf-text)]">
            {deviceState.name || deviceId}
          </span>
          <button
            onClick={() => setDeviceId(undefined)}
            className="text-[var(--faserf-accent)] hover:underline"
          >
            Disconnect
          </button>
        </div>
      </header>

      {/* Main content */}
      <main className="p-4 grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-3">
        {/* Left: Live Preview */}
        <div className="lg:col-span-2">
          <h2 className="text-sm font-medium mb-2">Live 16:9 Preview</h2>
          <TvLivePreviewCanvas
            deviceName={devices.find((d) => d.device_id === deviceId)?.name ?? deviceId ?? "Living Room TV"}
            channels={channels.length > 0 ? channels : TvStudioTypes.DEFAULT_CHANNELS}
            pinnedApps={pinnedApps}
            wallpaper={wallpaper}
            appearance={appearance}
            screenshotUrl={screenshotUrl}
            showScreenshot={showScreenshot}
          />
        </div>

        {/* Right: Controls */}
        <div className="space-y-4">
          {/* Channels & Order Tab */}
          <div>
            <h2 className="text-sm font-medium mb-2">Channels & Order</h2>
            
            {/* Channel list with reorder and visibility controls */}
            <div className="space-y-2" style={{ maxHeight: '400px', overflowY: 'auto' }}>
              {allChannels.map((ch: any, idx: number) => (
                <div
                  key={ch.id}
                  className="flex items-center gap-2 p-2 rounded bg-[var(--faserf-surface-2)]"
                  style={{ flexDirection: layout === 'row' ? 'row' : 'column' }}
                >
                  <input
                    type="checkbox"
                    checked={ch.visible}
                    onChange={() => setChannels((prev) => toggleChannelVisibility(prev, ch.id))}
                    className="rounded w-4 h-4"
                  />
                  <span
                    onClick={() => setCardSize(ch.size)}
                    className="flex-1 text-sm cursor-pointer"
                  >
                    {ch.title} ({ch.size})
                  </span>
                  <button
                    className="text-[var(--faserf-accent)] text-xs hover:underline disabled:opacity-50"
                    disabled={isPushingLive}
                    onClick={() => void handleApply({})}
                  >
                    Apply
                  </button>
                </div>
              ))}
            </div>

            {/* Channel controls */}
            <div className="mt-2 p-2 rounded bg-[var(--faserf-surface-1)]">
              <label className="text-xs">Card Size:</label>
              <select
                aria-label="Card size"
                value={cardSize}
                onChange={(e) => {
                  const nextSize = e.target.value as TvStudioTypes.CardSize;
                  setCardSize(nextSize);
                  setChannels((prev) => prev.map((c) => ({ ...c, size: nextSize })));
                }}
                className="mt-1 rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2 py-1 text-xs text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              >
                {CARD_SIZES.map((size) => (
                  <option key={size} value={size}>
                    {size}
                  </option>
                ))}
              </select>
              <label className="text-xs ml-2">Layout:</label>
              <select
                aria-label="Layout"
                value={layout}
                onChange={(e) => {
                  const nextLayout = e.target.value as "row" | "grid";
                  setLayout(nextLayout);
                  setChannels((prev) => prev.map((c) => ({ ...c, layout: nextLayout })));
                }}
                className="mt-1 rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2 py-1 text-xs text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              >
                <option value="row">Row</option>
                <option value="grid">Grid</option>
              </select>
              <label className="text-xs ml-2">Max Items:</label>
              <select
                aria-label="Max items"
                value={maxItems}
                onChange={(e) => {
                  const nextMax = parseInt(e.target.value, 10);
                  if (!Number.isFinite(nextMax) || nextMax <= 0) return;
                  setMaxItems(nextMax);
                  setChannels((prev) => prev.map((c) => ({ ...c, maxItems: nextMax })));
                }}
                className="mt-1 rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2 py-1 text-xs text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              >
                <option value={10}>10</option>
                <option value={15}>15</option>
                <option value={20}>20</option>
              </select>
            </div>
          </div>

          {/* Pinned Apps Tab */}
          <div>
            <h2 className="text-sm font-medium mb-2">Pinned Apps</h2>
            <div className="space-y-2" style={{ maxHeight: '200px', overflowY: 'auto' }}>
              {pinnedApps.map((app: any, idx: number) => (
                <div
                  key={app.id}
                  className="flex items-center gap-2 p-2 rounded bg-[var(--faserf-surface-2)]"
                >
                  <span className="flex-1 text-sm truncate">{app.name}</span>
                  <button
                    className="text-[var(--faserf-accent)] text-xs hover:underline"
                    onClick={() => setPinnedApps(prev => prev.filter((a: any) => a.id !== app.id))}
                  >
                    Remove
                  </button>
                </div>
              ))}
            </div>
            <div className="mt-2 p-2 rounded bg-[var(--faserf-surface-1)]">
              <label className="text-xs">Add Pinned App:</label>
              <input
                type="text"
                aria-label="Add pinned app name"
                value={newPinnedApp}
                onChange={(e) => setNewPinnedApp(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter" && newPinnedApp.trim()) {
                    const name = newPinnedApp.trim();
                    setPinnedApps((prev) => [...prev, { id: `${Date.now()}-${name.toLowerCase().replace(/[^a-z0-9]+/g, "-")}`, name }]);
                    setNewPinnedApp("");
                  }
                }}
                placeholder="App name"
                className="mt-1 w-full rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2.5 py-1.5 text-sm text-[var(--faserf-text)] placeholder:text-[var(--faserf-text-muted)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              />
              <button
                type="button"
                disabled={!newPinnedApp.trim()}
                onClick={() => {
                  const name = newPinnedApp.trim();
                  if (!name) return;
                  setPinnedApps((prev) => [...prev, { id: `${Date.now()}-${name.toLowerCase().replace(/[^a-z0-9]+/g, "-")}`, name }]);
                  setNewPinnedApp("");
                }}
                className="mt-1 px-2 rounded bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)] text-sm disabled:opacity-50"
              >
                Pin
              </button>
            </div>
          </div>

          {/* Wallpaper & Theme Tab */}
          <div>
            <h2 className="text-sm font-medium mb-2">Wallpaper & Theme</h2>
            <div>
              <label className="text-xs">Mode:</label>
              <select
                aria-label="Wallpaper mode"
                value={wallpaper.mode}
                onChange={(e) => setWallpaper({ ...wallpaper, mode: e.target.value as TvStudioTypes.TVWallpaper["mode"] })}
                className="mt-1 w-full rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2.5 py-1.5 text-sm text-[var(--faserf-text)] placeholder:text-[var(--faserf-text-muted)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              >
                <option value="solid">Solid</option>
                <option value="carousel">Carousel</option>
                <option value="custom">Custom</option>
              </select>
            </div>
            <div className="mt-2">
              <label className="text-xs">Interval (seconds):</label>
              <input
                type="number"
                min={5}
                max={3600}
                value={wallpaper.interval}
                onChange={(e) => {
                  const v = Number.parseInt(e.target.value, 10);
                  if (Number.isFinite(v)) setWallpaper({ ...wallpaper, interval: v });
                }}
                onBlur={(e) => {
                  const v = Number.parseInt(e.target.value, 10);
                  setWallpaper({ ...wallpaper, interval: Number.isFinite(v) ? Math.min(3600, Math.max(5, v)) : 30 });
                }}
                className="mt-1 w-full rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2.5 py-1.5 text-sm text-[var(--faserf-text)] placeholder:text-[var(--faserf-text-muted)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              />
            </div>
            <div className="mt-2 space-y-2">
              <label className="text-xs">Theme:</label>
              <select
                aria-label="Theme"
                value={appearance.theme}
                onChange={(e) => setAppearance({ ...appearance, theme: e.target.value as TvStudioTypes.TVAppearance["theme"] })}
                className="mt-1 w-full rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2.5 py-1.5 text-sm text-[var(--faserf-text)] placeholder:text-[var(--faserf-text-muted)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              >
                <option value="light">Light</option>
                <option value="dark">Dark</option>
              </select>
              <label className="text-xs ml-2">Contrast:</label>
              <input
                type="number"
                min={50}
                max={150}
                value={appearance.contrast}
                onChange={(e) => {
                  const v = Number.parseInt(e.target.value, 10);
                  if (Number.isFinite(v)) setAppearance({ ...appearance, contrast: v });
                }}
                onBlur={(e) => {
                  const v = Number.parseInt(e.target.value, 10);
                  setAppearance({ ...appearance, contrast: Number.isFinite(v) ? Math.min(150, Math.max(50, v)) : 100 });
                }}
                className="mt-1 w-full rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2.5 py-1.5 text-sm text-[var(--faserf-text)] placeholder:text-[var(--faserf-text-muted)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              />
              <label className="text-xs ml-2">Brightness:</label>
              <input
                type="number"
                min={10}
                max={150}
                value={appearance.brightness}
                onChange={(e) => {
                  const v = Number.parseInt(e.target.value, 10);
                  if (Number.isFinite(v)) setAppearance({ ...appearance, brightness: v });
                }}
                onBlur={(e) => {
                  const v = Number.parseInt(e.target.value, 10);
                  setAppearance({ ...appearance, brightness: Number.isFinite(v) ? Math.min(150, Math.max(10, v)) : 50 });
                }}
                className="mt-1 w-full rounded-md border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2.5 py-1.5 text-sm text-[var(--faserf-text)] placeholder:text-[var(--faserf-text-muted)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
              />
            </div>
            <div className="mt-2">
              <label className="text-xs">Compact Tiles:</label>
              <input
                type="checkbox"
                checked={appearance.compactTiles}
                onChange={(e) => setAppearance({ ...appearance, compactTiles: e.target.checked })}
                className="rounded w-4 h-4"
              />
              <label className="ml-2 text-sm">Large Text:</label>
              <input
                type="checkbox"
                checked={appearance.largeText}
                onChange={(e) => setAppearance({ ...appearance, largeText: e.target.checked })}
                className="rounded w-4 h-4 ml-2"
              />
              <label className="ml-2 text-sm">OLED:</label>
              <input
                type="checkbox"
                checked={appearance.oled}
                onChange={(e) => setAppearance({ ...appearance, oled: e.target.checked })}
                className="rounded w-4 h-4 ml-2"
              />
            </div>
          </div>

          {/* Buttons */}
          <div className="mt-6 pt-4 border-t border-[var(--faserf-border)]">
            <button
              onClick={handleApply}
              disabled={isPushingLive}
              className="w-full py-2 px-4 rounded bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)] font-medium hover:bg-[var(--faserf-accent-hover)] transition-colors"
            >
              {isPushingLive ? "Saving..." : "Push Live to TV"}
            </button>
            <label className="mt-2 flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={autoSync}
                onChange={(e) => setAutoSync(e.target.checked)}
                className="rounded w-4 h-4"
              />
              <span>Auto-sync</span>
            </label>
            <button
              type="button"
              onClick={handleCaptureScreenshot}
              disabled={isPushingLive}
              className="w-full py-2 px-4 rounded mt-2 bg-[var(--faserf-surface-2)] text-[var(--faserf-text)] border border-[var(--faserf-border)] font-medium hover:bg-[var(--faserf-surface-3)] transition-colors"
            >
              {deviceState.online ? "Capture Real TV Screenshot" : "Companion Offline (503)"}
            </button>
            {actionError && (
              <p role="alert" className="mt-2 rounded border border-red-500/40 bg-red-500/10 px-2.5 py-1.5 text-xs text-red-300">
                {actionError}
              </p>
            )}
          </div>
        </div>
      </main>

      {/* Screenshot Modal */}
      {showScreenshot &&
        createPortal(
          <div
            ref={screenshotDialogRef}
            tabIndex={-1}
            role="dialog"
            aria-modal="true"
            aria-label="TV Screenshot"
            onKeyDown={(e) => { if (e.key === "Escape") { e.stopPropagation(); setShowScreenshot(false); } }}
            onClick={() => setShowScreenshot(false)}
            className="fixed inset-0 bg-black/60 backdrop-blur z-50 flex items-center justify-center"
          >
            <img
              src={screenshotUrl ?? undefined}
              alt="TV Screenshot"
              onClick={(e) => e.stopPropagation()}
              className="max-w-full max-h-[80vh] rounded bg-white"
            />
            <button
              type="button"
              aria-label="Close screenshot"
              onClick={() => setShowScreenshot(false)}
              className="absolute top-4 right-4 text-[var(--faserf-text)] hover:text-[var(--faserf-accent)]"
            >
              ✕
            </button>
          </div>,
          document.body,
        )}
    </div>
  );
};