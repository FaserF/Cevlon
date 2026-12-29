// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it, beforeEach } from "vitest";
import { normalizeUiMode, readStoredUiMode, readUrlUiModeOverride, resolveUiMode, saveUiMode } from "./uiMode";

describe("uiMode", () => {
  beforeEach(() => {
    const store = new Map<string, string>();
    Object.defineProperty(globalThis, "localStorage", {
      configurable: true,
      value: {
        getItem: (k: string) => store.get(k) ?? null,
        setItem: (k: string, v: string) => { store.set(k, v); },
        removeItem: (k: string) => { store.delete(k); },
      },
    });
  });

  it("defaults to auto and normalizes aliases", () => {
    expect(readStoredUiMode()).toBe("auto");
    expect(normalizeUiMode("couch")).toBe("tv");
    expect(normalizeUiMode("big-picture")).toBe("tv");
    expect(normalizeUiMode("cast-only")).toBe("cast-only");
    expect(normalizeUiMode("ambient")).toBe("cast-only");
    expect(normalizeUiMode("phone")).toBe("mobile");
    expect(normalizeUiMode("pc")).toBe("desktop");
    expect(normalizeUiMode("invalid")).toBe("auto");
  });

  it("parses url mode overrides cleanly", () => {
    expect(readUrlUiModeOverride("?mode=cast-only")).toBe("cast-only");
    expect(readUrlUiModeOverride("?cast_only=1")).toBe("cast-only");
    expect(readUrlUiModeOverride("?mode=tv")).toBe("tv");
    expect(readUrlUiModeOverride("?mode=desktop")).toBe("desktop");
    expect(readUrlUiModeOverride("?foo=bar")).toBeNull();
  });

  it("persists explicit modes and resolves deterministically", () => {
    saveUiMode("tv");
    expect(readStoredUiMode()).toBe("tv");
    expect(resolveUiMode("tv")).toBe("tv");
    saveUiMode("cast-only");
    expect(readStoredUiMode()).toBe("cast-only");
    expect(resolveUiMode("cast-only")).toBe("cast-only");
    expect(resolveUiMode("desktop")).toBe("desktop");
    expect(resolveUiMode("mobile")).toBe("mobile");
  });
});
