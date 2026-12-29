// SPDX-License-Identifier: GPL-3.0-only
/**
 * Client-only GitHub Secret Gist backup client for Web PWA.
 * Uses the stateless Hub CORS-relay for Device Flow (`scope=gist`), optional offline PAT fallback,
 * and talks directly to `https://api.github.com/gists` (`public: false` always).
 */
import { apiFetch } from "./api";

export const CLIENT_GIST_AUTH_KEY = "cevlon_client_gist_auth_v1";
export const GIST_BACKUP_MARKER = "[cevlon-backup-v2]";
export const GIST_BACKUP_DESCRIPTION = `Cevlon Client-Only Config Backups ${GIST_BACKUP_MARKER}`;
export const GIST_INDEX_FILE = "cevlon-backup-index.json";
export const GIST_FILE_PREFIX = "cevlon-backup-";
const DEFAULT_API_BASE = "https://api.github.com";

export interface WebGistAuth {
  token: string;
  login: string;
  gistId?: string;
  authMode: "device_flow" | "pat";
}

export interface GistDeviceBackupEntry {
  deviceId: string;
  platform: string;
  encrypted: boolean;
  updatedAtEpochMs: number;
  fileName: string;
  sha256: string;
}

export interface GistDeviceFlowStartResp {
  ok: boolean;
  device_code?: string;
  user_code?: string;
  verification_uri?: string;
  expires_in?: number;
  interval?: number;
  error?: string;
}

export interface GistDeviceFlowPollResp {
  ok: boolean;
  status: string;
  access_token?: string;
  user?: { login?: string; name?: string; avatar_url?: string };
  error?: string;
}

function sanitizeDeviceId(raw: string): string {
  const clean = raw.trim().replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 64);
  return clean || "web_local";
}

function authHeaders(token: string): Record<string, string> {
  return {
    Authorization: `Bearer ${token}`,
    Accept: "application/vnd.github+json",
    "X-GitHub-Api-Version": "2022-11-28",
    "Content-Type": "application/json",
  };
}

export function getGistAuth(): WebGistAuth | null {
  try {
    const raw = localStorage.getItem(CLIENT_GIST_AUTH_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<WebGistAuth>;
    if (!parsed.token || typeof parsed.token !== "string") return null;
    return {
      token: parsed.token,
      login: typeof parsed.login === "string" ? parsed.login : "",
      gistId: typeof parsed.gistId === "string" && parsed.gistId ? parsed.gistId : undefined,
      authMode: parsed.authMode === "pat" ? "pat" : "device_flow",
    };
  } catch {
    return null;
  }
}

export function saveGistAuth(auth: WebGistAuth): void {
  localStorage.setItem(CLIENT_GIST_AUTH_KEY, JSON.stringify(auth));
}

export function clearGistAuth(): void {
  try {
    localStorage.removeItem(CLIENT_GIST_AUTH_KEY);
  } catch {
    // Ignore storage errors.
  }
}

export async function startWebGistDeviceFlow(): Promise<GistDeviceFlowStartResp> {
  const resp = await apiFetch("/api/v1/launcher/backups/github/device/start", { method: "POST" });
  return (await resp.json()) as GistDeviceFlowStartResp;
}

export async function pollWebGistDeviceFlow(deviceCode: string): Promise<GistDeviceFlowPollResp> {
  const resp = await apiFetch("/api/v1/launcher/backups/github/device/poll", {
    method: "POST",
    body: JSON.stringify({ device_code: deviceCode }),
  });
  return (await resp.json()) as GistDeviceFlowPollResp;
}

export async function connectGistWithPat(token: string, apiBase = DEFAULT_API_BASE): Promise<WebGistAuth> {
  const clean = token.trim();
  if (!clean) throw new Error("GitHub token is required");
  const resp = await fetch(`${apiBase.replace(/\/$/, "")}/user`, {
    method: "GET",
    headers: authHeaders(clean),
  });
  if (!resp.ok) {
    throw new Error(`GitHub authentication failed (HTTP ${resp.status})`);
  }
  const user = (await resp.json()) as { login?: string };
  const auth: WebGistAuth = {
    token: clean,
    login: user.login || "github",
    authMode: "pat",
  };
  saveGistAuth(auth);
  return auth;
}

interface GitHubGistFile {
  filename?: string;
  content?: string | null;
  raw_url?: string;
  truncated?: boolean;
}

interface GitHubGistResponse {
  id: string;
  html_url?: string;
  description?: string;
  public?: boolean;
  files?: Record<string, GitHubGistFile>;
}

async function readGistFile(gist: GitHubGistResponse, fileName: string, token: string): Promise<string | null> {
  const file = gist.files?.[fileName];
  if (!file) return null;
  if (!file.truncated && typeof file.content === "string") return file.content;
  if (file.raw_url) {
    const resp = await fetch(file.raw_url, { headers: authHeaders(token) });
    if (resp.ok) return resp.text();
  }
  return typeof file.content === "string" ? file.content : null;
}

export async function discoverBackupGistId(token: string, apiBase = DEFAULT_API_BASE): Promise<string | null> {
  const resp = await fetch(`${apiBase.replace(/\/$/, "")}/gists?per_page=100`, {
    headers: authHeaders(token),
  });
  if (!resp.ok) throw new Error(`GitHub list gists failed (HTTP ${resp.status})`);
  const list = (await resp.json()) as GitHubGistResponse[];
  for (const gist of list) {
    if (gist.files?.[GIST_INDEX_FILE] || (gist.description ?? "").includes(GIST_BACKUP_MARKER)) {
      if (gist.id) return gist.id;
    }
  }
  return null;
}

export async function uploadBackupToGist(params: {
  token: string;
  deviceId: string;
  platform: string;
  payloadJson: string;
  encrypted: boolean;
  contentSha256: string;
  knownGistId?: string;
  apiBase?: string;
}): Promise<{ gistId: string; htmlUrl: string; fileName: string }> {
  const base = (params.apiBase ?? DEFAULT_API_BASE).replace(/\/$/, "");
  const safeDev = sanitizeDeviceId(params.deviceId);
  const fileName = `${GIST_FILE_PREFIX}${safeDev}.json`;
  let gistId: string | null = params.knownGistId?.trim() || (await discoverBackupGistId(params.token, base));

  let indexObj: { schemaVersion: number; devices: Record<string, GistDeviceBackupEntry> } = {
    schemaVersion: 1,
    devices: {},
  };
  if (gistId) {
    const getResp = await fetch(`${base}/gists/${encodeURIComponent(gistId)}`, {
      headers: authHeaders(params.token),
    });
    if (getResp.status === 404) {
      gistId = null;
    } else if (getResp.ok) {
      const existingGist = (await getResp.json()) as GitHubGistResponse;
      const rawIdx = await readGistFile(existingGist, GIST_INDEX_FILE, params.token);
      if (rawIdx) {
        try {
          const parsed = JSON.parse(rawIdx) as { schemaVersion?: number; devices?: Record<string, GistDeviceBackupEntry> };
          if (parsed.devices && typeof parsed.devices === "object") {
            indexObj = { schemaVersion: 1, devices: parsed.devices };
          }
        } catch {
          indexObj = { schemaVersion: 1, devices: {} };
        }
      }
    } else {
      throw new Error(`Failed reading existing Gist (HTTP ${getResp.status})`);
    }
  }

  indexObj.devices[safeDev] = {
    deviceId: safeDev,
    platform: params.platform,
    encrypted: params.encrypted,
    updatedAtEpochMs: Date.now(),
    fileName,
    sha256: params.contentSha256,
  };

  const body: Record<string, unknown> = {
    description: GIST_BACKUP_DESCRIPTION,
    files: {
      [fileName]: { content: params.payloadJson },
      [GIST_INDEX_FILE]: { content: JSON.stringify(indexObj, null, 2) },
    },
  };
  if (!gistId) {
    // Always create Secret Gists (never public).
    body.public = false;
  }

  const resp = await fetch(gistId ? `${base}/gists/${encodeURIComponent(gistId)}` : `${base}/gists`, {
    method: gistId ? "PATCH" : "POST",
    headers: authHeaders(params.token),
    body: JSON.stringify(body),
  });
  if (!resp.ok) throw new Error(`GitHub Gist upload failed (HTTP ${resp.status})`);
  const saved = (await resp.json()) as GitHubGistResponse;
  const currentAuth = getGistAuth();
  if (currentAuth && currentAuth.token === params.token) {
    saveGistAuth({ ...currentAuth, gistId: saved.id });
  }
  return { gistId: saved.id, htmlUrl: saved.html_url ?? "", fileName };
}

export async function listGistDeviceBackups(
  token: string,
  knownGistId?: string,
  apiBase = DEFAULT_API_BASE,
): Promise<GistDeviceBackupEntry[]> {
  const base = apiBase.replace(/\/$/, "");
  const gistId = knownGistId?.trim() || (await discoverBackupGistId(token, base));
  if (!gistId) return [];
  const resp = await fetch(`${base}/gists/${encodeURIComponent(gistId)}`, { headers: authHeaders(token) });
  if (resp.status === 404) return [];
  if (!resp.ok) throw new Error(`GitHub Gist read failed (HTTP ${resp.status})`);
  const gist = (await resp.json()) as GitHubGistResponse;
  const rawIdx = await readGistFile(gist, GIST_INDEX_FILE, token);
  if (rawIdx) {
    try {
      const parsed = JSON.parse(rawIdx) as { devices?: Record<string, GistDeviceBackupEntry> };
      const values = Object.values(parsed.devices ?? {});
      if (values.length > 0) {
        return values.sort((a, b) => (b.updatedAtEpochMs || 0) - (a.updatedAtEpochMs || 0));
      }
    } catch {
      // Fallback to file listing below.
    }
  }
  return Object.keys(gist.files ?? {})
    .filter((name) => name.startsWith(GIST_FILE_PREFIX) && name.endsWith(".json") && name !== GIST_INDEX_FILE)
    .map((fileName) => ({
      deviceId: fileName.slice(GIST_FILE_PREFIX.length, -".json".length),
      platform: "unknown",
      encrypted: false,
      updatedAtEpochMs: 0,
      fileName,
      sha256: "",
    }));
}

export async function downloadGistDeviceBackup(
  token: string,
  fileName: string,
  knownGistId?: string,
  apiBase = DEFAULT_API_BASE,
): Promise<string> {
  const base = apiBase.replace(/\/$/, "");
  const gistId = knownGistId?.trim() || (await discoverBackupGistId(token, base));
  if (!gistId) throw new Error("No Cevlon backup Gist found");
  const resp = await fetch(`${base}/gists/${encodeURIComponent(gistId)}`, { headers: authHeaders(token) });
  if (!resp.ok) throw new Error(`GitHub Gist fetch failed (HTTP ${resp.status})`);
  const gist = (await resp.json()) as GitHubGistResponse;
  const content = await readGistFile(gist, fileName, token);
  if (content === null) throw new Error(`Backup file not found in Gist: ${fileName}`);
  return content;
}
