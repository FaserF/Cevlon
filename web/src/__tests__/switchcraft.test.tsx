import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SwitchCraftView } from "../components/switchcraft/SwitchCraftView";
import { I18nProvider } from "../i18n";
import enDict from "../i18n/switchcraft.en.json";
import deDict from "../i18n/switchcraft.de.json";
import { formatSwitchCraftTime, normalizeAnalyzeResult } from "../lib/switchcraftApi";

describe("SwitchCraftView", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("maintains 1:1 EN/DE i18n parity and normalizes timestamps & analysis payloads", () => {
    expect(Object.keys(enDict).sort()).toEqual(Object.keys(deDict).sort());
    // Epoch seconds (Windows agent last_seen) vs epoch ms (Storage created_at)
    expect(formatSwitchCraftTime(1_767_000_000)).toMatch(/^2025-12-29/);
    expect(formatSwitchCraftTime(1_767_000_000_000)).toMatch(/^2025-12-29/);
    const norm = normalizeAnalyzeResult({
      ok: true,
      filename: "demo.msi",
      analysis: { installer_type: "MSI", product_code: "{ABC}", package_family_name: "Demo.Pkg" },
    });
    expect(norm.msi_product_code).toBe("{ABC}");
    expect(norm.msix_package_family).toBe("Demo.Pkg");
    expect(norm.engine).toBe("MSI");
  });

  it("uses live launcher plugin toggle endpoint when enabling opt-in SwitchCraft", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ ok: true, slug: "switchcraft", enabled: true }), { status: 200 }),
    );
    const onEnable = vi.fn();

    render(
      <I18nProvider>
        <SwitchCraftView optInDisabled={true} onEnablePlugin={onEnable} />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("button", { name: "Enable SwitchCraft" }));
    await waitFor(() => expect(onEnable).toHaveBeenCalledTimes(1));
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/launcher/plugins/switchcraft/toggle"),
      expect.objectContaining({ method: "POST", body: JSON.stringify({ enabled: true }) }),
    );
    expect(screen.getByRole("tab", { name: /Directory & Entra/i })).toBeTruthy();
    expect(screen.getByRole("tab", { name: /Exchange & Tickets/i })).toBeTruthy();
  });

  it("supports Dashboard, Intune camelCase fallback, Stacks Deploy, Tickets, AI Helper, and relay error state", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/windows-agent/status")) {
        return new Response(
          JSON.stringify({ windows_agent_online: true, agents: [{ agent_id: "w1", hostname: "Workstation", last_seen: 1_767_000_000 }] }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/dashboard")) {
        return new Response(
          JSON.stringify({
            ok: true,
            totals: { history: 7, library: 2, stacks: 1, artifacts: 0, artifact_bytes: 0, windows_agents_online: 1 },
            installer_breakdown: { MSI: 4 },
            daily_activity: [{ date: "2026-12-26", count: 3 }],
            recent_history: [],
            artifacts: [],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/intune/apps")) {
        return new Response(JSON.stringify({ apps: [{ id: "a1", displayName: "7-Zip Win32", displayVersion: "24.09" }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/intune/scripts")) {
        return new Response(JSON.stringify({ scripts: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/intune/permissions")) {
        return new Response(JSON.stringify({ valid_jwt: true, roles: ["DeviceManagementApps.ReadWrite.All"], scopes: [], missing_recommended: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/intune/news")) {
        return new Response(JSON.stringify({ items: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/stacks/st1/deploy")) {
        return new Response(JSON.stringify({ ok: true, filename: "deploy-st1.ps1", script: "winget install --id 7zip.7zip" }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/stacks")) {
        return new Response(JSON.stringify({ items: [{ id: "st1", name: "Base Workstation", app_ids: ["7zip.7zip"] }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/tickets")) {
        return new Response(JSON.stringify({ ok: true, provider: "jira", tickets: [{ key: "IT-42", fields: { summary: "Deploy VLC" } }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/exchange/mailboxes")) {
        return new Response(JSON.stringify({ ok: true, mailboxes: [{ id: "m1", displayName: "Ops", mail: "ops@example.org" }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/ai/chat")) {
        return new Response(JSON.stringify({ ok: true, reply: "Exit code 1603: check install log.", source: "offline_heuristic" }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/windows-relay/detect")) {
        return new Response(JSON.stringify({ ok: true, action: "detect", result: { ok: false, error: "missing rule" } }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true, items: [] }), { status: 200 });
    });

    render(
      <I18nProvider>
        <SwitchCraftView />
      </I18nProvider>,
    );

    const sidebar = screen.getByRole("tablist", { name: "SwitchCraft Packaging" });
    expect(sidebar.getAttribute("data-sidebar")).toBe("switchcraft-labeled");
    expect(screen.getByRole("tab", { name: "Intune Packaging" }).textContent).toBe("Intune");

    fireEvent.click(screen.getByRole("tab", { name: "Dashboard" }));
    await waitFor(() => expect(screen.getByText("Packaging Dashboard")).toBeTruthy());
    expect(screen.getByText("7")).toBeTruthy();

    fireEvent.click(screen.getByRole("tab", { name: "Intune Packaging" }));
    await waitFor(() => expect(screen.getByText("7-Zip Win32")).toBeTruthy());
    expect(screen.getByText(/DeviceManagementApps.ReadWrite.All/)).toBeTruthy();

    fireEvent.click(screen.getByRole("tab", { name: "Stacks & History" }));
    await waitFor(() => expect(screen.getByText("Base Workstation")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: /Deploy Stack Base Workstation/i }));
    await waitFor(() => expect(screen.getByText(/winget install --id 7zip\.7zip/)).toBeTruthy());

    fireEvent.click(screen.getByRole("tab", { name: "Exchange & Tickets" }));
    const refreshBtns = screen.getAllByRole("button", { name: "Refresh" });
    fireEvent.click(refreshBtns[refreshBtns.length - 1]);
    await waitFor(() => expect(screen.getByText("IT-42")).toBeTruthy());
    expect(screen.getByText("Deploy VLC")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "AI Helper" }));
    fireEvent.click(screen.getByRole("button", { name: "Exit code 1603" }));
    await waitFor(() => expect(screen.getByText(/check install log/)).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Close" }));

    fireEvent.click(screen.getByRole("tab", { name: "Windows Local Tools" }));
    const runButtons = screen.getAllByRole("button", { name: "Run" });
    fireEvent.click(runButtons[0]);
    await waitFor(() => expect(screen.getByText(/missing rule/)).toBeTruthy());
    expect(screen.getByText(/missing rule/).getAttribute("data-relay-ok")).toBe("false");
  });
});
