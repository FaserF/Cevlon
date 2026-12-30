// SPDX-License-Identifier: GPL-3.0-only
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { hasSessionAuth } from "../../lib/sessionAuth";
import {
  ackWellbeing,
  applyWellbeingPreset,
  computeCircadianWebFilter,
  fetchWellbeingAnalytics,
  fetchWellbeingState,
  patchWellbeingConfig,
  resetWellbeingAnalytics,
  snoozeWellbeing,
  subscribeWellbeingStream,
  toggleWellbeingCinemaPause,
  sendWellbeingHeartbeat,
  type WellbeingAnalyticsSummary,
  type WellbeingPreset,
  type WellbeingSnapshotV2,
} from "../../lib/wellbeingApi";
import type { WellbeingKind } from "@faserf/notifications";

interface WellbeingContextValue {
  snapshot: WellbeingSnapshotV2 | null;
  analytics: WellbeingAnalyticsSummary | null;
  filter: { active: boolean; kelvin: number; dimOpacity: number; warmOpacity: number; grayscale: number };
  refresh: () => Promise<void>;
  refreshAnalytics: () => Promise<void>;
  applyPreset: (preset: WellbeingPreset | "calm_defaults") => Promise<void>;
  patchConfig: (patch: Record<string, unknown>) => Promise<void>;
  toggleCinemaPause: (active?: boolean, minutes?: number) => Promise<void>;
  ack: (kind: WellbeingKind | "all") => Promise<void>;
  snooze: (kind: WellbeingKind | "all", minutes?: number) => Promise<void>;
  resetStats: () => Promise<void>;
}

const WellbeingContext = createContext<WellbeingContextValue | null>(null);

function getWebDeviceId(): string {
  try {
    const key = "cevlon_web_device_id";
    let id = localStorage.getItem(key);
    if (!id) {
      id = `web_${Math.random().toString(36).slice(2, 10)}`;
      localStorage.setItem(key, id);
    }
    return id;
  } catch {
    return "web_browser";
  }
}

export function WellbeingProvider({ children }: { children: ReactNode }) {
  const [snapshot, setSnapshot] = useState<WellbeingSnapshotV2 | null>(null);
  const [analytics, setAnalytics] = useState<WellbeingAnalyticsSummary | null>(null);
  const [clockTick, setClockTick] = useState(0);
  const lastActivityRef = useRef<number>(Date.now());
  const notifiedKeysRef = useRef<Set<string>>(new Set());

  const refresh = useCallback(async () => {
    try {
      if (!(await hasSessionAuth())) return;
      const snap = await fetchWellbeingState("web");
      setSnapshot(snap);
    } catch {
      // Offline or unauthenticated
    }
  }, []);

  const refreshAnalytics = useCallback(async () => {
    try {
      if (!(await hasSessionAuth())) return;
      setAnalytics(await fetchWellbeingAnalytics());
    } catch {
      // Ignore offline
    }
  }, []);

  useEffect(() => {
    let cancelled = false;
    let unsub: (() => void) | null = null;
    void refresh();
    void refreshAnalytics();
    void hasSessionAuth()
      .then((authed) => {
        if (cancelled || !authed) return;
        unsub = subscribeWellbeingStream((eventName, snap) => {
          setSnapshot(snap);
          if (eventName === "wellbeing.ack" || eventName === "wellbeing.snooze") {
            notifiedKeysRef.current.clear();
            void refreshAnalytics();
          }
        });
      })
      .catch(() => undefined);
    const markActive = () => { lastActivityRef.current = Date.now(); };
    window.addEventListener("pointerdown", markActive, { passive: true });
    window.addEventListener("keydown", markActive, { passive: true });
    const timer = window.setInterval(() => {
      setClockTick((t) => t + 1);
      const isVisible = document.visibilityState === "visible";
      const recentlyActive = Date.now() - lastActivityRef.current <= 120_000;
      if (isVisible && recentlyActive) {
        void hasSessionAuth()
          .then((authed) => {
            if (!authed) return;
            return sendWellbeingHeartbeat(getWebDeviceId(), 1, 0, "web").then(setSnapshot);
          })
          .catch(() => undefined);
      }
    }, 60_000);
    return () => {
      cancelled = true;
      unsub?.();
      window.removeEventListener("pointerdown", markActive);
      window.removeEventListener("keydown", markActive);
      window.clearInterval(timer);
    };
  }, [refresh, refreshAnalytics]);

  // Native Web Notification delivery for newly due reminders (never duplicates)
  useEffect(() => {
    if (!snapshot || !snapshot.effective_config?.enabled || snapshot.suppressed) return;
    if (typeof Notification === "undefined" || Notification.permission !== "granted") return;
    for (const [kind, r] of Object.entries(snapshot.reminders ?? {})) {
      const key = `${kind}:${Math.floor(r.active_minutes / Math.max(1, r.threshold_minutes))}`;
      if (r.due && !r.snoozed && !notifiedKeysRef.current.has(key)) {
        notifiedKeysRef.current.add(key);
        try {
          new Notification("Wellbeing Break", {
            body: `${kind.replace(/_/g, " ")} (${Math.round(r.active_minutes)}m active)`,
            tag: "wellbeing_break_unified",
          });
        } catch {
          // Ignore browser restrictions
        }
      }
    }
  }, [snapshot]);

  const filter = useMemo(() => {
    void clockTick;
    return computeCircadianWebFilter(
      snapshot?.effective_config?.circadian,
      snapshot?.ha_context?.sunset_min ?? null,
      snapshot?.ha_context?.is_dark_outside ?? null,
    );
  }, [snapshot, clockTick]);

  const applyPreset = useCallback(async (preset: WellbeingPreset | "calm_defaults") => {
    setSnapshot(await applyWellbeingPreset(preset));
  }, []);

  const patchConfig = useCallback(async (patch: Record<string, unknown>) => {
    setSnapshot(await patchWellbeingConfig(patch));
  }, []);

  const toggleCinemaPause = useCallback(async (active?: boolean, minutes = 120) => {
    setSnapshot(await toggleWellbeingCinemaPause(active, minutes));
  }, []);

  const ack = useCallback(async (kind: WellbeingKind | "all") => {
    setSnapshot(await ackWellbeing(kind));
    notifiedKeysRef.current.clear();
    void refreshAnalytics();
  }, [refreshAnalytics]);

  const snooze = useCallback(async (kind: WellbeingKind | "all", minutes = 15) => {
    setSnapshot(await snoozeWellbeing(kind, minutes));
    void refreshAnalytics();
  }, [refreshAnalytics]);

  const resetStats = useCallback(async () => {
    setAnalytics(await resetWellbeingAnalytics());
  }, []);

  const value = useMemo<WellbeingContextValue>(
    () => ({ snapshot, analytics, filter, refresh, refreshAnalytics, applyPreset, patchConfig, toggleCinemaPause, ack, snooze, resetStats }),
    [snapshot, analytics, filter, refresh, refreshAnalytics, applyPreset, patchConfig, toggleCinemaPause, ack, snooze, resetStats],
  );

  return <WellbeingContext.Provider value={value}>{children}</WellbeingContext.Provider>;
}

export function useWellbeing(): WellbeingContextValue {
  const ctx = useContext(WellbeingContext);
  if (!ctx) {
    return {
      snapshot: null,
      analytics: null,
      filter: { active: false, kelvin: 6500, dimOpacity: 0, warmOpacity: 0, grayscale: 0 },
      refresh: async () => {},
      refreshAnalytics: async () => {},
      applyPreset: async () => {},
      patchConfig: async () => {},
      toggleCinemaPause: async () => {},
      ack: async () => {},
      snooze: async () => {},
      resetStats: async () => {},
    };
  }
  return ctx;
}
