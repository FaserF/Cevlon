import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SwitchCraftView } from "../components/switchcraft/SwitchCraftView";
import { I18nProvider } from "../i18n";

describe("SwitchCraftView", () => {
  afterEach(() => {
    vi.restoreAllMocks();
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

  it("supports Dashboard, Intune Packaging, Enterprise IT-Ops tabs, AI Helper, and red relay error state", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/windows-agent/status")) {
        return new Response(
          JSON.stringify({ windows_agent_online: true, agents: [{ agent_id: "w1", hostname: "Workstation" }] }),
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
        return new Response(JSON.stringify({ apps: [{ id: "a1", display_name: "7-Zip Win32", version: "24.09" }] }), { status: 200 });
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
