// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";

/** Shared adaptive UI surface mode matching `de.faserf.tvshell.AdaptiveUiMode` + Web Cast-Only Ambient mode. */
export type AdaptiveUiMode = "auto" | "mobile" | "desktop" | "tv" | "cast-only";
export type ResolvedSurfaceMode = "mobile" | "desktop" | "tv" | "cast-only";

const UI_MODE_KEY = "cevlon_ui_mode";

export function normalizeUiMode(raw: string | null | undefined): AdaptiveUiMode {
  switch (raw?.trim().toLowerCase()) {
    case "cast-only":
    case "cast_only":
    case "castonly":
    case "ambient":
    case "chromecast":
      return "cast-only";
    case "tv":
    case "couch":
    case "television":
    case "big-picture":
    case "big_picture":
      return "tv";
    case "mobile":
    case "phone":
      return "mobile";
    case "desktop":
    case "pc":
      return "desktop";
    default:
      return "auto";
  }
}

export function readUrlUiModeOverride(search?: string): AdaptiveUiMode | null {
  try {
    const rawSearch = search ?? (typeof window !== "undefined" ? window.location.search : "");
    if (!rawSearch) return null;
    const params = new URLSearchParams(rawSearch);
    const castOnlyFlag = params.get("cast_only")?.trim().toLowerCase();
    if (castOnlyFlag === "1" || castOnlyFlag === "true") return "cast-only";
    const modeParam = params.get("mode")?.trim();
    if (!modeParam) return null;
    const normalized = normalizeUiMode(modeParam);
    return normalized === "auto" ? null : normalized;
  } catch {
    return null;
  }
}

export function readStoredUiMode(): AdaptiveUiMode {
  try {
    return normalizeUiMode(globalThis.localStorage?.getItem(UI_MODE_KEY));
  } catch {
    return "auto";
  }
}

export function resolveUiMode(requested: AdaptiveUiMode = readStoredUiMode()): ResolvedSurfaceMode {
  if (requested === "cast-only" || requested === "tv" || requested === "mobile" || requested === "desktop") {
    return requested;
  }
  const ua = typeof navigator !== "undefined" ? navigator.userAgent : "";
  if (/\b(TV|SmartTV|AndroidTV|GoogleTV|Web0S|Tizen|BRAVIA|AFTB|AFTT|Nintendo Switch)\b/i.test(ua)) {
    return "tv";
  }
  const width = typeof window !== "undefined" ? window.innerWidth : 1280;
  if (width < 768) return "mobile";
  return "desktop";
}

export function applyUiMode(mode: AdaptiveUiMode = readStoredUiMode()): ResolvedSurfaceMode {
  const resolved = resolveUiMode(mode);
  if (typeof document !== "undefined") {
    document.documentElement.dataset.uiMode = resolved;
    document.documentElement.dataset.uiModePref = mode;
    document.documentElement.style.setProperty("--faserf-tap-min", resolved === "tv" || resolved === "cast-only" ? "48px" : "44px");
    if (resolved === "tv" || resolved === "cast-only") {
      document.documentElement.style.setProperty("--faserf-focus-ring", "3px solid var(--faserf-accent, #38bdf8)");
    } else {
      document.documentElement.style.removeProperty("--faserf-focus-ring");
    }
  }
  return resolved;
}

export function saveUiMode(mode: AdaptiveUiMode): ResolvedSurfaceMode {
  try {
    globalThis.localStorage?.setItem(UI_MODE_KEY, mode);
  } catch {
    // Storage unavailable
  }
  return applyUiMode(mode);
}

/** Enables keyboard/D-pad spatial focus cycling for 10-ft TV Couch Mode. */
export function attachTvSpatialFocusHandler(): () => void {
  if (typeof window === "undefined") return () => {};
  const onKeyDown = (event: KeyboardEvent) => {
    if (document.documentElement.dataset.uiMode !== "tv") return;
    if (event.key !== "ArrowDown" && event.key !== "ArrowUp" && event.key !== "ArrowRight" && event.key !== "ArrowLeft") return;
    const tag = (event.target as HTMLElement | null)?.tagName;
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return;
    const focusables = Array.from(
      document.querySelectorAll<HTMLElement>('a[href], button:not([disabled]), [tabindex]:not([tabindex="-1"])'),
    ).filter((el) => el.offsetParent !== null);
    if (focusables.length === 0) return;
    const idx = focusables.indexOf(document.activeElement as HTMLElement);
    const delta = event.key === "ArrowDown" || event.key === "ArrowRight" ? 1 : -1;
    const next = focusables[(idx + delta + focusables.length) % focusables.length];
    next?.focus();
    event.preventDefault();
  };
  window.addEventListener("keydown", onKeyDown);
  return () => window.removeEventListener("keydown", onKeyDown);
}

export function useUiMode() {
  const [uiMode, setUiModeState] = useState<AdaptiveUiMode>(() => readUrlUiModeOverride() ?? readStoredUiMode());
  const resolved = resolveUiMode(uiMode);

  useEffect(() => {
    applyUiMode(uiMode);
    if (uiMode === "tv" || resolved === "tv" || resolved === "cast-only") {
      return attachTvSpatialFocusHandler();
    }
    return undefined;
  }, [uiMode, resolved]);

  const setUiMode = useCallback((mode: AdaptiveUiMode) => {
    setUiModeState(mode);
    saveUiMode(mode);
  }, []);

  return { uiMode, resolved, setUiMode };
}
