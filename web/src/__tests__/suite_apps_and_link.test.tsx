import { describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import { ALL_JARVIS_MINI_APPS, SuiteAppsView } from "../components/miniapps/SuiteAppsView";
import { AntigravityView } from "../components/AntigravityView";
import { WebPhoneLinkPanel } from "../components/phonelink/WebPhoneLinkPanel";
import { WebLiveTvEpg } from "../components/media/WebLiveTvEpg";

vi.stubGlobal(
  "fetch",
  vi.fn(() => Promise.resolve({ ok: true, json: () => Promise.resolve({ ok: true, devices: [], notifications: [], sms: [], calls: [], photos: [], channels: [], agents: [], nodes: {}, accounts: [] }) })),
);

describe("Jarvis parity Web surfaces", () => {
  it("exposes all active Jarvis mini-apps plus OmniDesk & Integrations and routes AGY/Code Agents to Antigravity", () => {
    expect(ALL_JARVIS_MINI_APPS.length).toBeGreaterThanOrEqual(15);
    expect(ALL_JARVIS_MINI_APPS.find((a) => a.id === "shop_studio")).toBeUndefined();
    expect(ALL_JARVIS_MINI_APPS.find((a) => a.id === "game_seerr")).toBeUndefined();
    const agy = ALL_JARVIS_MINI_APPS.find((a) => a.id === "agy_headless");
    const coding = ALL_JARVIS_MINI_APPS.find((a) => a.id === "coding_fleet");
    expect(agy?.route).toBe("antigravity");
    expect(coding?.route).toBe("antigravity");
    render(<SuiteAppsView />);
    expect(screen.getByText("Finance & Tax")).toBeTruthy();
    expect(screen.getByText("NexScore")).toBeTruthy();
    expect(screen.getByText("Integrations (13)")).toBeTruthy();
    expect(screen.getByText("OpenWiki")).toBeTruthy();
    expect(screen.getByText("Remote & Phone Link")).toBeTruthy();
    expect(screen.getByText("OmniDesk")).toBeTruthy();
  });

  it("renders unified Antigravity view with Fleet, Coding, Agora & Node tabs", () => {
    render(<AntigravityView />);
    expect(screen.getByText("Antigravity")).toBeTruthy();
    expect(screen.getByRole("tab", { name: /Sessions/i })).toBeTruthy();
    expect(screen.getByRole("tab", { name: /Fleet/i })).toBeTruthy();
    expect(screen.getByRole("tab", { name: /Coding/i })).toBeTruthy();
    expect(screen.getByRole("tab", { name: /Agora/i })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Node" })).toBeTruthy();
  });

  it("renders Phone Link panel with SMS, Notifications, Photos, Files and Live Screen tabs", () => {
    render(<WebPhoneLinkPanel />);
    expect(screen.getByText("Phone Link & Remote Screen")).toBeTruthy();
    expect(screen.getByRole("tab", { name: "SMS & Calls" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Notifications" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Photos" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Files" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Live Screen" })).toBeTruthy();
  });

  it("renders Live TV 2D EPG panel", () => {
    render(<WebLiveTvEpg />);
    expect(screen.getByText("Live TV & 2D EPG (Jellyfin / Emby)")).toBeTruthy();
  });
});
