// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import { buildMusicHandoffPayload, parseMusicTracksFromPayload } from "../media/useWebHandoffAndJam";
import type { MediaTrack } from "../media/mediaTypes";

describe("web handoff & seamless music takeover", () => {
  it("exports full queue and position and parses them back identically", () => {
    const q: MediaTrack[] = [
      { id: "yt:K4DyBUG242c", title: "On & On", artist: "Cartoon", artwork_url: "https://i.ytimg.com/vi/K4DyBUG242c/hqdefault.jpg", stream_url: "", duration_s: 208, provider: "youtube_music" },
      { id: "yt:J2X5mJ3HDYE", title: "Symbolism", artist: "Electro-Light", artwork_url: "", stream_url: "", duration_s: 291, provider: "youtube_music" },
    ];
    const payload = buildMusicHandoffPayload("media", "Cevlon", {
      currentTrack: q[1],
      queue: q,
      queueIndex: 1,
      isPlaying: true,
      positionSec: 42.5,
      durationSec: 291,
      playTrack: () => {},
      togglePlayPause: () => {},
      seekTo: () => {},
    });
    expect(payload.kind).toBe("music_audio");
    expect(payload.position_ms).toBe(42500);
    const parsed = parseMusicTracksFromPayload(payload);
    expect(parsed.tracks).toHaveLength(2);
    expect(parsed.startIndex).toBe(1);
    expect(parsed.startSec).toBeCloseTo(42.5, 2);
    expect(parsed.shouldPlay).toBe(true);
    expect(parsed.tracks[1].title).toBe("Symbolism");
  });
});
