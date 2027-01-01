// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import { selectAdaptiveVideoSource } from "../components/media/VideoPlayerPanel";
import type { VideoResolveResponse } from "../media/videoTypes";

const baseResolved: VideoResolveResponse = {
  resolved: true,
  video_id: "dQw4w9WgXcQ",
  stream_url: "https://rr1---sn-4g5e6nzl.googlevideo.com/videoplayback?expire=1&ip=203.0.113.10&id=abc",
  proxy_stream_url: "/api/v1/video/proxy?url=https%3A%2F%2Frr1.googlevideo.com%2Fv",
  mime_type: "video/mp4",
  title: "Test Video",
  channel_name: "Test Channel",
  thumbnail_url: "",
  duration_ms: 120000,
  sponsor_segments: [],
};

describe("selectAdaptiveVideoSource IP-bound proxy selection", () => {
  it("routes ip-bound googlevideo streams through proxy_stream_url", () => {
    const picked = selectAdaptiveVideoSource(baseResolved, false, false);
    expect(picked.kind).toBe("progressive");
    expect(picked.url).toBe(baseResolved.proxy_stream_url);
  });

  it("prefers explicit recommended_stream_url when provided", () => {
    const picked = selectAdaptiveVideoSource(
      { ...baseResolved, recommended_stream_url: "/api/v1/video/proxy?url=rec" },
      false,
      false,
    );
    expect(picked.url).toBe("/api/v1/video/proxy?url=rec");
  });

  it("keeps direct stream_url when not ip-bound", () => {
    const direct = "https://cdn.example.org/video.mp4";
    const picked = selectAdaptiveVideoSource(
      { ...baseResolved, stream_url: direct, is_ip_bound: false },
      false,
      false,
    );
    expect(picked.url).toBe(direct);
  });
});
