// SPDX-License-Identifier: GPL-3.0-only
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { TvInlinePreviewCard } from "../components/media/TvInlinePreviewCard";
import { getSharedTvInlinePreviewCoordinator } from "../lib/uiCoreContracts";

describe("TvInlinePreviewCard", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    getSharedTvInlinePreviewCoordinator().dispose();
  });

  afterEach(() => {
    getSharedTvInlinePreviewCoordinator().dispose();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it("is a strict no-op when isTv is false", () => {
    const fetchMock = vi.spyOn(globalThis, "fetch");
    const { container } = render(
      <TvInlinePreviewCard
        id="item-1"
        sourcePlugin="jellyfin"
        deepLink="#cinema?id=item-1"
        isTv={false}
        onActivate={vi.fn()}
      >
        <div data-testid="card-child">Poster</div>
      </TvInlinePreviewCard>,
    );

    expect(screen.getByTestId("card-child")).toBeTruthy();
    expect(container.querySelector("[data-tv-preview-id]")).toBeNull();
    expect(container.querySelector("video")).toBeNull();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("dwells, parses exact backend resolve payload, attaches HLS.js, and hands off startMs", async () => {
    const loadSource = vi.fn();
    const attachMedia = vi.fn();
    const destroy = vi.fn();
    const hlsInstances: Array<{ loadSource: typeof loadSource; attachMedia: typeof attachMedia; destroy: typeof destroy }> = [];
    class FakeHls {
      static isSupported() {
        return true;
      }
      loadSource = loadSource;
      attachMedia = attachMedia;
      destroy = destroy;
      constructor() {
        hlsInstances.push(this);
      }
    }
    vi.stubGlobal("Hls", FakeHls);
    const origCanPlay = HTMLMediaElement.prototype.canPlayType;
    HTMLMediaElement.prototype.canPlayType = vi.fn((): CanPlayTypeResult => "");

    try {
      const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
        new Response(
          JSON.stringify({
            ok: true,
            preview_kind: "hls",
            preview_stream_url: "https://example.invalid/Videos/movie-42/master.m3u8?ReportProgress=false",
            start_position_ms: 5000,
            storyboard: { frames: ["https://example.invalid/f1.jpg"] },
            fullscreen_deep_link: "faserf-app://media?tab=cinema&item_id=movie-42",
          }),
          { status: 200 },
        ),
      );
      const onActivate = vi.fn();
      const { container } = render(
        <TvInlinePreviewCard
          id="movie-42"
          sourcePlugin="jellyfin"
          deepLink="#cinema?id=movie-42"
          isTv={true}
          dwellMode="fast"
          surface="hero"
          onActivate={onActivate}
        >
          <div>Hero Poster</div>
        </TvInlinePreviewCard>,
      );

      const wrapper = container.querySelector("[data-tv-preview-id='movie-42']") as HTMLElement;
      expect(wrapper).toBeTruthy();
      fireEvent.focus(wrapper);

      expect(fetchMock).not.toHaveBeenCalled();
      await act(async () => {
        vi.advanceTimersByTime(500);
        await Promise.resolve();
        await Promise.resolve();
      });

      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining("/api/v1/media/preview/resolve?"),
        expect.anything(),
      );
      const video = container.querySelector("video") as HTMLVideoElement;
      expect(video).toBeTruthy();
      expect(video.muted).toBe(true);
      expect(video.playsInline).toBe(true);
      expect(hlsInstances).toHaveLength(1);
      expect(loadSource).toHaveBeenCalledWith("https://example.invalid/Videos/movie-42/master.m3u8?ReportProgress=false");
      expect(attachMedia).toHaveBeenCalledWith(video);

      Object.defineProperty(video, "currentTime", { value: 12.4, configurable: true });
      fireEvent.click(wrapper);
      expect(onActivate).toHaveBeenCalledWith(
        "faserf-app://media?tab=cinema&item_id=movie-42&startMs=12400",
        12400,
        false,
      );
      expect(destroy).toHaveBeenCalled();
    } finally {
      HTMLMediaElement.prototype.canPlayType = origCanPlay;
      vi.unstubAllGlobals();
    }
  });

  it("attaches HLS.js for /api/v1/media/preview/stream/ and falls back to storyboard.frames", async () => {
    const loadSource = vi.fn();
    const attachMedia = vi.fn();
    const destroy = vi.fn();
    class FakeHls {
      static isSupported() {
        return true;
      }
      loadSource = loadSource;
      attachMedia = attachMedia;
      destroy = destroy;
    }
    vi.stubGlobal("Hls", FakeHls);
    const origCanPlay = HTMLMediaElement.prototype.canPlayType;
    HTMLMediaElement.prototype.canPlayType = vi.fn((): CanPlayTypeResult => "");

    try {
      const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            ok: true,
            preview_kind: "hls",
            preview_stream_url: "/api/v1/media/preview/stream/vid-hls",
            start_position_ms: 0,
            fullscreen_deep_link: "faserf-app://media?tab=video&video_id=vid-hls",
          }),
          { status: 200 },
        ),
      ).mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            ok: true,
            preview_kind: "storyboard",
            preview_stream_url: "",
            storyboard: { frames: ["https://example.invalid/sb-1.jpg", "https://example.invalid/sb-2.jpg"] },
            start_position_ms: 8200,
            fullscreen_deep_link: "faserf-app://media?tab=video&video_id=vid-9",
          }),
          { status: 200 },
        ),
      );
      const onActivate = vi.fn();
      const { container, rerender } = render(
        <TvInlinePreviewCard
          id="vid-hls"
          sourcePlugin="video-hub"
          deepLink="#video?id=vid-hls"
          isTv={true}
          dwellMode="fast"
          surface="cover"
          onActivate={onActivate}
        >
          <div>Video HLS Card</div>
        </TvInlinePreviewCard>,
      );

      const hlsWrapper = container.querySelector("[data-tv-preview-id='vid-hls']") as HTMLElement;
      fireEvent.focus(hlsWrapper);
      await act(async () => {
        vi.advanceTimersByTime(700);
        await Promise.resolve();
        await Promise.resolve();
      });
      expect(loadSource).toHaveBeenCalledWith("/api/v1/media/preview/stream/vid-hls");
      expect(attachMedia).toHaveBeenCalled();

      rerender(
        <TvInlinePreviewCard
          id="vid-9"
          sourcePlugin="video-hub"
          deepLink="#video?id=vid-9"
          isTv={true}
          dwellMode="fast"
          surface="cover"
          onActivate={onActivate}
        >
          <div>Video Card</div>
        </TvInlinePreviewCard>,
      );

      const wrapper = container.querySelector("[data-tv-preview-id='vid-9']") as HTMLElement;
      fireEvent.focus(wrapper);
      await act(async () => {
        vi.advanceTimersByTime(700);
        await Promise.resolve();
        await Promise.resolve();
      });

      expect(fetchMock).toHaveBeenCalledTimes(2);
      const img = container.querySelector("img") as HTMLImageElement;
      expect(img?.getAttribute("src")).toBe("https://example.invalid/sb-1.jpg");

      fireEvent.click(wrapper);
      expect(onActivate).toHaveBeenCalledWith(
        "faserf-app://media?tab=video&video_id=vid-9&startMs=8200",
        8200,
        false,
      );
    } finally {
      HTMLMediaElement.prototype.canPlayType = origCanPlay;
      vi.unstubAllGlobals();
    }
  });

  it("never passes startMs for preview_kind='trailer' and cancels on blur before dwell", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(
        JSON.stringify({
          ok: true,
          preview_kind: "trailer",
          preview_stream_url: "https://example.invalid/trailer.mp4",
          start_position_ms: 4000,
          fullscreen_deep_link: "faserf-app://media?tab=cinema&seerr_id=tr-1",
        }),
        { status: 200 },
      ),
    );
    const onActivate = vi.fn();
    const { container } = render(
      <TvInlinePreviewCard
        id="tr-1"
        sourcePlugin="seerr"
        deepLink="#cinema?id=tr-1"
        isTv={true}
        dwellMode="fast"
        surface="cover"
        trailerUrl="https://example.invalid/trailer.mp4"
        onActivate={onActivate}
      >
        <div>Trailer Card</div>
      </TvInlinePreviewCard>,
    );

    const wrapper = container.querySelector("[data-tv-preview-id='tr-1']") as HTMLElement;
    fireEvent.focus(wrapper);
    await act(async () => {
      vi.advanceTimersByTime(200);
    });
    fireEvent.blur(wrapper);
    await act(async () => {
      vi.advanceTimersByTime(1000);
    });
    expect(fetchMock).not.toHaveBeenCalled();

    fireEvent.focus(wrapper);
    await act(async () => {
      vi.advanceTimersByTime(700);
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    fireEvent.keyDown(wrapper, { key: "Enter" });
    expect(onActivate).toHaveBeenCalledWith("faserf-app://media?tab=cinema&seerr_id=tr-1", 0, true);
  });
});
