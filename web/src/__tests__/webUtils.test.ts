// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import { sanitizeHttpUrl as receiverSanitizeHttpUrl } from "../cast-receiver/receiverSession";
import { sanitizeHttpUrl } from "../lib/urlSafety";
import { formatHoursMinutes, formatMinutesSeconds, safeQuery } from "../lib/webUtils";

describe("webUtils & urlSafety", () => {
  it("safeQuery omits undefined and empty strings", () => {
    expect(safeQuery({})).toBe("");
    expect(safeQuery({ a: "ok", b: "", c: undefined, d: 0, e: false })).toBe("?a=ok&d=0&e=false");
  });

  it("formatHoursMinutes formats seconds into h/m", () => {
    expect(formatHoursMinutes(0)).toBe("0m");
    expect(formatHoursMinutes(59 * 60)).toBe("59m");
    expect(formatHoursMinutes(90 * 60)).toBe("1h 30m");
  });

  it("formatMinutesSeconds formats positive durations and returns null otherwise", () => {
    expect(formatMinutesSeconds(undefined)).toBeNull();
    expect(formatMinutesSeconds(0)).toBeNull();
    expect(formatMinutesSeconds(-5)).toBeNull();
    expect(formatMinutesSeconds(45)).toBe("45s");
    expect(formatMinutesSeconds(125)).toBe("2m 5s");
  });

  it("sanitizeHttpUrl preserves default absolute resolution and optional preserveRelative", () => {
    expect(sanitizeHttpUrl("javascript:alert(1)")).toBeNull();
    expect(sanitizeHttpUrl("data:text/html,hi")).toBeNull();
    expect(sanitizeHttpUrl("https://example.com/a")).toBe("https://example.com/a");
    expect(sanitizeHttpUrl("/docs/rules")).toMatch(/^https?:\/\/.*\/docs\/rules$/);
    expect(sanitizeHttpUrl("/docs/rules", { preserveRelative: true })).toBe("/docs/rules");
    expect(sanitizeHttpUrl("//evil.example/x", { preserveRelative: true })).toBeNull();
    expect(receiverSanitizeHttpUrl("/stream/live")).toBe("/stream/live");
    expect(receiverSanitizeHttpUrl("//evil.example/x")).toBeNull();
    expect(receiverSanitizeHttpUrl("javascript:alert(1)")).toBeNull();
  });
});
