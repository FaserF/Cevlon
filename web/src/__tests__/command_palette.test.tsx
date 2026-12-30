import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import { GlobalCommandPalette } from "../components/GlobalCommandPalette";

describe("GlobalCommandPalette keyboard navigation & a11y", () => {
  it("tracks activeIdx via ArrowDown/ArrowUp, marks aria-selected, executes Enter, and closes on Escape", () => {
    const onClose = vi.fn();
    const onHome = vi.fn();
    const onSettings = vi.fn();
    const onGoMedia = vi.fn();

    render(
      <GlobalCommandPalette
        open
        onClose={onClose}
        onGoMedia={onGoMedia}
        navCommands={[
          { id: "nav:home", title: "Go Home", group: "Navigate", onSelect: onHome },
          { id: "nav:settings", title: "Open Settings", group: "Navigate", onSelect: onSettings },
        ]}
      />,
    );

    const input = screen.getByRole("combobox");
    fireEvent.change(input, { target: { value: "o" } });
    const options = screen.getAllByRole("option");
    expect(options.length).toBeGreaterThanOrEqual(2);

    const first = options[0];
    const second = options[1];
    expect(first.getAttribute("aria-selected")).toBe("true");
    expect(second.getAttribute("aria-selected")).toBe("false");
    expect(input.getAttribute("aria-activedescendant")).toBe(first.id);

    fireEvent.keyDown(input, { key: "ArrowDown" });
    expect(first.getAttribute("aria-selected")).toBe("false");
    expect(second.getAttribute("aria-selected")).toBe("true");
    expect(input.getAttribute("aria-activedescendant")).toBe(second.id);

    fireEvent.keyDown(input, { key: "ArrowUp" });
    expect(first.getAttribute("aria-selected")).toBe("true");

    fireEvent.keyDown(input, { key: "ArrowDown" });
    fireEvent.keyDown(input, { key: "Enter" });
    expect(onHome.mock.calls.length + onSettings.mock.calls.length).toBe(1);
    expect(onClose).toHaveBeenCalledTimes(1);

    fireEvent.keyDown(input, { key: "Escape" });
    expect(onClose).toHaveBeenCalledTimes(2);
  });
});
