import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { UpdateChangelogSheet } from "../components/UpdateChangelogSheet";
import { triggerUpdateEngineCheck } from "../lib/ecosystemApi";
import { UpdatesHubPanel } from "../components/UpdatesHubPanel";
import { resetSessionAuthCache } from "../lib/sessionAuth";

vi.mock("../lib/ecosystemApi", () => ({
  fetchManagedUpdateItems: vi.fn().mockResolvedValue({
    items: [
      {
        id: "launcher",
        provider_id: "update-source-launcher-ota",
        category: "system_play",
        title: "Cevlon",
        installed_version: "1.0.0",
        latest_version: "1.2.0",
        has_update: true,
        phase: "AVAILABLE",
        supports_release_notes: true,
        supports_skip: true,
      },
      {
        id: "jellyfin:home:plugin:streamhub",
        provider_id: "update-source-jellyfin",
        category: "jellyfin",
        title: "StreamHub",
        installed_version: "1.2.3.0",
        latest_version: "1.2.3.0",
        has_update: false,
        phase: "RESTART_REQUIRED",
        supports_release_notes: false,
        supports_skip: true,
        metadata: { server_id: "home" },
      },
    ],
  }),
  fetchUpdateSettings: vi.fn().mockResolvedValue({
    settings: {
      channel: "stable",
      check_interval_hours: 24,
      auto_update_policy: "check_notify",
      silent_install: true,
      notify_mode: "os_and_badge",
      defer_during_playback: true,
      custom_repo: "",
      skipped_version: "",
      snoozed_until: 0,
    },
  }),
  saveUpdateSettings: vi.fn().mockResolvedValue({
    ok: true,
    settings: {
      channel: "dev",
      check_interval_hours: 4,
      auto_update_policy: "check_notify",
      silent_install: true,
      notify_mode: "os_and_badge",
      defer_during_playback: true,
      custom_repo: "",
      skipped_version: "",
      snoozed_until: 0,
    },
  }),
  fetchAggregatedChangelog: vi.fn().mockResolvedValue({ entries: [], categories: {}, markdown: "" }),
  fetchUpdateItemReleaseNotes: vi.fn().mockResolvedValue({ release_notes: "" }),
  installManagedUpdateItem: vi.fn(),
  skipManagedUpdateItem: vi.fn(),
  clearSkipUpdateItem: vi.fn(),
  refreshManagedUpdateItem: vi.fn(),
  runUpdateProviderAction: vi.fn().mockResolvedValue({ ok: true, message: "Restart requested" }),
  triggerUpdateEngineCheck: vi.fn().mockResolvedValue({ items: [] }),
}));

describe("UpdateChangelogSheet", () => {
  it("renders categorized sections and metadata pills", () => {
    render(
      <UpdateChangelogSheet
        releaseDate="2026-12-26"
        sha256="abcdef0123456789"
        aggregated={{
          entries: [],
          categories: {
            highlights: ["OS-style updater"],
            fixes: ["Fixed check cadence"],
          },
          markdown: "",
        }}
      />,
    );
    expect(screen.getByText("2026-12-26")).toBeTruthy();
    expect(screen.getByText(/SHA-256 abcdef012345/)).toBeTruthy();
    expect(screen.getByText("OS-style updater")).toBeTruthy();
    expect(screen.getByText("Fixed check cadence")).toBeTruthy();
  });
});

describe("UpdatesHubPanel", () => {
  beforeEach(() => { resetSessionAuthCache(true); });
  afterEach(() => { resetSessionAuthCache(null); });
  it("opens settings side sheet, switches channel, and triggers immediate re-check", async () => {
    render(<UpdatesHubPanel />);
    const settingsBtn = await screen.findByRole("button", { name: "Open update settings" });
    fireEvent.click(settingsBtn);
    const devRadio = await screen.findByRole("radio", { name: "Dev" });
    fireEvent.click(devRadio);
    await waitFor(() => {
      expect(screen.getByText(/Saved: dev · 4h/)).toBeTruthy();
      expect(triggerUpdateEngineCheck).toHaveBeenCalled();
    });
  });

  it("displays Jellyfin restart-required badge and restart action", async () => {
    render(<UpdatesHubPanel />);
    expect(await screen.findByText("StreamHub")).toBeTruthy();
    expect(screen.getByText("Restart required")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Restart Jellyfin" })).toBeTruthy();
  });
});
