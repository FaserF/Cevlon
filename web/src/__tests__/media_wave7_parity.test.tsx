// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import { WavyProgress } from "../components/media/WavyProgress";
import { KaraokeLyricsView } from "../components/media/KaraokeLyricsView";
import { buildReplayPosterLines } from "../components/media/ListeningStatsModal";
import {
  detectBestPartSec,
  nextVideoZoom,
  shouldHoldOutgoingMetadata,
  transformUpcomingQueue,
} from "../components/media/mediaParityHelpers";

describe("Wave 7 Web Media Parity", () => {
  it("WavyProgress renders A/B markers and fires +/-1s nudge callbacks", () => {
    const onNudgeA = vi.fn();
    const onNudgeB = vi.fn();
    render(
      <WavyProgress
        progress={0.4}
        abStartRatio={0.2}
        abEndRatio={0.6}
        onNudgeAbStart={onNudgeA}
        onNudgeAbEnd={onNudgeB}
        onSeek={vi.fn()}
      />,
    );
    expect(screen.getByLabelText("Loop point A")).toBeTruthy();
    expect(screen.getByLabelText("Loop point B")).toBeTruthy();
    const minusButtons = screen.getAllByRole("button", { name: "-1s" });
    const plusButtons = screen.getAllByRole("button", { name: "+1s" });
    fireEvent.click(minusButtons[0]);
    fireEvent.click(plusButtons[1]);
    expect(onNudgeA).toHaveBeenCalledWith(-1);
    expect(onNudgeB).toHaveBeenCalledWith(1);
  });

  it("KaraokeLyricsView switches source provider and clears blur on wheel scroll", () => {
    const onChangeSource = vi.fn();
    const { container } = render(
      <KaraokeLyricsView
        lines={[
          { start_ms: 0, end_ms: 2000, original: "Line one" },
          { start_ms: 2000, end_ms: 4000, original: "Line two" },
        ]}
        positionMs={500}
        sourceProvider="auto"
        onChangeSource={onChangeSource}
      />,
    );
    const select = screen.getByLabelText("Lyrics source");
    fireEvent.change(select, { target: { value: "netease" } });
    expect(onChangeSource).toHaveBeenCalledWith("netease");
    const scrollHost = container.querySelector(".space-y-4") ?? container.firstElementChild!;
    fireEvent.wheel(scrollHost);
    const inactiveLine = screen.getByText("Line two").closest("button");
    expect(inactiveLine?.className ?? "").not.toContain("blur-[0.6px]");
  });

  it("buildReplayPosterLines formats 9:16 poster summary cleanly", () => {
    const lines = buildReplayPosterLines(
      {
        range: "30d",
        play_count: 12,
        total_seconds: 1800,
        top_tracks: [{ id: "1", title: "Neon", artist: "Pulse", artwork: "", provider: "jellyfin", type: "track", stream_url: "", plays: 4 }],
        top_artists: [{ artist: "Pulse", plays: 7 }],
      },
      "30 days",
    );
    expect(lines[0]).toBe("30 DAYS");
    expect(lines[2]).toContain("30 min · 12 plays");
    expect(lines).toContain("1. Neon — Pulse");
    expect(lines).toContain("1. Pulse");
  });

  it("mediaParityHelpers cover SongBlend, BestPart, Zoom, and QueueTools", () => {
    expect(shouldHoldOutgoingMetadata(true, 0.3)).toBe(true);
    expect(shouldHoldOutgoingMetadata(true, 0.6)).toBe(false);
    expect(shouldHoldOutgoingMetadata(false, 0.1)).toBe(false);

    expect(
      detectBestPartSec([
        { start_ms: 0, end_ms: 1000, original: "Short intro" },
        { start_ms: 15000, end_ms: 18000, original: "We shine bright tonight" },
        { start_ms: 40000, end_ms: 43000, original: "Verse two keeps going" },
        { start_ms: 75000, end_ms: 78000, original: "We shine bright tonight" },
      ]),
    ).toBe(15);

    expect(nextVideoZoom(1)).toBe(1.25);
    expect(nextVideoZoom(2)).toBe(1);

    const q = [
      { id: "h", title: "History" },
      { id: "c", title: "Current" },
      { id: "c", title: "Current Dup" },
      { id: "b", title: "Bravo" },
      { id: "z", title: "Zulu" },
      { id: "a", title: "Alpha" },
      { id: "a", title: "Alpha" },
    ];
    expect(transformUpcomingQueue(q, 1, "dedupe").map((t) => t.id)).toEqual(["h", "c", "b", "z", "a"]);
    expect(transformUpcomingQueue(q, 1, "sort").map((t) => t.title)).toEqual(["History", "Current", "Alpha", "Alpha", "Bravo", "Current Dup", "Zulu"]);
    expect(transformUpcomingQueue(q, 1, "reverse").map((t) => t.title)).toEqual(["History", "Current", "Alpha", "Alpha", "Zulu", "Bravo", "Current Dup"]);
  });
});
