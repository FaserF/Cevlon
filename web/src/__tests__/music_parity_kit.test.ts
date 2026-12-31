// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import {
  arrangeLibraryItems,
  createRunawaySkipGuard,
  formatExportifyCsv,
  formatM3u,
  formatPlaylistJson,
  maskDiagnosticDigest,
  matchesFindInList,
  parseExportifyCsv,
  planPlaylistMerge,
  stripHtmlEntities,
} from "../media/musicParityKit";

describe("musicParityKit", () => {
  it("round-trips Exportify CSV with BOM, quotes, commas, and semicolons", () => {
    const csv = formatExportifyCsv([
      {
        id: "t1",
        stream_url: "https://cdn.example.org/t1.mp3",
        title: 'Hello, "World"',
        artist: "Alice, Bob",
        album: "Alb",
        duration_s: 125,
        provider: "test",
        type: "track",
      },
    ]);
    expect(csv.startsWith("\uFEFF")).toBe(true);
    const parsed = parseExportifyCsv(csv);
    expect(parsed).toHaveLength(1);
    expect(parsed[0].title).toBe('Hello, "World"');
    expect(parsed[0].artists).toEqual(["Alice", "Bob"]);
    expect(parsed[0].duration_ms).toBe(125000);
  });

  it("formats M3U and JSON cleanly", () => {
    const tracks = [{ id: "1", title: "Song", artist: "Artist", stream_url: "https://ex/1.mp3", duration_s: 90, provider: "p", type: "track" as const }];
    expect(formatM3u(tracks)).toContain("#EXTINF:90,Artist - Song");
    const parsed = JSON.parse(formatPlaylistJson("Mix", tracks));
    expect(parsed.name).toBe("Mix");
    expect(parsed.tracks[0].duration_ms).toBe(90000);
  });

  it("plans duplicate-aware playlist merges", () => {
    const plan = planPlaylistMerge(["a", "b"], ["b", "c"]);
    expect(plan.fresh).toEqual(["c"]);
    expect(plan.duplicateCount).toBe(1);
    expect(plan.someDuplicate).toBe(true);
    expect(plan.allDuplicate).toBe(false);
  });

  it("matches accent-insensitive word-AND queries and pins first", () => {
    expect(matchesFindInList("cafe beat", "Café", "Great Beats")).toBe(true);
    expect(matchesFindInList("cafe jazz", "Café", "Rock")).toBe(false);
    const ordered = arrangeLibraryItems(
      [
        { id: "1", title: "Zebra", artist: "B" },
        { id: "2", title: "África", artist: "A" },
        { id: "3", title: "Beta", artist: "C" },
      ],
      "alphabetical",
      new Set(["1"]),
    );
    expect(ordered.map((x) => x.id)).toEqual(["1", "2", "3"]);
  });

  it("guards runaway skips and masks sensitive diagnostics", () => {
    const guard = createRunawaySkipGuard(3, 30_000, 10_000);
    expect(guard.record(1000, "own", 1000)).toBe(false);
    expect(guard.record(3000, "own", 1000)).toBe(false);
    expect(guard.record(5000, "own", 1000)).toBe(true);
    expect(guard.record(6000, "command", 1000)).toBe(false);

    const masked = maskDiagnosticDigest("Bearer secret.jwt.tok a@b.org 192.0.2.5 ?token=abc");
    expect(masked).not.toContain("secret.jwt.tok");
    expect(masked).not.toContain("a@b.org");
    expect(masked).not.toContain("192.0.2.5");
    expect(masked).not.toContain("abc");
    expect(stripHtmlEntities("<p>A &amp; B<br/>C</p>")).toBe("A & B\nC");
  });
});
