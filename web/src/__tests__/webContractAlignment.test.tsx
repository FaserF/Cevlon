// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { DeepLinkPreviewModal } from "../components/media/DeepLinkPreviewModal";
import { CinemaSeerrShelf } from "../components/media/CinemaSeerrShelf";
import { MediaRightDrawer } from "../components/media/MediaRightDrawer";
import { MediaSearchView } from "../components/media/MediaSearchView";
import { isSupportedMusicDeepLink } from "../media/deepLink";
import { normalizeSeerrImageUrl, normalizeSeerrItem } from "../media/cinemaApi";
import {
  dedupeDotJoin,
  isStalePausedActivity,
  isStalePausedTarget,
  normalizeApprovalRequest,
  normalizeHandoffTarget,
  STALE_PAUSED_REMOTE_MS,
} from "../lib/handoffNormalize";
import { resolveInitialShellContext } from "../lib/routeResolver";
import { buildSignalPathReport } from "../media/spectralCheck";

const mockPlayTrack = vi.fn();
const mockEnqueueTrack = vi.fn();

const mockMediaState = {
  drawerOpen: true,
  drawerTab: "info" as const,
  setDrawerOpen: vi.fn(),
  openDrawer: vi.fn(),
  queue: [],
  queueIndex: 0,
  clearQueue: vi.fn(),
  playTrack: mockPlayTrack,
  enqueueTrack: mockEnqueueTrack,
  reorderQueue: vi.fn(),
  removeQueueItem: vi.fn(),
  lyrics: { synced: [] },
  lyricsOffsetMs: 0,
  showRomanization: false,
  showTranslation: false,
  seekTo: vi.fn(),
  audioLab: {} as never,
  sleepRemainingSec: null,
  setAudioLab: vi.fn(),
  socketPhase: "connected" as const,
  trackInfo: null,
  currentTrack: { id: "t1", title: "Track", artist: "Artist", provider: "jellyfin", codec: "flac" },
  signalPath: buildSignalPathReport({ codec: "flac", sampleRateHz: 44100, bitDepth: 16 }),
  recentSearches: [] as string[],
  recordSearch: vi.fn(),
  clearRecentSearches: vi.fn(),
};

vi.mock("../media/MediaPlayerContext", () => ({
  useMediaPlayer: () => mockMediaState,
  useMediaPlaybackTime: () => ({ positionSec: 12, durationSec: 180 }),
}));

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  mockPlayTrack.mockReset();
  mockEnqueueTrack.mockReset();
});

describe("Web contract alignment", () => {
  it("deduplicates Signal Path labels in MediaRightDrawer", () => {
    render(<MediaRightDrawer />);
    expect(screen.getByTestId("codec-badge").textContent).toContain("FLAC");
    expect(screen.queryByText(/Codec:/i)).toBeNull();
    expect(screen.getByText(/Source: jellyfin/i)).toBeTruthy();
    expect(screen.getByText(/Sample Rate: 44.1 kHz/i)).toBeTruthy();
    expect(screen.getByText(/Spectral check pending/i)).toBeTruthy();
  });

  it("detects Spotify, spotify.link, Jam, and YouTube Music deep links", () => {
    expect(isSupportedMusicDeepLink("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")).toBe(true);
    expect(isSupportedMusicDeepLink("https://spotify.link/abc123")).toBe(true);
    expect(isSupportedMusicDeepLink("https://open.spotify.com/jam/xyz987")).toBe(true);
    expect(isSupportedMusicDeepLink("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M")).toBe(true);
    expect(isSupportedMusicDeepLink("https://music.youtube.com/watch?v=dQw4w9WgXcQ")).toBe(true);
    expect(isSupportedMusicDeepLink("https://example.com/hello")).toBe(false);
    expect(isSupportedMusicDeepLink("daft punk")).toBe(false);
  });

  it("routes ?deeplink= query param to media route", () => {
    const ctx = resolveInitialShellContext({
      hostname: "localhost",
      pathname: "/",
      search: "?deeplink=https%3A%2F%2Fopen.spotify.com%2Ftrack%2Fabc",
      hash: "",
    });
    expect(ctx.initialRoute).toBe("media");
    expect(ctx.musicDeepLink).toBe("https://open.spotify.com/track/abc");
  });

  it("previews deep links without auto-playing and supports Spotify Jam bridge join", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/resolve/deeplink")) {
        return new Response(
          JSON.stringify({
            ok: true,
            provider: "spotify",
            kind: "jam",
            id: "jam123",
            canonical_url: "https://open.spotify.com/jam/jam123",
            title: "Friday Night Jam",
            artist: "Host",
            is_session_invite: true,
            tracks: [],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/together/spotify-jam")) {
        return new Response(
          JSON.stringify({ ok: true, mode: "hybrid_connected", session_id: "jam123", room_code: "jam-jam123" }),
          { status: 200 },
        );
      }
      return new Response("{}", { status: 404 });
    });

    const onJoined = vi.fn();
    render(<DeepLinkPreviewModal rawUrl="https://open.spotify.com/jam/jam123" onClose={vi.fn()} onJoinedTogether={onJoined} />);
    await waitFor(() => expect(screen.getByText("Friday Night Jam")).toBeTruthy());
    expect(mockPlayTrack).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole("button", { name: /Join Jam/i }));
    await waitFor(() => expect(screen.getByText(/jam-jam123/)).toBeTruthy());
    expect(onJoined).toHaveBeenCalledWith("jam-jam123", expect.objectContaining({ mode: "hybrid_connected" }));
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it("shows preview CTA in MediaSearchView when entering a Spotify URL", () => {
    render(<MediaSearchView onOpenCollection={vi.fn()} />);
    const input = screen.getByPlaceholderText(/Spotify \/ YT Music/i);
    fireEvent.change(input, { target: { value: "https://spotify.link/demo123" } });
    expect(screen.getByRole("button", { name: /Preview Link/i })).toBeTruthy();
  });

  it("normalizes Seerr posterPath/poster_url and surfaces real proxy errors", async () => {
    vi.stubGlobal(
      "ResizeObserver",
      class {
        observe() {}
        unobserve() {}
        disconnect() {}
      },
    );
    expect(normalizeSeerrImageUrl("", "/abc.jpg")).toBe("https://image.tmdb.org/t/p/w500/abc.jpg");
    expect(normalizeSeerrItem({ id: 7, media_type: "", mediaType: "tv", title: "Show", posterPath: "/p.jpg" })).toMatchObject({
      media_type: "tv",
      poster_url: "https://image.tmdb.org/t/p/w500/p.jpg",
    });

    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
      new Response(JSON.stringify({ detail: "Seerr search error: upstream timeout" }), {
        status: 502,
        headers: { "Content-Type": "application/json" },
      }),
    );

    render(
      <CinemaSeerrShelf
        kind="trending"
        items={[]}
        requests={[]}
        onKindChange={vi.fn()}
        onRequest={vi.fn()}
      />,
    );
    fireEvent.change(screen.getByLabelText("Search Seerr"), { target: { value: "Dune" } });
    fireEvent.click(screen.getByRole("button", { name: "Go" }));
    await waitFor(() => expect(screen.getByRole("alert").textContent).toContain("upstream timeout"));
  });

  it("never defaults is_playing to true, hides paused devices > 10 min, and dedupes Device · Device", () => {
    const approval = normalizeApprovalRequest({
      handoff_id: "h1",
      source_device_id: "tv_1",
      title: "Paused Show",
    });
    expect(approval?.payload.is_playing).toBe(false);

    const now = 1_700_000_000_000;
    expect(
      isStalePausedActivity(
        { id: "a1", kind: "media", title: "TV", state: { is_playing: false }, updated_at: now - STALE_PAUSED_REMOTE_MS - 1 },
        now,
      ),
    ).toBe(true);
    expect(
      isStalePausedActivity(
        { id: "a2", kind: "media", title: "TV", state: { is_playing: false }, updated_at: now - 10_000 },
        now,
      ),
    ).toBe(false);

    const staleTarget = normalizeHandoffTarget({
      id: "tv_old",
      name: "Living Room TV",
      protocol: "faserf_peer",
      active_state: { state: "paused", updated_ts_ms: now - STALE_PAUSED_REMOTE_MS - 5 },
    });
    expect(staleTarget && isStalePausedTarget(staleTarget, now)).toBe(true);
    expect(dedupeDotJoin("Device", "Device")).toBe("Device");
    expect(dedupeDotJoin("Living Room TV", "living room tv", "FaserF Peer")).toBe("Living Room TV · FaserF Peer");
  });
});
