import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { buildWsUrl } from "../lib/handoffBusHelpers";

describe("buildWsUrl", () => {
  const originalBaseElements = () => Array.from(document.querySelectorAll("base[href]"));

  beforeEach(() => {
    vi.stubGlobal("WebSocket", class MockWebSocket {});
    window.history.replaceState({}, "", "/");
    for (const el of originalBaseElements()) el.remove();
  });

  afterEach(() => {
    for (const el of originalBaseElements()) el.remove();
    window.history.replaceState({}, "", "/");
    vi.unstubAllGlobals();
  });

  it("resolves root and nested SPA routes against root", () => {
    const host = window.location.host;
    window.history.replaceState({}, "", "/");
    expect(buildWsUrl("/api/ws/updates")).toBe(`ws://${host}/api/ws/updates`);

    window.history.replaceState({}, "", "/settings/updates");
    expect(buildWsUrl("/api/ws/updates")).toBe(`ws://${host}/api/ws/updates`);
  });

  it("normalizes HA Ingress paths with or without trailing slash and nested sub-routes", () => {
    const host = window.location.host;
    for (const p of [
      "/api/hassio_ingress/tok123/",
      "/api/hassio_ingress/tok123",
      "/api/hassio_ingress/tok123/settings/updates",
    ]) {
      window.history.replaceState({}, "", p);
      expect(buildWsUrl("/api/ws/updates")).toBe(
        `ws://${host}/api/hassio_ingress/tok123/api/ws/updates`,
      );
    }
  });

  it("respects same-origin <base href> and preserves query strings", () => {
    const host = window.location.host;
    const base = document.createElement("base");
    base.setAttribute("href", "/subapp/");
    document.head.appendChild(base);

    expect(buildWsUrl("/api/v1/nexscore/rooms/AB12/ws?player_name=Ada")).toBe(
      `ws://${host}/subapp/api/v1/nexscore/rooms/AB12/ws?player_name=Ada`,
    );
  });

  it("ignores cross-origin <base href> and returns null without WebSocket", () => {
    const host = window.location.host;
    const base = document.createElement("base");
    base.setAttribute("href", "https://evil.example/other/");
    document.head.appendChild(base);
    expect(buildWsUrl("/api/ws/updates")).toBe(`ws://${host}/api/ws/updates`);

    vi.stubGlobal("WebSocket", undefined);
    expect(buildWsUrl("/api/ws/updates")).toBeNull();
  });

  it("blocks scheme injection, backslashes, double slashes, and path escapes", () => {
    const host = window.location.host;
    window.history.replaceState({}, "", "/api/hassio_ingress/tok123/settings");
    expect(buildWsUrl("wss://evil.example/ws")).toBeNull();
    expect(buildWsUrl("\\\\evil.example/ws")).toBeNull();
    expect(buildWsUrl("../../api/ws/updates")).toBeNull();
    expect(buildWsUrl("///evil.example/ws")).toBe(
      `ws://${host}/api/hassio_ingress/tok123/evil.example/ws`,
    );
    expect(buildWsUrl(".//api/ws/updates")).toBe(
      `ws://${host}/api/hassio_ingress/tok123/api/ws/updates`,
    );
  });
});
