// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it, vi } from "vitest";
import {
  buildWebMusicHandoffPayload,
  parseTracksFromHandoff,
  resumeWebMusicFromHandoff,
} from "../media/useWebHandoffAndJam";

describe("web handoff queue export & resume", () => {
  it("exports full queue metadata, start_index, shuffle, repeat, and position_ms", () => {
    const queue = [
      { id: "t1", title: "One", artist: "A", duration_s: 120, provider: "yt" },
      { id: "t2", title: "Two", artist: "B", duration_s: 180, provider: "spotify" },
    ];
    const payload = buildWebMusicHandoffPayload(
      {
        currentTrack: queue[1],
        queue,
        queueIndex: 1,
        isPlaying: true,
        shuffle: true,
        repeat: "all",
        positionSec: 42.5,
        durationSec: 180,
      },
      "media",
    );
    expect(payload.kind).toBe("music_audio");
    expect(payload.start_index).toBe(1);
    expect(payload.position_ms).toBe(42500);
    expect(payload.shuffle).toBe(true);
    expect(payload.repeat_mode).toBe("all");
    expect(payload.track_ids).toEqual(["t1", "t2"]);
    const restored = parseTracksFromHandoff(payload);
    expect(restored).toHaveLength(2);
    expect(restored[1].id).toBe("t2");
  });

  it("resumes queue at start_index and position_ms on incoming handoff", () => {
    const playTrack = vi.fn().mockResolvedValue(undefined);
    const togglePlayPause = vi.fn();
    const ok = resumeWebMusicFromHandoff(
      { playTrack, togglePlayPause, isPlaying: false, setImmersiveOpen: vi.fn() },
      {
        kind: "music_audio",
        title: "Two",
        subtitle: "B",
        position_ms: 25000,
        start_index: 1,
        is_playing: true,
        tracks_meta_json: JSON.stringify([
          { id: "t1", title: "One", artist: "A", durationMs: 120000 },
          { id: "t2", title: "Two", artist: "B", durationMs: 180000 },
        ]),
      },
    );
    expect(ok).toBe(true);
    expect(playTrack).toHaveBeenCalledTimes(1);
    expect(playTrack.mock.calls[0][0].id).toBe("t2");
    expect(playTrack.mock.calls[0][1]).toHaveLength(2);
    expect(playTrack.mock.calls[0][2]).toBe(25);
  });
});
