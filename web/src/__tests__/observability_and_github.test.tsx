import { describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import { ErrorBoundary } from "@faserf/addon-ui";
import { cevlonLogger, reportWebAnomaly } from "../lib/logger";
import { DiagnosticsAndGithubCard } from "../components/DiagnosticsAndGithubCard";

describe("web observability & github integration", () => {
  it("logs UX anomalies cleanly with anomaly_type", () => {
    reportWebAnomaly("empty_card_render", "Card rendered without content");
    const entries = cevlonLogger.getEntries();
    expect(entries.some((e) => e.message.includes("[anomaly:empty_card_render]"))).toBe(true);
  });

  it("catches render crashes via @faserf/addon-ui ErrorBoundary", () => {
    const spy = vi.spyOn(console, "error").mockImplementation(() => undefined);
    function Boom(): React.JSX.Element {
      throw new Error("render boom");
    }
    render(
      <ErrorBoundary name="Test" logger={cevlonLogger}>
        <Boom />
      </ErrorBoundary>,
    );
    expect(screen.getByText(/render boom|something went wrong|error/i)).toBeTruthy();
    spy.mockRestore();
  });

  it("renders Linked Accounts, GitHub Device Login, Issues & Unified Logs", () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(JSON.stringify({ ok: true, entries: [], issues: [], accounts: {} }), { status: 200 })),
    );
    render(<DiagnosticsAndGithubCard />);
    expect(screen.getByText("Linked Accounts (HA SSO)")).toBeTruthy();
    expect(screen.getByText("GitHub Device Login")).toBeTruthy();
    expect(screen.getByText("Unified Logs")).toBeTruthy();
  });
});
