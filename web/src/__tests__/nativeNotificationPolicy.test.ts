import { afterEach, describe, expect, it, vi } from "vitest";
import { WebPushManager } from "../lib/faserf-notifications/webPush";

describe("WebPushManager native-first policy", () => {
  const originalNavigator = globalThis.navigator;

  afterEach(() => {
    vi.restoreAllMocks();
    Object.defineProperty(globalThis, "navigator", { value: originalNavigator, configurable: true });
  });

  it("suppresses duplicate in-app overlays only when native permission is granted", () => {
    expect(WebPushManager.shouldSuppressInAppOverlay("granted")).toBe(true);
    expect(WebPushManager.shouldSuppressInAppOverlay("default")).toBe(false);
    expect(WebPushManager.shouldSuppressInAppOverlay("denied")).toBe(false);
  });

  it("syncs and clears the PWA app badge via Badging API", async () => {
    const setAppBadge = vi.fn().mockResolvedValue(undefined);
    const clearAppBadge = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(globalThis, "navigator", {
      value: { setAppBadge, clearAppBadge },
      configurable: true,
    });

    await WebPushManager.syncAppBadge(5);
    expect(setAppBadge).toHaveBeenCalledWith(5);
    expect(clearAppBadge).not.toHaveBeenCalled();

    await WebPushManager.syncAppBadge(0);
    expect(clearAppBadge).toHaveBeenCalledTimes(1);
  });
});
