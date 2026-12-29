// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ConnectedAccountsHub } from "../components/media/ConnectedAccountsHub";
import { MediaHubSuiteTabs } from "../components/media/MediaHubSuiteTabs";
import { MediaPlayerProvider } from "../media/MediaPlayerContext";

vi.mock("../lib/api", () => ({
  apiFetch: vi.fn(),
  apiJson: vi.fn(),
  apiUrl: (p: string) => p,
  isPreviewMode: async () => false,
}));

vi.mock("../components/media/MediaHomeView", () => ({
  MediaHomeView: () => <div>Mock MediaHome</div>,
}));

import { apiFetch, apiJson } from "../lib/api";

const EMPTY_STATUS = {
  ok: true,
  authenticated: true,
  is_guest: false,
  user: { user_id: "oidc:alice", display_name: "Alice", role: "owner", is_admin: true },
  oidc_enabled: true,
  oidc_login_url: "/api/v1/auth/oidc/login?redirect=true",
  connected_count: 0,
  total_providers: 4,
  cdp_available: false,
  hub_public_url: "https://hub.example.test",
  spotify_redirect_uri: "https://hub.example.test/api/v1/accounts/sync/spotify/oauth/callback",
  oauth_configured: { spotify: false, youtube: false },
  providers: {
    spotify: { provider: "spotify", connected: false, username: "", display_name: "", avatar_url: "", auth_mode: "", updated_at: 0 },
    youtube_music: { provider: "youtube_music", connected: false, username: "", display_name: "", avatar_url: "", auth_mode: "", updated_at: 0 },
    youtube: { provider: "youtube", connected: false, username: "", display_name: "", avatar_url: "", auth_mode: "", updated_at: 0 },
    github: { provider: "github", connected: false, username: "", display_name: "", avatar_url: "", auth_mode: "", updated_at: 0 },
  },
};

function okResponse(data: unknown): Response {
  return { ok: true, json: async () => data } as unknown as Response;
}

describe("ConnectedAccountsHub & MediaHubSuiteTabs Accounts UX", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(apiFetch).mockResolvedValue(okResponse({ authenticated: true }));
    vi.mocked(apiJson).mockImplementation(async (path: string) => {
      if (path.includes("/api/v1/accounts/hub/status")) return EMPTY_STATUS;
      if (path.includes("/api/v1/vault")) return { entries: [] };
      return {};
    });
  });

  it("shows dedicated Accounts tab and prominent zero-account banner when 0 providers are linked", async () => {
    render(
      <MediaPlayerProvider>
        <MediaHubSuiteTabs />
      </MediaPlayerProvider>,
    );

    expect(screen.getByRole("tab", { name: /Accounts/i })).toBeTruthy();
    await waitFor(() => {
      expect(screen.getByText(/No accounts linked yet/i)).toBeTruthy();
    });
    expect(screen.getByText(/Accounts · 0\/4/i)).toBeTruthy();
  });

  it("renders all 4 provider cards and connects YouTube + YouTube Music together", async () => {
    vi.mocked(apiFetch).mockResolvedValueOnce(
      okResponse({ ok: true, verified: true, linked_providers: ["youtube", "youtube_music"], display_name: "Alice" }),
    );
    render(<ConnectedAccountsHub />);

    await waitFor(() => expect(screen.getByText("Spotify")).toBeTruthy());
    expect(screen.getByText("YouTube Music")).toBeTruthy();
    expect(screen.getByText("YouTube")).toBeTruthy();
    expect(screen.getByText("GitHub")).toBeTruthy();

    const quickBtns = screen.getAllByRole("button", { name: /Quick Session Login/i });
    fireEvent.click(quickBtns[1]); // YouTube Music

    const checkbox = screen.getByLabelText(/Link both YouTube & YouTube Music together/i) as HTMLInputElement;
    expect(checkbox.checked).toBe(true);

    const textarea = screen.getByPlaceholderText(/SAPISID/i);
    fireEvent.change(textarea, { target: { value: "SAPISID=abc; LOGIN_INFO=xyz" } });
    fireEvent.click(screen.getByRole("button", { name: /Verify & Connect YouTube Music/i }));

    await waitFor(() => {
      expect(apiFetch).toHaveBeenCalledWith(
        "/api/v1/accounts/sync/provider-session",
        expect.objectContaining({
          method: "POST",
          body: expect.stringContaining('"link_both_youtube":true'),
        }),
      );
    });
  });

  it("shows HA OIDC sign-in button and redirects via JSON url when unauthenticated", async () => {
    vi.mocked(apiJson).mockResolvedValueOnce({ ...EMPTY_STATUS, authenticated: false, user: null });
    vi.mocked(apiFetch).mockResolvedValueOnce(okResponse({ url: "https://ha.example.test/oidc/auth" }));
    const assignMock = vi.fn();
    Object.defineProperty(window, "location", { value: { ...window.location, assign: assignMock }, writable: true });

    render(<ConnectedAccountsHub />);
    const btn = await screen.findByRole("button", { name: /Sign in with Home Assistant/i });
    fireEvent.click(btn);

    await waitFor(() => expect(assignMock).toHaveBeenCalledWith("https://ha.example.test/oidc/auth"));
  });

  it("starts GitHub Device Flow and disconnects linked providers", async () => {
    vi.mocked(apiJson).mockResolvedValueOnce({
      ...EMPTY_STATUS,
      connected_count: 1,
      providers: {
        ...EMPTY_STATUS.providers,
        spotify: { provider: "spotify", connected: true, username: "alice_sp", display_name: "Alice SP", avatar_url: "", auth_mode: "sp_dc", updated_at: 1 },
      },
    });
    vi.mocked(apiFetch)
      .mockResolvedValueOnce(okResponse({ ok: true, user_code: "WXYZ-1234", device_code: "dc-1", verification_uri: "https://github.com/login/device", interval: 5, expires_in: 900 }))
      .mockResolvedValueOnce(okResponse({ ok: true }));
    vi.spyOn(window, "open").mockImplementation(() => null);

    render(<ConnectedAccountsHub />);
    await waitFor(() => expect(screen.getByText(/Alice SP/)).toBeTruthy());

    fireEvent.click(screen.getByRole("button", { name: /GitHub Device Login/i }));
    await waitFor(() => expect(screen.getByText("WXYZ-1234")).toBeTruthy());

    fireEvent.click(screen.getByRole("button", { name: /Disconnect/i }));
    await waitFor(() => {
      expect(apiFetch).toHaveBeenCalledWith("/api/v1/accounts/sync/spotify?device_id=web_pwa", { method: "DELETE" });
    });
  });
});
