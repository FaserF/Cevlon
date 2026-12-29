// SPDX-License-Identifier: GPL-3.0-only
import { act, fireEvent, render, renderHook, screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import * as apiModule from "../lib/api";
import * as sessionAuthModule from "../lib/sessionAuth";
import { UiModeAndCastCard } from "../components/UiModeAndCastCard";
import { WebAmbientScreensaver } from "../components/WebAmbientScreensaver";
import { WebTvShell } from "../components/WebTvShell";
import {
  DEFAULT_CAST_ONLY_PREFS,
  readCastOnlyPrefs,
  saveCastOnlyPrefs,
  shouldCastOnlyReturnToAmbient,
  shouldWebAutoEnterCastOnly,
} from "../lib/castOnlyPrefs";
import { controlHandoff } from "../lib/handoffApi";
import { useHandoffBus } from "../lib/useHandoffBus";

describe("Web Cast-Only Ambient Mode", () => {
  it("renders clock, phone-control hint, quiet pills, and handles mode switches", () => {
    const onSwitchToTv = vi.fn();
    const onExitToDesktop = vi.fn();
    const requestFullscreen = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(document.documentElement, "requestFullscreen", {
      configurable: true,
      value: requestFullscreen,
    });

    render(
      <WebAmbientScreensaver
        deviceName="Gaming PC"
        nowPlaying={{ title: "Midnight Drive", artist: "Synth Lab", isPlaying: true }}
        entities={[
          { entity_id: "sensor.temp", friendly_name: "Living Room", state: "21.5", unit: "°C" },
          { entity_id: "sensor.bad", friendly_name: "Offline", state: "unavailable" },
        ]}
        onSwitchToTv={onSwitchToTv}
        onExitToDesktop={onExitToDesktop}
      />,
    );

    expect(screen.getByRole("region", { name: /Cast-Only Ambient/i })).toBeTruthy();
    expect(screen.getByText("Gaming PC")).toBeTruthy();
    expect(screen.getByText("Midnight Drive")).toBeTruthy();
    expect(screen.getByText("Living Room: 21.5 °C")).toBeTruthy();
    expect(screen.queryByText(/Offline/)).toBeNull();
    expect(screen.getByText(/Cast or control from Cevlon on your phone/i)).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /Enter Fullscreen/i }));
    expect(requestFullscreen).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole("button", { name: /TV Mode/i }));
    expect(onSwitchToTv).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole("button", { name: /Desktop/i }));
    expect(onExitToDesktop).toHaveBeenCalledTimes(1);

    fireEvent.keyDown(window, { key: "Escape" });
    expect(onExitToDesktop).toHaveBeenCalledTimes(2);
  });

  it("allows switching from WebTvShell drawer into Cast-Only mode", () => {
    const onSwitchToCastOnly = vi.fn();
    render(
      <WebTvShell
        onNavigate={vi.fn()}
        onSwitchToCastOnly={onSwitchToCastOnly}
        onExitTvMode={vi.fn()}
      />,
    );

    fireEvent.click(screen.getByRole("button", { name: "Settings" }));
    fireEvent.click(screen.getByRole("button", { name: /Switch to Cast-Only Mode/i }));
    expect(onSwitchToCastOnly).toHaveBeenCalledTimes(1);
  });

  it("persists Cast-Only ambient preferences and honors hidden toggles", () => {
    const store = new Map<string, string>();
    Object.defineProperty(globalThis, "localStorage", {
      configurable: true,
      value: {
        getItem: (k: string) => store.get(k) ?? null,
        setItem: (k: string, v: string) => { store.set(k, v); },
        removeItem: (k: string) => { store.delete(k); },
      },
    });
    const saved = saveCastOnlyPrefs({
      ...DEFAULT_CAST_ONLY_PREFS,
      showClock: false,
      showSmartHomePills: false,
      showPhoneHint: false,
      autoDimSeconds: 0,
      idleAutoCastMinutes: 10,
      customDeviceName: "Bedroom Screen",
    });
    expect(readCastOnlyPrefs()).toEqual(saved);
    expect(shouldWebAutoEnterCastOnly(0, 999_999, false)).toBe(false);
    expect(shouldWebAutoEnterCastOnly(10, 10 * 60_000, true)).toBe(false);
    expect(shouldWebAutoEnterCastOnly(10, 10 * 60_000, false)).toBe(true);

    render(
      <WebAmbientScreensaver
        deviceName={saved.customDeviceName}
        entities={[{ entity_id: "sensor.temp", friendly_name: "Living Room", state: "21.5", unit: "°C" }]}
        prefs={saved}
        onSwitchToTv={vi.fn()}
        onExitToDesktop={vi.fn()}
      />,
    );
    expect(screen.getByText("Bedroom Screen")).toBeTruthy();
    expect(screen.queryByText(/Living Room/)).toBeNull();
    expect(screen.queryByText(/Cast or control from Cevlon on your phone/i)).toBeNull();
    expect(shouldCastOnlyReturnToAmbient(true, false, 999_000, 30, 300)).toBe(false);
    expect(shouldCastOnlyReturnToAmbient(false, false, 30_000, 30, 300)).toBe(true);
    expect(shouldCastOnlyReturnToAmbient(false, true, 60_000, 30, 300)).toBe(false);
    expect(shouldCastOnlyReturnToAmbient(false, true, 300_000, 30, 300)).toBe(true);
  });

  it("renders and persists native virtual app target, pause timer, and live Connect sync controls", () => {
    const fetchSpy = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ ok: true }), { status: 200, headers: { "Content-Type": "application/json" } }),
    );
    render(<UiModeAndCastCard />);

    fireEvent.change(screen.getByLabelText("YouTube Target App"), { target: { value: "cinema" } });
    fireEvent.change(screen.getByLabelText("DLNA Target App"), { target: { value: "music_hub" } });
    const pauseGroup = screen.getByText("Return to Ambient on Pause").parentElement!;
    fireEvent.click(within(pauseGroup).getByRole("button", { name: "10m" }));
    fireEvent.click(screen.getByLabelText("Live Connect State Sync"));

    const persisted = readCastOnlyPrefs();
    expect(persisted.youtubeTargetApp).toBe("cinema");
    expect(persisted.dlnaTargetApp).toBe("music_hub");
    expect(persisted.returnOnPauseSec).toBe(600);
    expect(persisted.liveConnectMirror).toBe(false);
    fetchSpy.mockRestore();
  });

  it("forwards extended Connect control fields and dispatches inbound remote_control WS commands", async () => {
    const fetchSpy = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ ok: true }), { status: 200, headers: { "Content-Type": "application/json" } }),
    );
    const res = await controlHandoff("tv-living", "queue_add", {
      target_app: "video_hub",
      track_id: "dQw4w9WgXcQ",
      queue_item: { video_id: "dQw4w9WgXcQ", title: "Demo" },
      shuffle: true,
      repeat_mode: "all",
    });
    expect(res.ok).toBe(true);
    const sentBody = JSON.parse(String(fetchSpy.mock.calls[0]?.[1]?.body ?? "{}")) as Record<string, unknown>;
    expect(sentBody.action).toBe("queue_add");
    expect(sentBody.target_app).toBe("video_hub");
    expect(sentBody.shuffle).toBe(true);
    expect(sentBody.repeat_mode).toBe("all");
    fetchSpy.mockRestore();

    const previewSpy = vi.spyOn(apiModule, "isPreviewMode").mockResolvedValue(false);
    const authSpy = vi.spyOn(sessionAuthModule, "hasSessionAuth").mockResolvedValue(true);
    const origWs = globalThis.WebSocket;
    let lastInstance: { onopen?: () => void; onmessage?: (ev: { data: string }) => void } | null = null;
    class FakeWebSocket {
      static OPEN = 1;
      readyState = 1;
      onopen?: () => void;
      onmessage?: (ev: { data: string }) => void;
      onerror?: () => void;
      onclose?: () => void;
      constructor() { lastInstance = this; }
      send() {}
      close() {}
    }
    Object.defineProperty(globalThis, "WebSocket", { configurable: true, value: FakeWebSocket });
    const onRemoteControl = vi.fn();
    try {
      const { unmount } = renderHook(() => useHandoffBus({ activeApp: "home", onRemoteControl }));
      await act(async () => {
        await Promise.resolve();
        await Promise.resolve();
      });
      expect(lastInstance).not.toBeNull();
      act(() => {
        lastInstance!.onopen?.();
        lastInstance!.onmessage?.({
          data: JSON.stringify({ type: "remote_control", target_device: "web", action: "next", target_app: "music_hub" }),
        });
      });
      expect(onRemoteControl).toHaveBeenCalledTimes(1);
      expect(onRemoteControl.mock.calls[0]?.[0]).toMatchObject({ action: "next", target_app: "music_hub" });
      unmount();
    } finally {
      Object.defineProperty(globalThis, "WebSocket", { configurable: true, value: origWs });
      previewSpy.mockRestore();
      authSpy.mockRestore();
    }
  });
});
