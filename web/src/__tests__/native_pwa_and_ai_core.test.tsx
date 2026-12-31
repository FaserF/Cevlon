// SPDX-License-Identifier: GPL-3.0-only
import { beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryGraphPanel } from "../components/miniapps/MemoryGraphPanel";
import { FinanceHubPanel } from "../components/miniapps/FinanceHubPanel";
import { AgoraCouncilPanel } from "../components/miniapps/AgoraCouncilPanel";
import {
  buildOfflineEveningFeed,
  buildOfflineWeeklyDigest,
  filterItemsByPresetV21,
  writeAiCoreCache,
} from "../media/aiCoreOfflineFallback";
import type { EveningFeedResponse, EveningRecommendationItem } from "../media/cinemaRecommendationsTypes";

describe("Native Web PWA views & ai-core Spec v2.1 fallback", () => {
  beforeEach(() => {
    localStorage.clear();
    vi.restoreAllMocks();
  });

  it("renders MemoryGraphPanel with graph facts and core facts", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() =>
        Promise.resolve({
          ok: true,
          json: () =>
            Promise.resolve({
              ok: true,
              graph_count: 1,
              graph_facts: [{ label: "Service", name: "Cevlon", summary: "Super-App Hub" }],
              core_facts: [{ text: "Prefers dark liquid glass UI", source: "MEMORY.md" }],
            }),
        }),
      ),
    );
    render(<MemoryGraphPanel />);
    await waitFor(() => expect(screen.getByText(/1 nodes · 1 core/i)).toBeTruthy());
    expect(screen.getByText(/Prefers dark liquid glass UI/i)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /List/i }));
    expect(screen.getByText("Cevlon")).toBeTruthy();
  });

  it("renders FinanceHubPanel KPIs and switches tabs", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((url: string) =>
        Promise.resolve({
          ok: true,
          json: () =>
            Promise.resolve(
              String(url).includes("benchmarks")
                ? { ok: true, benchmarks: { msci_world: { label: "MSCI World", symbol: "IWDA.AS", points: [{ ts: 1, price: 100, pct: 12.4 }] } } }
                : {
                    ok: true,
                    ha_connected: true,
                    pg_connected: true,
                    entities: {
                      aggregated_net_worth: { entity_id: "sensor.nw", label: "Net Worth", state: "50000", enabled: true },
                      total_cash: { entity_id: "sensor.cash", label: "Cash", state: "10000", enabled: true },
                      etfs_total: { entity_id: "sensor.etf", label: "ETFs", state: "40000", enabled: true },
                    },
                    positions: [{ name: "MSCI World ETF", asset_class: "etf", market_value: 40000, profit_loss_percent: 14.2 }],
                    transactions: [{ applicant_name: "Employer", amount: 3000, tx_date: "2026-12-01", category: "Income" }],
                    accounts: [],
                    budgets: [{ category: "Groceries", monthly_limit: 500 }],
                    snapshots: [],
                  },
            ),
        }),
      ),
    );
    render(<FinanceHubPanel />);
    await waitFor(() => expect(screen.getByText("MSCI World")).toBeTruthy());
    fireEvent.click(screen.getByRole("tab", { name: /positions/i }));
    expect(screen.getByText("MSCI World ETF")).toBeTruthy();
    fireEvent.click(screen.getByRole("tab", { name: /accounts/i }));
    expect(screen.getByText("Groceries")).toBeTruthy();
  });

  it("renders AgoraCouncilPanel projects, motions, and teams", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((url: string) =>
        Promise.resolve({
          ok: true,
          json: () =>
            Promise.resolve(
              String(url).includes("/motions")
                ? { motions: [{ id: "m1", title: "Ship PWA v2", status: "open", summary: "Approve rollout" }] }
                : String(url).includes("/chat")
                  ? { messages: [{ id: "c1", sender: "Architect", text: "Ready to review" }] }
                  : String(url).includes("/teams")
                    ? { teams: [{ name: "Core", description: "Web & Server" }] }
                    : String(url).includes("/workers")
                      ? { workers: [{ name: "Auditor", role: "qa" }] }
                      : { projects: [{ name: "cevlon-pwa", title: "Cevlon PWA", status: "active" }] },
            ),
        }),
      ),
    );
    render(<AgoraCouncilPanel />);
    await waitFor(() => expect(screen.getByText("Ship PWA v2")).toBeTruthy());
    fireEvent.click(screen.getByRole("tab", { name: /chat/i }));
    expect(screen.getByText("Ready to review")).toBeTruthy();
    fireEvent.click(screen.getByRole("tab", { name: /teams/i }));
    expect(screen.getByText("Core")).toBeTruthy();
    expect(screen.getByText("Auditor")).toBeTruthy();
  });

  it("filters and serves Spec v2.1 offline fallback via aiCoreOfflineFallback", () => {
    const items: EveningRecommendationItem[] = [
      { id: "1", title: "Frieren", mediaType: "series", score: 9.2, bayesianRating: 9.0, genres: ["Fantasy"], isAnime: true, episodeCount: 28, isLocalLibrary: true },
      { id: "2", title: "Dune", mediaType: "movie", score: 8.6, bayesianRating: 8.2, genres: ["Sci-Fi"], isAnime: false, isLocalLibrary: false },
    ];
    expect(filterItemsByPresetV21(items, "quick_anime").map((i) => i.title)).toEqual(["Frieren"]);
    expect(filterItemsByPresetV21(items, "movie_night").map((i) => i.title)).toEqual(["Dune"]);

    const cachedFeed: EveningFeedResponse = {
      presetId: "all",
      items,
      catchUpEpisodes: [],
    };
    writeAiCoreCache("evening:all", cachedFeed);
    const offlineAnime = buildOfflineEveningFeed("anime", "evening:anime");
    expect(offlineAnime.fallback).toBe(true);
    expect(offlineAnime.presetId).toBe("anime");
    expect(offlineAnime.items.map((i) => i.title)).toEqual(["Frieren"]);

    const offlineDigest = buildOfflineWeeklyDigest("digest");
    expect(offlineDigest.fallback).toBe(true);
    expect(offlineDigest.headline).toBe("Offline Fallback");
  });
});
