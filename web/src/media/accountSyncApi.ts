// SPDX-License-Identifier: GPL-3.0-only
import { apiFetch, apiJson } from "../lib/api";

export type AccountProviderId = "spotify" | "youtube_music" | "youtube" | "github";

export interface HubProviderStatus {
  provider: AccountProviderId;
  connected: boolean;
  username: string;
  display_name: string;
  avatar_url: string;
  auth_mode: string;
  updated_at: number;
}

export interface AccountsHubStatus {
  ok: boolean;
  authenticated: boolean;
  is_guest: boolean;
  user: {
    user_id: string;
    display_name: string;
    role: string;
    is_admin: boolean;
  } | null;
  revision?: number;
  oidc_enabled: boolean;
  oidc_login_url: string;
  connected_count: number;
  total_providers: number;
  cdp_available: boolean;
  hub_public_url: string;
  spotify_redirect_uri: string;
  oauth_configured: {
    spotify: boolean;
    youtube: boolean;
  };
  providers: Record<AccountProviderId, HubProviderStatus>;
}

export interface ProviderConnectResponse {
  ok: boolean;
  verified?: boolean;
  warning?: string;
  error?: string;
  linked_providers?: string[];
  display_name?: string;
  username?: string;
  revision?: number;
}

export interface DeviceFlowStartResponse {
  ok: boolean;
  device_code?: string;
  user_code?: string;
  verification_uri?: string;
  verification_url?: string;
  expires_in?: number;
  interval?: number;
  error?: string;
}

export interface DeviceFlowPollResponse {
  ok: boolean;
  status?: string;
  error?: string;
  display_name?: string;
  username?: string;
  linked_providers?: string[];
}

function extractApiError(payload: unknown, fallback: string): string {
  if (!payload || typeof payload !== "object") return fallback;
  const obj = payload as Record<string, unknown>;
  const detail = obj.detail;
  if (typeof detail === "string" && detail.trim()) return detail;
  if (detail && typeof detail === "object" && "message" in detail) {
    return String((detail as Record<string, unknown>).message ?? fallback);
  }
  if (typeof obj.error === "string" && obj.error.trim()) return obj.error;
  return fallback;
}

async function postJsonSafe<T>(path: string, body: Record<string, unknown>, fallbackErr: string): Promise<T & { error?: string }> {
  const res = await apiFetch(path, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  let data: Record<string, unknown> = {};
  try {
    data = (await res.json()) as Record<string, unknown>;
  } catch {
    data = {};
  }
  if (!res.ok) {
    return { ok: false, error: extractApiError(data, fallbackErr) } as unknown as T & { error?: string };
  }
  return data as T & { error?: string };
}

export async function fetchAccountsHubStatus(): Promise<AccountsHubStatus> {
  return apiJson<AccountsHubStatus>("/api/v1/accounts/hub/status");
}

export async function connectProviderSession(params: {
  provider: AccountProviderId;
  cookie?: string;
  token_json?: string;
  access_token?: string;
  link_both_youtube?: boolean;
  device_id?: string;
}): Promise<ProviderConnectResponse> {
  return postJsonSafe<ProviderConnectResponse>(
    "/api/v1/accounts/sync/provider-session",
    {
      provider: params.provider,
      cookie: params.cookie ?? "",
      token_json: params.token_json ?? "",
      access_token: params.access_token ?? "",
      link_both_youtube: params.link_both_youtube ?? true,
      device_id: params.device_id ?? "web_pwa",
    },
    "Failed to connect provider session.",
  );
}

export async function disconnectSyncedProvider(provider: AccountProviderId): Promise<{ ok: boolean; error?: string }> {
  const res = await apiFetch(`/api/v1/accounts/sync/${encodeURIComponent(provider)}?device_id=web_pwa`, {
    method: "DELETE",
  });
  if (!res.ok) {
    const data = await res.json().catch(() => ({}));
    return { ok: false, error: extractApiError(data, `Could not disconnect ${provider}.`) };
  }
  return { ok: true };
}

export async function startSpotifyOAuth(): Promise<{ ok: boolean; auth_url?: string; redirect_uri?: string; error?: string }> {
  return postJsonSafe("/api/v1/accounts/sync/spotify/oauth/start", {}, "Spotify OAuth unavailable.");
}

export async function startYouTubeDeviceFlow(): Promise<DeviceFlowStartResponse> {
  return postJsonSafe("/api/v1/accounts/sync/youtube/device/start", {}, "Google Device Flow unavailable.");
}

export async function pollYouTubeDeviceFlow(deviceCode: string, linkBoth = true): Promise<DeviceFlowPollResponse> {
  return postJsonSafe(
    "/api/v1/accounts/sync/youtube/device/poll",
    { device_code: deviceCode, link_both_youtube: linkBoth, device_id: "web_pwa" },
    "Google Device Flow polling failed.",
  );
}

export async function startGitHubDeviceFlow(): Promise<DeviceFlowStartResponse> {
  return postJsonSafe("/api/v1/accounts/sync/github/device/start", {}, "GitHub Device Flow unavailable.");
}

export async function pollGitHubDeviceFlow(deviceCode: string): Promise<DeviceFlowPollResponse> {
  return postJsonSafe(
    "/api/v1/accounts/sync/github/device/poll",
    { device_code: deviceCode, device_id: "web_pwa" },
    "GitHub Device Flow polling failed.",
  );
}

export async function connectGitHubToken(token: string): Promise<ProviderConnectResponse> {
  return postJsonSafe("/api/v1/accounts/sync/github/token", { token, device_id: "web_pwa" }, "Invalid GitHub token.");
}

export async function saveProviderOAuthConfig(patch: {
  spotify_client_id?: string;
  spotify_client_secret?: string;
  google_oauth_client_id?: string;
  google_oauth_client_secret?: string;
}): Promise<{ ok: boolean; error?: string }> {
  return postJsonSafe("/api/v1/accounts/sync/oauth-config", patch, "Failed to save OAuth Client ID.");
}

export async function initiateHaOidcLogin(redirectAfter?: string): Promise<{ ok: boolean; error?: string }> {
  const target = redirectAfter ?? `${window.location.pathname}${window.location.search}${window.location.hash || "#media?tab=accounts"}`;
  try {
    const res = await apiFetch(`/api/v1/auth/oidc/login?redirect_after=${encodeURIComponent(target)}`);
    const data = (await res.json().catch(() => ({}))) as Record<string, unknown>;
    if (!res.ok || typeof data.url !== "string" || !data.url) {
      return { ok: false, error: extractApiError(data, "Home Assistant OIDC login is not configured.") };
    }
    window.location.assign(data.url);
    return { ok: true };
  } catch {
    return { ok: false, error: "Could not reach Hub OIDC login endpoint." };
  }
}
