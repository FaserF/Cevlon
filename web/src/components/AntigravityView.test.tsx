// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { AntigravityView } from "./AntigravityView";

vi.mock("../lib/api", () => ({
  apiJson: vi.fn(async (path: string) => {
    if (path === "/api/agy/quotas") return { nodes: {}, accounts: [] };
    if (path === "/api/agy/modes") return { default_mode: "standard", relay_fallback: "off" };
    if (path === "/api/paseo/agents") {
      return {
        agents: [
          {
            id: "worker-1",
            title: "Subagent Worker",
            status: "running",
            parent_session_id: "sess-1",
            summary_1l: "Executing checks",
          },
        ],
      };
    }
    if (path === "/api/agents") {
      return {
        sessions: [
          {
            session_id: "sess-1",
            source: "swarm",
            node_name: "node-a",
            title: "Optimize Hub",
            triage_state: "needs_input",
            summary_1l: "Waiting for approval",
            summary_source: "omniroute_cached",
            child_session_ids: ["worker-1"],
            pending_question: {
              question_id: "q-1",
              kind: "ask_question",
              prompt: "Proceed with Wave C?",
              options: [{ index: 0, label: "Yes, go", recommended: true }],
            },
          },
        ],
      };
    }
    return { ok: true };
  }),
}));

describe("AntigravityView", () => {
  it("renders triaged session cards, expands swarm children, and sends option answers", async () => {
    const { apiJson } = await import("../lib/api");
    render(<AntigravityView />);
    await waitFor(() => expect(screen.getByText("Optimize Hub")).toBeTruthy(), { timeout: 10000 });
    expect(screen.getByText("Proceed with Wave C?")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /Toggle subagents/i }));
    expect(screen.getByText("Subagent Worker")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /Yes, go/i }));
    await waitFor(
      () =>
        expect(apiJson).toHaveBeenCalledWith(
          "/api/agy/sessions/sess-1/answer",
          expect.objectContaining({ method: "POST" }),
        ),
      { timeout: 10000 },
    );
  }, 20000);
});
