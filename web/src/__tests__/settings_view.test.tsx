import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SettingsView } from "../components/SettingsView";
import { resetSessionAuthCache } from "../lib/sessionAuth";
import { I18nProvider } from "../i18n";

function createMemoryStorage(): Storage {
  const store = new Map<string, string>();
  return {
    get length() { return store.size; },
    clear() { store.clear(); },
    getItem(k: string) { return store.get(k) ?? null; },
    key(i: number) { return Array.from(store.keys())[i] ?? null; },
    removeItem(k: string) { store.delete(k); },
    setItem(k: string, v: string) { store.set(k, v); },
  };
}

describe("SettingsView (5-group Settings & embedded hub)", () => {
  beforeEach(() => {
    vi.stubGlobal("localStorage", createMemoryStorage());
    resetSessionAuthCache(true);
  });

  afterEach(() => {
    resetSessionAuthCache(null);
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("renders 5 settings groups, 3-tab Plugins & Updates hub, toggles flags, switches theme/preset, and syncs via /api/v1/plugins/sync", async () => {
    const onFeatureChange = vi.fn();
    const onPresetChange = vi.fn();
    const onHideUnavailableChange = vi.fn();
    const onOpenSetupWizard = vi.fn();
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/updates/items")) {
        return new Response(
          JSON.stringify({ items: [{ id: "app", provider_id: "update-source-launcher-ota", category: "system", title: "Cevlon", has_update: true, installed_version: "1.0.0", latest_version: "1.1.0" }] }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/plugins/sync")) {
        return new Response(
          JSON.stringify({
            synced: true,
            last_synced_at: "2026-12-24T08:00:00Z",
            tombstones: [],
            plugins: [
              {
                id: "demo-community",
                name: "Demo Community",
                version: "1.0.0",
                enabled: true,
                installed: true,
                category: "github",
                kind: "community",
                settings_group: "advanced",
                settings_schema: { api_key: "password", auto_run: "bool" },
                settings: { api_key: "secret", auto_run: true },
              },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/plugins")) {
        return new Response(JSON.stringify({ plugins: [] }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true, items: [] }), { status: 200 });
    });
    window.localStorage.setItem("faserf_config_backup_last_ts", String(Date.now()));
    window.localStorage.setItem("faserf_web_auto_backup_enabled", "false");
    globalThis.localStorage.setItem("faserf_config_backup_last_ts", String(Date.now()));
    globalThis.localStorage.setItem("faserf_web_auto_backup_enabled", "false");

    render(
      <I18nProvider>
        <SettingsView
          health={{ status: "ok", service: "hub", features: { finance: false, media: true }, upstreams: {} }}
          activePreset="default"
          hideUnavailableFeatures={false}
          onFeatureChange={onFeatureChange}
          onPresetChange={onPresetChange}
          onHideUnavailableChange={onHideUnavailableChange}
          onOpenSetupWizard={onOpenSetupWizard}
        />
      </I18nProvider>,
    );

    const nav = screen.getByRole("navigation", { name: "Settings groups" });
    expect(nav.textContent).toContain("General");
    expect(nav.textContent).toContain("Appearance");
    expect(nav.textContent).toContain("Connections");
    expect(nav.textContent).toContain("Plugins & Updates");
    expect(nav.textContent).toContain("Advanced");

    expect(screen.getByRole("tab", { name: /Updates/i })).toBeTruthy();
    expect(screen.getByRole("tab", { name: /Installed/i })).toBeTruthy();
    expect(screen.getByRole("tab", { name: /Marketplace/i })).toBeTruthy();

    fireEvent.click(screen.getByText("Light"));
    expect(document.documentElement.dataset.theme).toBe("light");

    fireEvent.click(screen.getByText("Minimal Standalone"));
    expect(onPresetChange).toHaveBeenCalledWith("minimal_standalone");

    fireEvent.click(screen.getByRole("switch", { name: "Hide unavailable features" }));
    expect(onHideUnavailableChange).toHaveBeenCalledWith(true);

    fireEvent.click(screen.getByText("Open Setup Wizard"));
    expect(onOpenSetupWizard).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole("switch", { name: "Finance & Portfolio" }));
    expect(onFeatureChange).toHaveBeenCalledWith("finance", true);

    await waitFor(() => expect(screen.getByText("Demo Community")).toBeTruthy());
    expect(screen.getByText("Plugin")).toBeTruthy();

    fireEvent.click(screen.getByRole("tab", { name: /Installed/i }));
    await waitFor(() => expect(screen.getByRole("switch", { name: "Demo Community" })).toBeTruthy());

    fireEvent.click(screen.getByText("Sync Now"));
    await waitFor(() => expect(screen.getByText("Synced with Launcher Login")).toBeTruthy());
    expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/api/v1/plugins/sync"), expect.objectContaining({ method: "POST" }));
  });

  it("mounts PluginHubService-shaped plugin into Appearance with Plugin badge and jumps via onJumpToPluginSettings", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/updates/items")) {
        return new Response(JSON.stringify({ items: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/plugins/sync")) {
        return new Response(
          JSON.stringify({
            synced: true,
            last_synced_at: "2026-12-24T08:00:00Z",
            tombstones: [],
            plugins: [
              {
                id: "hub-appearance",
                name: "Hub Appearance Addon",
                version: "2.1.0",
                enabled: true,
                installed: true,
                schema: { enabled: "bool", server_url: "str" },
                settings_placement: {
                  target_group: "appearance",
                  mount_mode: "subpage",
                  order: 120,
                },
                settings: { enabled: true, server_url: "https://example.invalid" },
              },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/plugins")) {
        return new Response(JSON.stringify({ plugins: [] }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true, items: [] }), { status: 200 });
    });

    window.localStorage.setItem("faserf_config_backup_last_ts", String(Date.now()));
    window.localStorage.setItem("faserf_web_auto_backup_enabled", "false");
    globalThis.localStorage.setItem("faserf_config_backup_last_ts", String(Date.now()));
    globalThis.localStorage.setItem("faserf_web_auto_backup_enabled", "false");

    const { container } = render(
      <I18nProvider>
        <SettingsView
          health={{ status: "ok", service: "hub", features: {}, upstreams: {} }}
          initialHubTab="installed"
        />
      </I18nProvider>,
    );

    const appearanceSection = container.querySelector("#settings-pillar-appearance") as HTMLElement;
    await waitFor(() => {
      const pluginCard = appearanceSection.querySelector("#plugin-settings-hub-appearance") as HTMLElement | null;
      expect(pluginCard).toBeTruthy();
      expect(pluginCard?.textContent).toContain("Hub Appearance Addon");
      expect(pluginCard?.textContent).toContain("Plugin");
    });

    const pluginCard = container.querySelector("#plugin-settings-hub-appearance") as HTMLElement;
    const scrollSpy = vi.fn();
    pluginCard.scrollIntoView = scrollSpy;

    const installedRow = await waitFor(
      () => container.querySelector("[data-installed-plugin='hub-appearance']") as HTMLElement,
    );
    const settingsBtn = Array.from(installedRow.querySelectorAll("button")).find((b) =>
      b.textContent?.includes("Settings"),
    );
    expect(settingsBtn).toBeTruthy();
    fireEvent.click(settingsBtn!);

    await waitFor(() => {
      expect(scrollSpy).toHaveBeenCalled();
      expect(document.activeElement).toBe(pluginCard);
    });
    const appearanceNavBtn = Array.from(
      screen.getByRole("navigation", { name: "Settings groups" }).querySelectorAll("button"),
    ).find((b) => b.textContent?.includes("Appearance"));
    expect(appearanceNavBtn?.getAttribute("aria-current")).toBe("true");
  });
});
