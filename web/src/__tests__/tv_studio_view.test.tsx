import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { TvStudioView } from "../components/tv-studio/TvStudioView";

const mockFetchDevices = vi.fn();
const mockFetchDeviceState = vi.fn();
const mockApplyDeviceUpdates = vi.fn();
const mockCaptureDeviceScreenshot = vi.fn();

vi.mock("../components/tv-studio/tvStudioTypes", async () => {
  const actual = await vi.importActual<typeof import("../components/tv-studio/tvStudioTypes")>(
    "../components/tv-studio/tvStudioTypes",
  );
  return {
    ...actual,
    fetchDevices: (...args: unknown[]) => mockFetchDevices(...args),
    fetchDeviceState: (...args: unknown[]) => mockFetchDeviceState(...args),
    applyDeviceUpdates: (...args: unknown[]) => mockApplyDeviceUpdates(...args),
    captureDeviceScreenshot: (...args: unknown[]) => mockCaptureDeviceScreenshot(...args),
  };
});

describe("TvStudioView resilience & a11y", () => {
  it("labels the device selector when no state is loaded", async () => {
    mockFetchDevices.mockResolvedValue({ devices: [{ device_id: "tv-1", name: "Living Room TV" }] });
    mockFetchDeviceState.mockRejectedValue(new Error("offline"));
    render(<TvStudioView />);
    const select = await screen.findByLabelText("Select TV device");
    expect(select).toBeTruthy();
  });

  it("shows an alert on failed apply and opens/closes the screenshot dialog via Escape", async () => {
    mockFetchDevices.mockResolvedValue({ devices: [{ device_id: "tv-1", name: "Living Room TV" }] });
    mockFetchDeviceState.mockResolvedValue({
      online: true,
      channels: [],
      pinned_apps: [],
    });
    mockApplyDeviceUpdates.mockRejectedValue(new Error("TV unreachable"));
    mockCaptureDeviceScreenshot.mockResolvedValue({ url: "data:image/png;base64,AA==" });

    render(<TvStudioView initialDeviceId="tv-1" />);
    const pushBtn = await screen.findByRole("button", { name: /Push Live to TV/i });
    fireEvent.click(pushBtn);
    const alert = await screen.findByRole("alert");
    expect(alert.textContent).toContain("TV unreachable");

    fireEvent.click(screen.getByRole("button", { name: /Capture Real TV Screenshot/i }));
    const dialog = await screen.findByRole("dialog", { name: "TV Screenshot" });
    expect(dialog).toBeTruthy();
    fireEvent.keyDown(dialog, { key: "Escape" });
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "TV Screenshot" })).toBeNull());
  });

  it("pins a new app via the Add Pinned App input and clears the field", async () => {
    mockFetchDevices.mockResolvedValue({ devices: [{ device_id: "tv-1", name: "Living Room TV" }] });
    mockFetchDeviceState.mockResolvedValue({ online: true, channels: [], pinned_apps: [] });

    render(<TvStudioView initialDeviceId="tv-1" />);
    const input = await screen.findByLabelText("Add pinned app name") as HTMLInputElement;
    const pinBtn = screen.getByRole("button", { name: "Pin" }) as HTMLButtonElement;
    expect(pinBtn.disabled).toBe(true);

    fireEvent.change(input, { target: { value: "Jellyfin" } });
    expect(pinBtn.disabled).toBe(false);
    fireEvent.click(pinBtn);

    expect(await screen.findByText("Jellyfin")).toBeTruthy();
    expect(input.value).toBe("");
    expect(pinBtn.disabled).toBe(true);
  });
});
