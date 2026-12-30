// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { VideoGridCard } from "../components/media/VideoGridCard";
import { DEFAULT_VIDEO_SETTINGS, type VideoItem } from "../media/videoTypes";

const SAMPLE_VIDEO: VideoItem = {
  id: "vid-1",
  video_id: "vid-1",
  title: "Solar Microgrid Build",
  channel_name: "Energy Lab",
  thumbnail_url: "https://example.com/thumb.jpg",
  duration_ms: 125_000,
  is_live: false,
  is_short: false,
};

describe("VideoGridCard accessibility", () => {
  it("exposes accessible labels and aria-pressed state for Watch Later toggle", () => {
    const onOpen = vi.fn();
    const onToggleWatchLater = vi.fn();
    const onEnqueue = vi.fn();

    const { rerender } = render(
      <VideoGridCard
        item={SAMPLE_VIDEO}
        settings={DEFAULT_VIDEO_SETTINGS}
        saved={false}
        onOpen={onOpen}
        onToggleWatchLater={onToggleWatchLater}
        onEnqueue={onEnqueue}
      />,
    );

    const thumbBtn = screen.getByRole("button", { name: "Play Solar Microgrid Build" });
    fireEvent.click(thumbBtn);
    expect(onOpen).toHaveBeenCalledWith(SAMPLE_VIDEO);

    const watchLaterBtn = screen.getByRole("button", { name: "Save Solar Microgrid Build to Watch Later" });
    expect(watchLaterBtn.getAttribute("aria-pressed")).toBe("false");
    fireEvent.click(watchLaterBtn);
    expect(onToggleWatchLater).toHaveBeenCalledWith(SAMPLE_VIDEO);

    const queueBtn = screen.getByRole("button", { name: "Queue Solar Microgrid Build" });
    fireEvent.click(queueBtn);
    expect(onEnqueue).toHaveBeenCalledWith(SAMPLE_VIDEO);

    rerender(
      <VideoGridCard
        item={SAMPLE_VIDEO}
        settings={DEFAULT_VIDEO_SETTINGS}
        saved={true}
        onOpen={onOpen}
        onToggleWatchLater={onToggleWatchLater}
        onEnqueue={onEnqueue}
      />,
    );

    const removeBtn = screen.getByRole("button", { name: "Remove Solar Microgrid Build from Watch Later" });
    expect(removeBtn.getAttribute("aria-pressed")).toBe("true");
  });
});
