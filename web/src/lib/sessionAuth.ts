import { apiFetch, isPreviewMode } from "./api";

let cachedAuth: boolean | null = null;
let inflight: Promise<boolean> | null = null;

/**
 * Checks whether the current browser session is authenticated via `GET /api/v1/auth/me`
 * (which always returns HTTP 200 `{ authenticated: boolean }`) so background pollers and
 * WebSockets never trigger unauthenticated 401/403 console errors on anonymous loads.
 */
export async function hasSessionAuth(): Promise<boolean> {
  if (cachedAuth !== null) return cachedAuth;
  if (await isPreviewMode()) {
    cachedAuth = false;
    return false;
  }
  if (inflight) return inflight;
  inflight = apiFetch("/api/v1/auth/me")
    .then(async (resp) => {
      if (!resp.ok) return false;
      const data = (await resp.json()) as { authenticated?: boolean };
      if (data.authenticated !== true) return false;
      // On loopback without MEDIA_HUB_STRICT_AUTH, /api/v1/auth/me returns a synthetic
      // Local Owner principal while hermes_hub endpoints (/api/v1/notifications/mesh,
      // /api/dnd/*, /api/ws/updates) still require a real session and return 401/403.
      try {
        const hubResp = await apiFetch("/api/auth/me");
        if (hubResp.status === 401 || hubResp.status === 403) return false;
        if (hubResp.ok) {
          const hubData = (await hubResp.json()) as { authenticated?: boolean };
          if (hubData?.authenticated === false) return false;
        }
      } catch {
        // Tolerate standalone media_hub or test mocks that omit /api/auth/me.
      }
      return true;
    })
    .catch(() => false)
    .then((ok) => {
      cachedAuth = ok;
      inflight = null;
      return ok;
    });
  return inflight;
}

export function resetSessionAuthCache(authenticated: boolean | null = null): void {
  cachedAuth = authenticated;
  inflight = null;
}
