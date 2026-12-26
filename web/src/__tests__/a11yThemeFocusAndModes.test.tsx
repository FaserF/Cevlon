// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import {
  AGY_EXECUTION_MODES,
  applyExecutionModePrefix,
  normalizeAgyMode,
  normalizeAgyRelayFallback,
} from "../lib/agyModes";
import { applyTheme } from "../lib/theme";
import { useDialogA11y } from "../lib/useDialogA11y";
import { parseHashRoute } from "../lib/routeResolver";
import { sanitizeHttpUrl } from "../lib/urlSafety";
import { WavyProgress } from "../components/media/WavyProgress";
import { I18nProvider } from "../i18n";
import { SudokuPanel } from "../components/nexscore/SudokuPanel";

function DialogHarness() {
  const [open, setOpen] = useState(false);
  const dialogRef = useDialogA11y({ open, onClose: () => setOpen(false) });

  return (
    <div>
      <button type="button" onClick={() => setOpen(true)}>
        Open Dialog
      </button>
      {open && (
        <div ref={dialogRef} role="dialog" aria-modal="true" aria-label="Test Dialog">
          <button
            type="button"
            ref={(el) => {
              if (el) Object.defineProperty(el, "offsetParent", { value: document.body, configurable: true });
            }}
          >
            First Action
          </button>
          <button
            type="button"
            ref={(el) => {
              if (el) Object.defineProperty(el, "offsetParent", { value: document.body, configurable: true });
            }}
          >
            Last Action
          </button>
        </div>
      )}
    </div>
  );
}

describe("a11y, theme, focus trap, routing, URL safety, and AGY execution modes", () => {
  beforeEach(() => {
    try {
      window.localStorage?.clear();
    } catch {
      // Node 24 without --localstorage-file
    }
    document.documentElement.className = "";
    document.head.innerHTML = '<meta name="theme-color" content="#07070b" />';
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("supports all 16 canonical AgyExecutionModes with slash double-prefix safety and normalization", () => {
    expect(AGY_EXECUTION_MODES).toHaveLength(16);
    const ids = new Set(AGY_EXECUTION_MODES.map((m) => m.id));
    expect(ids.size).toBe(16);

    for (const spec of AGY_EXECUTION_MODES) {
      const prefixed = applyExecutionModePrefix("run audit", spec.id);
      if (!spec.prefix) {
        expect(prefixed).toBe("run audit");
      } else {
        expect(prefixed).toBe(`${spec.prefix} run audit`);
      }
      // Slash double-prefix safety: already-prefixed prompts are untouched
      expect(applyExecutionModePrefix("/custom command", spec.id)).toBe("/custom command");
    }

    expect(normalizeAgyMode("deep_review")).toBe("deep-sharded");
    expect(normalizeAgyMode("UI-UX-Review")).toBe("ui-review");
    expect(normalizeAgyMode("unknown-mode")).toBe("standard");
    expect(normalizeAgyRelayFallback("auto")).toBe("off");
    expect(normalizeAgyRelayFallback("none")).toBe("off");
    expect(normalizeAgyRelayFallback("OmniRoute")).toBe("omniroute");
    expect(normalizeAgyRelayFallback("bogus")).toBe("off");
  });

  it("applyTheme('light') removes html.dark and updates meta[name='theme-color']", () => {
    document.documentElement.classList.add("dark");
    const resolved = applyTheme("light");

    expect(resolved).toBe("light");
    expect(document.documentElement.classList.contains("dark")).toBe(false);
    expect(document.documentElement.dataset.theme).toBe("light");
    const meta = document.querySelector('meta[name="theme-color"]');
    expect(meta?.getAttribute("content")).toBe("#f4f6fa");
  });

  it("useDialogA11y traps Tab/Shift+Tab focus, closes on Escape, and restores trigger focus", async () => {
    render(<DialogHarness />);
    const trigger = screen.getByRole("button", { name: "Open Dialog" });
    trigger.focus();
    expect(document.activeElement).toBe(trigger);

    fireEvent.click(trigger);
    const first = screen.getByRole("button", { name: "First Action" });
    const last = screen.getByRole("button", { name: "Last Action" });

    await waitFor(() => expect(document.activeElement).toBe(first));

    // Shift+Tab from first wraps to last
    fireEvent.keyDown(document, { key: "Tab", shiftKey: true });
    expect(document.activeElement).toBe(last);

    // Tab from last wraps to first
    fireEvent.keyDown(document, { key: "Tab" });
    expect(document.activeElement).toBe(first);

    // Escape closes dialog and restores focus to trigger
    fireEvent.keyDown(document, { key: "Escape" });
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(document.activeElement).toBe(trigger);
  });

  it("parseHashRoute maps canonical top-level routes and media shortcuts", () => {
    expect(parseHashRoute("#media")).toEqual({ route: "media", mediaTab: null, linkToken: null });
    expect(parseHashRoute("#cinema")).toEqual({ route: "media", mediaTab: "cinema", linkToken: null });
    expect(parseHashRoute("#radio")).toEqual({ route: "media", mediaTab: "radio", linkToken: null });
    expect(parseHashRoute("#routines")).toEqual({ route: "routines", mediaTab: null, linkToken: null });
    expect(parseHashRoute("#antigravity")).toEqual({ route: "antigravity", mediaTab: null, linkToken: null });
    expect(parseHashRoute("#switchcraft")).toEqual({ route: "switchcraft", mediaTab: null, linkToken: null });
    expect(parseHashRoute("#nexscore")).toEqual({ route: "nexscore", mediaTab: null, linkToken: null });
    expect(parseHashRoute("#settings")).toEqual({ route: "settings", mediaTab: null, linkToken: null });
    expect(parseHashRoute("#about")).toEqual({ route: "about", mediaTab: null, linkToken: null });
  });

  it("WavyProgress supports role='slider' and ArrowRight/Home/End keyboard seeking", () => {
    const onSeek = vi.fn();
    render(<WavyProgress progress={0.4} onSeek={onSeek} />);
    const slider = screen.getByRole("slider", { name: "Playback progress" });
    expect(slider.getAttribute("aria-valuenow")).toBe("40");

    fireEvent.keyDown(slider, { key: "ArrowRight" });
    expect(onSeek).toHaveBeenLastCalledWith(expect.closeTo(0.45, 5));

    fireEvent.keyDown(slider, { key: "Home" });
    expect(onSeek).toHaveBeenLastCalledWith(0);

    fireEvent.keyDown(slider, { key: "End" });
    expect(onSeek).toHaveBeenLastCalledWith(1);
  });

  it("SudokuPanel exposes row/gridcell roles, accessible labels, and keyboard digit input", () => {
    render(
      <I18nProvider>
        <SudokuPanel />
      </I18nProvider>,
    );
    const rows = screen.getAllByRole("row");
    expect(rows).toHaveLength(9);

    const cells = screen.getAllByRole("gridcell");
    expect(cells).toHaveLength(81);

    const emptyCell = cells.find((c) => (c.getAttribute("aria-label") ?? "").endsWith("empty"));
    expect(emptyCell).toBeTruthy();

    fireEvent.click(emptyCell!);
    fireEvent.keyDown(emptyCell!, { key: "5" });
    expect(emptyCell!.textContent).toBe("5");
    expect(emptyCell!.getAttribute("aria-label")).toContain("5");

    fireEvent.keyDown(emptyCell!, { key: "Backspace" });
    expect(emptyCell!.textContent).toBe("");
    expect(emptyCell!.getAttribute("aria-label")).toContain("empty");
  });

  it("sanitizeHttpUrl blocks javascript:/data: and allows http:/https:/relative paths", () => {
    expect(sanitizeHttpUrl("javascript:alert(1)")).toBeNull();
    expect(sanitizeHttpUrl("DATA:text/html,<script>alert(1)</script>")).toBeNull();
    expect(sanitizeHttpUrl("vbscript:msgbox(1)")).toBeNull();
    expect(sanitizeHttpUrl("https://example.com/card")).toBe("https://example.com/card");
    expect(sanitizeHttpUrl("http://example.com/info")).toBe("http://example.com/info");
    expect(sanitizeHttpUrl("/docs/rules")).toMatch(/^https?:\/\/.+\/docs\/rules$/);
  });
});
