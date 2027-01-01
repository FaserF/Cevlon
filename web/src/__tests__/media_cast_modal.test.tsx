import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { MediaCastModal } from "../components/media/MediaCastModal";

const mockSetCastModalOpen = vi.fn();

vi.mock("../media/MediaPlayerContext", () => ({
  useMediaPlayer: () => ({
    castModalOpen: true,
    setCastModalOpen: mockSetCastModalOpen,
    currentTrack: {
      id: "t1",
      title: "Starlight",
      artist: "Muse",
      stream_url: "https://example.test/starlight.mp3",
    },
  }),
}));

describe("MediaCastModal", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.clearAllMocks();
  });

  it("fetches cast devices, toggles include_virtual, clears load error on refresh, and invokes castToTarget", async () => {
    let failFirst = false;
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/cast/devices") && failFirst) {
        failFirst = false;
        return new Response("boom", { status: 500 });
      }
      if (url.includes("/api/v1/cast/devices") && url.includes("include_virtual=true")) {
        return new Response(
          JSON.stringify({
            devices: [
              { id: "media_player.office_browser", name: "Office Browser", kind: "home_assistant", virtual: true },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/cast/devices")) {
        return new Response(
          JSON.stringify({
            devices: [
              { id: "cc_1", name: "Living Room TV", kind: "chromecast" },
            ],
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(<MediaCastModal />);

    await waitFor(() => expect(screen.getByText("Living Room TV")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Cast" }));
    await waitFor(() => expect(screen.getByText("Casting to Living Room TV.")).toBeTruthy());

    const castCall = fetchMock.mock.calls.find(
      ([url, init]) => String(url).includes("/api/v1/cast/play") && init?.method === "POST",
    );
    expect(castCall).toBeTruthy();
    expect(JSON.parse(String(castCall?.[1]?.body))).toEqual({ device_id: "cc_1", title: "Starlight" });

    failFirst = true;
    fireEvent.click(screen.getByRole("button", { name: "Refresh" }));
    await waitFor(() => expect(screen.getByText("Could not load cast devices.")).toBeTruthy());

    const checkbox = screen.getByRole("checkbox");
    fireEvent.click(checkbox);
    await waitFor(() => expect(screen.getByText("Office Browser")).toBeTruthy());
    expect(screen.getByText("Virtual")).toBeTruthy();
    expect(screen.queryByText("Could not load cast devices.")).toBeNull();
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes("include_virtual=true"))).toBe(true);
  });
});
