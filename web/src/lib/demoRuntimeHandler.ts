// SPDX-License-Identifier: GPL-3.0-only
/**
 * Stateful browser-side demo handler for FaserF live demo runtime.
 * Active only when window.__FASERF_DEMO_CONFIG__ is injected (static GitHub Pages / demo build).
 */

interface DemoWindow extends Window {
  __FASERF_DEMO_CONFIG__?: {
    backUrl?: string;
    demoBarPosition?: string;
    fixtures?: Record<string, unknown>;
    initialState?: Record<string, unknown>;
    scenarios?: string[];
  };
  __FASERF_DEMO_HANDLER__?: (ctx: {
    method: string;
    url: string;
    body: unknown;
    state: Record<string, unknown>;
    scenario: string;
    saveState: (next: Record<string, unknown>) => void;
  }) => unknown;
  __FASERF_DEMO_RESET__?: () => void;
  FaserfDemo?: {
    getState: () => Record<string, unknown>;
    setState: (next: Record<string, unknown>) => void;
    reset: () => void;
    backUrl?: string;
  };
}

function getDemoWindow(): DemoWindow | null {
  if (typeof window === "undefined") return null;
  const w = window as DemoWindow;
  return w.__FASERF_DEMO_CONFIG__ ? w : null;
}

export function isLiveDemoActive(): boolean {
  return Boolean(getDemoWindow());
}

export function getDemoBackUrl(): string {
  return getDemoWindow()?.__FASERF_DEMO_CONFIG__?.backUrl || "../";
}

export function resetLiveDemo(): void {
  const w = getDemoWindow();
  if (!w) return;
  try {
    sessionStorage.removeItem("faserf_demo_state_v1");
    sessionStorage.removeItem("faserf_demo_scenario");
  } catch {
    // ignore storage restrictions
  }
  if (typeof w.__FASERF_DEMO_RESET__ === "function") {
    w.__FASERF_DEMO_RESET__();
  } else {
    w.location.reload();
  }
}

function parseJsonBody(body: unknown): Record<string, unknown> {
  if (!body) return {};
  if (typeof body === "object") return body as Record<string, unknown>;
  if (typeof body === "string") {
    try {
      const parsed = JSON.parse(body);
      return parsed && typeof parsed === "object" ? (parsed as Record<string, unknown>) : {};
    } catch {
      return {};
    }
  }
  return {};
}

export function isSyntheticDemoStream(url?: string | null): boolean {
  return Boolean(url && url.startsWith("demo://"));
}

export function installDemoRuntimeHandler(): void {
  const w = getDemoWindow();
  if (!w || w.__FASERF_DEMO_HANDLER__) return;

  const ensureStates = (state: Record<string, unknown>): Record<string, string> => {
    const existing = state.haStates as Record<string, string> | undefined;
    if (existing && typeof existing === "object") return existing;
    const seed = {
      living_room_light: "on",
      cinema_bias_light: "on",
      reading_light: "off",
      desk_light: "on",
      living_room_climate: "21.5 °C",
      movie_time_scene: "off",
      power_watts: "184 W",
      weather: "18 °C · Clear",
    };
    state.haStates = seed;
    return seed;
  };

  w.__FASERF_DEMO_HANDLER__ = ({ method, url, body, state, saveState }) => {
    const path = url.split("?")[0].replace(/\/+$/, "");
    const payload = parseJsonBody(body);

    if (method === "GET" && path.endsWith("/api/smarthome/ecosystem")) {
      const states = ensureStates(state);
      const base = (w.__FASERF_DEMO_CONFIG__?.fixtures?.["GET /api/smarthome/ecosystem"] as Record<string, unknown> | undefined) ?? {};
      return { ...base, states };
    }

    if (method === "POST" && path.endsWith("/api/smarthome/toggle")) {
      const states = ensureStates(state);
      const entityId = String(payload.entity_id ?? "");
      const eco = (w.__FASERF_DEMO_CONFIG__?.fixtures?.["GET /api/smarthome/ecosystem"] as { entities?: Record<string, string> } | undefined)?.entities ?? {};
      const key = Object.entries(eco).find(([, v]) => v === entityId)?.[0] ?? entityId;
      const next = states[key] === "on" ? "off" : "on";
      states[key] = next;
      saveState(state);
      return { ok: true, entity_id: entityId, state: next, states };
    }

    if (method === "POST" && path.endsWith("/api/smarthome/service")) {
      const states = ensureStates(state);
      const service = String(payload.service ?? "");
      if (service === "turn_on" || service === "turn_off") {
        const eco = (w.__FASERF_DEMO_CONFIG__?.fixtures?.["GET /api/smarthome/ecosystem"] as { entities?: Record<string, string> } | undefined)?.entities ?? {};
        const eid = String((payload.service_data as { entity_id?: string } | undefined)?.entity_id ?? payload.entity_id ?? "");
        const key = Object.entries(eco).find(([, v]) => v === eid)?.[0];
        if (key) {
          states[key] = service === "turn_on" ? "on" : "off";
          saveState(state);
        }
      }
      return { ok: true, states };
    }

    if (method === "POST" && path.endsWith("/api/smarthome/remote/command")) {
      return { ok: true, command: payload.command ?? "ok", executed: true };
    }

    if (method === "POST" && path.endsWith("/api/v1/cinema/playstate")) {
      return { ok: true, recorded: true };
    }

    if (method === "POST" && /\/api\/v1\/chats\/threads\/[^/]+\/messages$/.test(path)) {
      const text = String(payload.content ?? payload.message ?? "").trim() || "Demo command";
      const now = Math.floor(Date.now() / 1000);
      return {
        ok: true,
        user_message: { msg_id: `u-${now}`, role: "user", content: text, created_at: now },
        message: {
          msg_id: `a-${now}`,
          role: "assistant",
          content: `Demo Hermes processed: "${text}". All smart home, cinema, and music actions run locally with synthetic state.`,
          resolved_by: "demo-assistant",
          created_at: now,
        },
      };
    }

    if (method === "POST" && path.endsWith("/api/v1/user/like")) {
      const likes = new Set<string>(Array.isArray(state.likes) ? (state.likes as string[]) : ["trk-midnight-1"]);
      const id = String(payload.id ?? "");
      if (id) {
        if (payload.liked === false) likes.delete(id);
        else likes.add(id);
      }
      state.likes = Array.from(likes);
      saveState(state);
      return { ok: true, likes: state.likes };
    }

    return undefined;
  };
}
