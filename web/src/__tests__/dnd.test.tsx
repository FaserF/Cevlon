// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { DndStatusPanel } from "../components/dnd/DndStatusPanel";
import { DndSettingsSection } from "../components/dnd/DndSettingsSection";
import { buildStatusItems } from "../components/buildStatusItems";
import { describeStep } from "../components/routines/routineModel";
import { DEFAULT_DND_CONFIG, DEFAULT_GERMAN_REGIONS, type DndStatus } from "../lib/dndApi";
import { resetSessionAuthCache } from "../lib/sessionAuth";

function makeStatus(overrides: Partial<DndStatus> = {}): DndStatus {
  return {
    ok: true,
    enabled: true,
    active: true,
    schedule_active: true,
    focus_mode: "dnd",
    in_wind_down: false,
    minutes_until_start: null,
    reason: "schedule_holiday_eve",
    device_opted_out: false,
    override: null,
    next_transition_at: "2026-12-30T08:00:00Z",
    holiday_today: false,
    holiday_name_today: null,
    holiday_tomorrow: true,
    holiday_name_tomorrow: "Tag der Arbeit",
    calm_home_active: true,
    visual_calm_active: true,
    comms_auto_hint: "Replies muted until 09:00",
    pending_digest_count: 3,
    seq: 4,
    config: { ...DEFAULT_DND_CONFIG, enabled: true, focus_mode: "dnd" },
    ...overrides,
  };
}

describe("Focus & DND Web Hub UI", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    resetSessionAuthCache(true);
  });

  afterEach(() => {
    resetSessionAuthCache(null);
    vi.restoreAllMocks();
  });

  it("renders DndStatusPanel with holiday eve, comms hint, digest flush, mode switch & overrides", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/dnd/digest/flush")) {
        return new Response(
          JSON.stringify({
            ok: true,
            items: [{ id: "1", title: "Digest 1" }],
            summary: { headline: "Evening Summary: 3 items", total_count: 3, groups: { chat: 2, ha: 1 }, highlights: [] },
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ ok: true, config: DEFAULT_DND_CONFIG }), { status: 200 });
    });

    const onRefresh = vi.fn();
    render(<DndStatusPanel status={makeStatus()} onRefresh={onRefresh} />);

    expect(screen.getByText("Focus Active")).toBeTruthy();
    expect(screen.getByText("Holiday eve: Tag der Arbeit")).toBeTruthy();
    expect(screen.getByText("Replies muted until 09:00")).toBeTruthy();
    expect(screen.getByText("3 held notifications")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Cinema" }));
    await waitFor(() =>
      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining("/api/dnd/config"),
        expect.objectContaining({ method: "PUT" }),
      ),
    );
    const putCall = fetchMock.mock.calls.find(([u]) => String(u).includes("/api/dnd/config"));
    expect(JSON.parse(String(putCall?.[1]?.body))).toMatchObject({ focus_mode: "cinema" });

    fireEvent.click(screen.getByRole("button", { name: "1h" }));
    await waitFor(() =>
      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining("/api/dnd/override"),
        expect.objectContaining({ method: "POST" }),
      ),
    );
    const ovCall = fetchMock.mock.calls.find(([u]) => String(u).includes("/api/dnd/override"));
    expect(JSON.parse(String(ovCall?.[1]?.body))).toMatchObject({ action: "on_1h" });

    fireEvent.click(screen.getByRole("button", { name: "Show Summary" }));
    expect(await screen.findByText("Evening Summary: 3 items")).toBeTruthy();
    expect(onRefresh).toHaveBeenCalled();
  });

  it("renders DndSettingsSection with opt-in toggle, 20:00 summary, region selector & save", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/dnd/config") && (init?.method ?? "GET") === "GET") {
        return new Response(
          JSON.stringify({
            ok: true,
            config: { ...DEFAULT_DND_CONFIG, enabled: false, holiday_region: "DE-ALL", scheduled_summary_time: "20:00" },
            regions: DEFAULT_GERMAN_REGIONS,
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/dnd/config") && init?.method === "PUT") {
        const body = JSON.parse(String(init.body));
        return new Response(JSON.stringify({ ok: true, config: body }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(<DndSettingsSection />);

    const enableSwitch = await screen.findByRole("switch", { name: "Enable Focus / DND Schedule" });
    expect(enableSwitch.getAttribute("aria-checked")).toBe("false");
    fireEvent.click(enableSwitch);
    expect(enableSwitch.getAttribute("aria-checked")).toBe("true");

    const summaryInput = screen.getByLabelText("Scheduled Summary Time") as HTMLInputElement;
    expect(summaryInput.value).toBe("20:00");
    fireEvent.change(summaryInput, { target: { value: "19:30" } });

    const regionSelect = screen.getByLabelText("Holiday Region") as HTMLSelectElement;
    expect(regionSelect.options.length).toBe(17);
    fireEvent.change(regionSelect, { target: { value: "DE-BY" } });

    fireEvent.click(screen.getByRole("button", { name: "Save Focus Settings" }));
    expect(await screen.findByText("Focus & DND settings saved.")).toBeTruthy();

    const putCall = fetchMock.mock.calls.find(
      ([u, i]) => String(u).includes("/api/dnd/config") && i?.method === "PUT",
    );
    expect(JSON.parse(String(putCall?.[1]?.body))).toMatchObject({
      enabled: true,
      holiday_region: "DE-BY",
      scheduled_summary_time: "19:30",
    });
  });

  it("suppresses proximity banner during active Focus and describes Focus routine steps", () => {
    const items = buildStatusItems({
      dndStatus: makeStatus({ active: true, enabled: true, focus_mode: "cinema" }),
      activeSession: null,
      proximitySuggestion: { target_id: "tv-1", target_name: "Living Room TV", kind: "virtual_app" } as never,
      liveActivities: [],
      connected: true,
      pwaRuntime: { isOnline: true, needRefresh: false } as never,
      clipboard: { entries: [] } as never,
      onControl: vi.fn(),
      onPullHere: vi.fn(),
      onDisconnect: vi.fn(),
      onAcceptProximity: vi.fn(),
      onDismissProximity: vi.fn(),
      onSetRoomAutoSwitch: vi.fn(),
      onSetRoute: vi.fn(),
      onOpenHandoffPicker: vi.fn(),
    });

    expect(items.some((i) => i.id === "focus_dnd")).toBe(true);
    expect(items.some((i) => i.id === "proximity")).toBe(false);

    expect(describeStep("trigger", { t: "dnd_state", active: true, mode: "sleep" }).title).toBe("Focus / DND State");
    expect(describeStep("condition", { t: "dnd_active", active: true, mode: "work" }).title).toBe("Focus / DND Active");
    expect(describeStep("action", { t: "dnd_control", action: "on_1h", mode: "cinema" }).title).toBe("Focus / DND Control");
  });
});
