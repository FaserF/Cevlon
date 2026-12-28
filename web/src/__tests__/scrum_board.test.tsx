// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ScrumBoardView } from "../components/scrum/ScrumBoardView";

const mockState = {
  ok: true,
  columns: ["backlog", "planned", "queued", "running", "paused_quota", "in_review", "awaiting_release", "done"],
  links: {
    cevlon_board_url: "https://hub.example.org",
    agy_headless_url: "https://agy.example.org",
    ha_sentinel_url: "https://ha.example.org/ha-sentinel",
  },
  labelTaxonomy: {
    bug: { color: "d73a4a", axis: "type", description: "Bug" },
    "fixed:dev": { color: "c5def5", axis: "fixed", description: "Fixed in dev" },
    "priority:p1": { color: "d93f0b", axis: "priority", description: "P1" },
  },
  tasks: [
    {
      task_id: "scr_1",
      issue_key: "CEV-42",
      title: "Fix playback seek stall",
      prompt: "Redacted stacktrace",
      priority: "P1",
      status: "awaiting_release",
      repo_full_name: "FaserF/Cevlon",
      internal_only: true,
      labels: ["bug", "priority:p1", "fixed:dev"],
      reported_version: "0.9.1-dev0",
      fixed_in_version: "0.9.1-dev2",
      fixed_channel: "dev",
      fixed_in_dev_version: "0.9.1-dev2",
      occurrence_count: 2,
      commits: [{ sha: "abcdef123456", message: "fix: seek stall", version: "0.9.1-dev2" }],
      comments: [],
      subtasks: [],
      jump_links: {
        cevlon: "https://hub.example.org/#/scrum/CEV-42",
        agy: "https://agy.example.org?task=CEV-42",
        sentinel: "https://ha.example.org/ha-sentinel?issue=CEV-42",
      },
    },
  ],
};

vi.mock("../lib/api", () => ({
  apiJson: vi.fn(async (url: string) => {
    if (url.includes("/api/scrum/state")) return mockState;
    return { ok: true, issue_key: "CEV-43" };
  }),
}));

describe("ScrumBoardView", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("renders internal issue key, awaiting_release column, version badge, and deep links", async () => {
    render(<ScrumBoardView />);
    await waitFor(() => expect(screen.getByText("CEV-42")).toBeTruthy());
    expect(screen.getByText("Awaiting Release")).toBeTruthy();
    expect(screen.getByText("dev:0.9.1-dev2")).toBeTruthy();
    expect(screen.getByText("AGY Headless")).toBeTruthy();
    expect(screen.getByText("HA Sentinel")).toBeTruthy();

    fireEvent.click(screen.getByText("Fix playback seek stall"));
    await waitFor(() => expect(screen.getByRole("dialog")).toBeTruthy());
    expect(screen.getByText("Open in AGY Headless")).toBeTruthy();
    expect(screen.getByText("Open in HA Sentinel")).toBeTruthy();
    expect(screen.getByText("Version Lifecycle")).toBeTruthy();
  });
});
