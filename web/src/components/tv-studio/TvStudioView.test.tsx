// SPDX-License-Identifier: GPL-3.0-only
import type { Mock } from "vitest";
import { describe, it, expect, beforeEach, afterEach, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { TvStudioView } from "./TvStudioView";
import { TvLivePreviewCanvas } from "./TvLivePreviewCanvas";
import * as TvStudioTypes from "./tvStudioTypes";
import { fetchDevices, fetchDeviceState, applyDeviceUpdates } from "./tvStudioTypes";

describe("TV Studio Types", () => {
  describe("DEFAULT_CHANNELS", () => {
    it("should contain all built-in channels", () => {
      const ids = TvStudioTypes.DEFAULT_CHANNELS.map((c) => c.id);
      expect(ids).toContain("hero_carousel");
      expect(ids).toContain("your_apps");
      expect(ids).toContain("continue_watching");
      expect(ids).toContain("smart_feed");
      expect(ids).toContain("jellyfin_recs");
      expect(ids).toContain("seerr_trending");
      expect(ids).toContain("music_continue");
      expect(ids).toContain("tv_inputs");
    });

    it("should have correct default values", () => {
      const hero = TvStudioTypes.DEFAULT_CHANNELS.find((c) => c.id === "hero_carousel");
      expect(hero?.visible).toBe(true);
      expect(hero?.size).toBe("L");
      expect(hero?.maxItems).toBe(5);
      expect(hero?.layout).toBe("row");
    });
  });

  describe("DEFAULT_APPEARANCE", () => {
    it("should have default appearance values", () => {
      expect(TvStudioTypes.DEFAULT_APPEARANCE.theme).toBe("light");
      expect(TvStudioTypes.DEFAULT_APPEARANCE.contrast).toBe(100);
      expect(TvStudioTypes.DEFAULT_APPEARANCE.brightness).toBe(50);
      expect(TvStudioTypes.DEFAULT_APPEARANCE.compactTiles).toBe(false);
      expect(TvStudioTypes.DEFAULT_APPEARANCE.largeText).toBe(false);
      expect(TvStudioTypes.DEFAULT_APPEARANCE.oled).toBe(false);
    });
  });

  describe("DEFAULT_WALLPAPER", () => {
    it("should have default wallpaper values", () => {
      expect(TvStudioTypes.DEFAULT_WALLPAPER.mode).toBe("carousel");
      expect(TvStudioTypes.DEFAULT_WALLPAPER.interval).toBe(30);
      expect(TvStudioTypes.DEFAULT_WALLPAPER.sources).toEqual([]);
    });
  });

  describe("reorderChannels", () => {
    it("should reorder channels correctly", () => {
      const channels: TvStudioTypes.TVChannel[] = [
        { id: "1", title: "A", visible: true, size: "M", maxItems: 10, layout: "row", order: 0 },
        { id: "2", title: "B", visible: true, size: "M", maxItems: 10, layout: "row", order: 1 },
        { id: "3", title: "C", visible: true, size: "M", maxItems: 10, layout: "row", order: 2 },
      ];

      const result = TvStudioTypes.reorderChannels(channels, 0, 2);

      // B should now be first, A should be third
      expect(result[0].id).toBe("2");
      expect(result[1].id).toBe("3");
      expect(result[2].id).toBe("1");
    });

    it("should update order indices", () => {
      const channels: TvStudioTypes.TVChannel[] = [
        { id: "1", title: "A", visible: true, size: "M", maxItems: 10, layout: "row", order: 0 },
        { id: "2", title: "B", visible: true, size: "M", maxItems: 10, layout: "row", order: 1 },
      ];

      const result = TvStudioTypes.reorderChannels(channels, 0, 1);

      expect(result[0].id).toBe("2");
      expect(result[0].order).toBe(0);
      expect(result[1].id).toBe("1");
      expect(result[1].order).toBe(1);
    });
  });

  describe("toggleChannelVisibility", () => {
    it("should toggle visibility of a channel", () => {
      const channels: TvStudioTypes.TVChannel[] = [
        { id: "1", title: "A", visible: true, size: "M", maxItems: 10, layout: "row", order: 0 },
        { id: "2", title: "B", visible: false, size: "M", maxItems: 10, layout: "row", order: 1 },
      ];

      const result = TvStudioTypes.toggleChannelVisibility(channels, "1");

      expect(result[0].visible).toBe(false);
      expect(result[1].visible).toBe(false);
    });

    it("should not affect other channels", () => {
      const channels: TvStudioTypes.TVChannel[] = [
        { id: "1", title: "A", visible: true, size: "M", maxItems: 10, layout: "row", order: 0 },
        { id: "2", title: "B", visible: true, size: "M", maxItems: 10, layout: "row", order: 1 },
      ];

      const result = TvStudioTypes.toggleChannelVisibility(channels, "1");

      expect(result[1].visible).toBe(true); // unaffected
    });
  });

  describe("togglePinnedApp", () => {
    it("should toggle pinned state of an app", () => {
      const apps: TvStudioTypes.TVPinnedApp[] = [
        { id: "1", name: "App 1", icon: "📱", pinned: true, order: 0 },
        { id: "2", name: "App 2", icon: "📱", pinned: false, order: 1 },
      ];

      const result = TvStudioTypes.togglePinnedApp(apps, "1");

      expect(result[0].pinned).toBe(false);
      expect(result[1].pinned).toBe(false); // unaffected
    });
  });
});

describe("TV Studio API Client", () => {
  beforeEach(() => {
    // Mock fetch
    globalThis.fetch = vi.fn();
  });

  describe("fetchDevices", () => {
    it("should fetch devices from API", async () => {
      (globalThis.fetch as Mock).mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          devices: [
            { device_id: "tv-1", name: "Living Room TV" },
          ],
        }),
      });

      const result = await fetchDevices();
      expect(result.devices).toHaveLength(1);
      expect(result.devices[0].name).toBe("Living Room TV");
    });

    it("should throw on error", async () => {
      (globalThis.fetch as Mock).mockResolvedValueOnce({
        ok: false,
        statusText: "Not Found",
      });

      await expect(fetchDevices()).rejects.toThrow("Failed to fetch devices: Not Found");
    });
  });

  describe("fetchDeviceState", () => {
    it("should fetch device state from API", async () => {
      (globalThis.fetch as Mock).mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          device_id: "tv-1",
          name: "Living Room TV",
          online: true,
          channels: [],
          pinned_apps: [],
          installed_apps: [],
          wallpaper: null,
          appearance: { theme: "light", contrast: 100, brightness: 50 },
          updated_at: new Date().toISOString(),
        }),
      });

      const result = await fetchDeviceState("tv-1");
      expect(result.device_id).toBe("tv-1");
      expect(result.online).toBe(true);
    });
  });

  describe("applyDeviceUpdates", () => {
    it("should apply updates to device", async () => {
      (globalThis.fetch as Mock).mockResolvedValueOnce({
        ok: true,
        json: async () => ({ ok: true, pushed_live: true, saved: true }),
      });

      const result = await applyDeviceUpdates("tv-1", {
        channels: [],
        pinned_apps: [],
      });
      expect(result).toEqual({ ok: true, pushed_live: true, saved: true });
    });

    it("should throw on error", async () => {
      (globalThis.fetch as Mock).mockResolvedValueOnce({
        ok: false,
        statusText: "Server Error",
      });

      await expect(applyDeviceUpdates("tv-1", {})).rejects.toThrow(
        "Failed to apply updates: Server Error"
      );
    });
  });
});

describe("TvStudioView device states", () => {
  const originalFetch = globalThis.fetch;

  beforeEach(() => {
    globalThis.fetch = vi.fn();
  });

  afterEach(() => {
    globalThis.fetch = originalFetch;
    vi.restoreAllMocks();
  });

  it("shows loading, error with Retry recovery, and empty states", async () => {
    (globalThis.fetch as Mock).mockReturnValueOnce(new Promise(() => {}));
    const { unmount } = render(<TvStudioView />);
    expect(screen.getByText("Loading TV devices…")).toBeTruthy();
    unmount();

    (globalThis.fetch as Mock).mockResolvedValueOnce({ ok: false, statusText: "Bad Gateway" });
    render(<TvStudioView />);
    await waitFor(() => expect(screen.getByRole("alert")).toBeTruthy());
    (globalThis.fetch as Mock).mockResolvedValueOnce({ ok: true, json: async () => ({ devices: [] }) });
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    await waitFor(() => expect(screen.getByText("No devices available")).toBeTruthy());
  });
});