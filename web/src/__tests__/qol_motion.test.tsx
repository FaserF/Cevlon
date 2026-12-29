// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import { render, screen } from "@testing-library/react";
import {
  parseMotionMode,
  resolveEffectiveMotionMode,
  RollingNumber,
  shouldTriggerEmptyBackspace,
  triggerWebHaptic,
} from "../lib/useQolMotion";

describe("useQolMotion", () => {
  it("parses modes and always yields to OS reduced motion", () => {
    expect(parseMotionMode(null)).toBe("full");
    expect(parseMotionMode("subtle")).toBe("subtle");
    expect(parseMotionMode("reduced")).toBe("reduced");
    expect(resolveEffectiveMotionMode("full", true)).toBe("reduced");
    expect(resolveEffectiveMotionMode("subtle", false)).toBe("subtle");
  });

  it("detects empty backspace and suppresses haptics when reduced", () => {
    expect(shouldTriggerEmptyBackspace("Backspace", "")).toBe(true);
    expect(shouldTriggerEmptyBackspace("Delete", "")).toBe(true);
    expect(shouldTriggerEmptyBackspace("Backspace", "hello")).toBe(false);
    expect(triggerWebHaptic("reject", "reduced")).toBe(false);
  });

  it("renders RollingNumber cleanly with all digits", () => {
    render(<RollingNumber value={42} />);
    expect(screen.getByText("4")).toBeTruthy();
    expect(screen.getByText("2")).toBeTruthy();
  });
});
