// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import { encodeQrMatrix } from "@faserf/addon-ui";
import { SessionHostActivePanel } from "./SessionHostActivePanel";

describe("SessionHostActivePanel QR code", () => {
  it("renders a real ISO/IEC 18004 QR SVG with 4-module quiet zone instead of a fake hash matrix", () => {
    const shareUrl = "https://hub.example.org/join?code=AB234";
    const expected = encodeQrMatrix(shareUrl);
    render(
      <SessionHostActivePanel
        session={{
          id: "s1",
          code: "AB234",
          title: "Movie Night",
          active: true,
          participants: [],
        } as never}
        shareUrl={shareUrl}
        busy={false}
        copied={false}
        onCopy={vi.fn()}
        onRotate={vi.fn()}
        onEnd={vi.fn()}
        onApprove={vi.fn()}
        onKick={vi.fn()}
        onToggleGuestPerm={vi.fn()}
      />,
    );
    const svg = screen.getByRole("img", { name: "QR code" });
    expect(svg.getAttribute("data-qr-iso")).toBe("true");
    const total = expected.length + 8;
    expect(svg.getAttribute("viewBox")).toBe(`0 0 ${total} ${total}`);
    expect(expected.length).toBeGreaterThanOrEqual(21);
    expect(expected[0][0]).toBe(true);
    expect(expected[0][6]).toBe(true);
    expect(expected[6][0]).toBe(true);
  });
});
