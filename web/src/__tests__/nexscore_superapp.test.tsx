// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { BoardGamesPanel } from "../components/nexscore/BoardGamesPanel";

describe("NexScore Super-App new panels", () => {
  it("plays Connect 4 drops and detects a horizontal win", () => {
    const onComplete = vi.fn();
    render(<BoardGamesPanel onMatchComplete={onComplete} />);
    const col1 = () => screen.getAllByRole("button", { name: "Column 1" })[0];
    const col2 = () => screen.getAllByRole("button", { name: "Column 2" })[0];
    const col3 = () => screen.getAllByRole("button", { name: "Column 3" })[0];
    const col4 = () => screen.getAllByRole("button", { name: "Column 4" })[0];

    fireEvent.click(col1()); fireEvent.click(col1());
    fireEvent.click(col2()); fireEvent.click(col2());
    fireEvent.click(col3()); fireEvent.click(col3());
    fireEvent.click(col4());

    expect(screen.getByText(/Player 1 wins/i)).toBeTruthy();
    expect(onComplete).toHaveBeenCalledWith("connect4", "Player 1");
  });
});
