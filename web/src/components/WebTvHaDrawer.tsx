// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Lightbulb, RefreshCw, Sparkles, X } from "lucide-react";
import { fetchEcosystemSnapshot, toggleSmartHomeEntity } from "../lib/ecosystemApi";
import { hasSessionAuth } from "../lib/sessionAuth";
import { useDialogA11y } from "../lib/useDialogA11y";

export interface WebTvHaDrawerProps {
  open: boolean;
  onClose: () => void;
  onOpenFullSmartHome: () => void;
}

const PRETTY_LABELS: Record<string, string> = {
  living_room_light: "Living Room Lamp",
  cinema_bias_light: "Cinema Bias Light",
  reading_light: "Reading Light",
  desk_light: "Desk Light",
  living_room_climate: "Living Room Climate",
  movie_time_scene: "Movie Time Scene",
  power_watts: "Live Power",
  weather: "Weather",
};

const TOGGLEABLE_PREFIXES = ["light.", "switch.", "scene.", "input_boolean.", "fan."];

export function WebTvHaDrawer({ open, onClose, onOpenFullSmartHome }: WebTvHaDrawerProps) {
  const drawerRef = useDialogA11y({ open, onClose });
  const [entities, setEntities] = useState<Record<string, string>>({});
  const [states, setStates] = useState<Record<string, string>>({});
  const [roomFilter, setRoomFilter] = useState<"all" | "lights" | "sensors">("all");
  const [loading, setLoading] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      if (!(await hasSessionAuth())) return;
      const snap = await fetchEcosystemSnapshot();
      setEntities(snap.entities ?? {});
      setStates(snap.states ?? {});
    } catch {
      // keep existing state offline
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (open) void load();
  }, [open, load]);

  if (!open) return null;

  const entries = Object.entries(entities)
    .filter(([key]) => key !== "tv_remote" && key !== "remote_entity")
    .filter(([, eid]) => {
      if (roomFilter === "all") return true;
      const isToggle = TOGGLEABLE_PREFIXES.some((p) => eid.startsWith(p));
      return roomFilter === "lights" ? isToggle : !isToggle;
    });

  const handleToggle = async (key: string, eid: string) => {
    const prev = states[key] ?? "off";
    const next = prev === "on" ? "off" : "on";
    setStates((s) => ({ ...s, [key]: next }));
    try {
      await toggleSmartHomeEntity(eid);
    } catch {
      setStates((s) => ({ ...s, [key]: prev }));
    }
  };

  return (
    <aside
      ref={drawerRef}
      role="dialog"
      aria-modal="true"
      aria-label="Home Assistant Drawer"
      tabIndex={-1}
      className="cevlon-tv-drawer"
      data-testid="tv-ha-drawer"
    >
      <div className="flex items-center justify-between gap-2 pb-2">
        <div className="flex items-center gap-2">
          <Sparkles className="h-4 w-4 text-sky-300" aria-hidden="true" />
          <h2 className="cevlon-tv-drawer-title !m-0">Home Assistant</h2>
        </div>
        <div className="flex items-center gap-1">
          <button type="button" className="cevlon-tv-action !min-w-[44px] !min-h-[44px]" onClick={() => void load()} aria-label="Refresh">
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} />
          </button>
          <button type="button" className="cevlon-tv-action !min-w-[44px] !min-h-[44px]" onClick={onClose} aria-label="Close drawer">
            <X className="h-4 w-4" />
          </button>
        </div>
      </div>

      <div className="flex gap-1.5 pb-2">
        {(["all", "lights", "sensors"] as const).map((f) => (
          <button
            key={f}
            type="button"
            onClick={() => setRoomFilter(f)}
            className={`rounded-full px-3 py-1 text-xs font-semibold transition-colors ${
              roomFilter === f ? "bg-sky-400 text-slate-950" : "bg-white/10 text-slate-200 hover:bg-white/20"
            }`}
          >
            {f === "all" ? "All" : f === "lights" ? "Lights & Scenes" : "Climate & Info"}
          </button>
        ))}
      </div>

      <div className="flex-1 space-y-2 overflow-y-auto pr-1">
        {entries.length === 0 ? (
          <p className="text-xs text-slate-400 py-4">No Home Assistant entities configured.</p>
        ) : (
          entries.map(([key, eid]) => {
            const val = states[key] ?? "unknown";
            const isToggle = TOGGLEABLE_PREFIXES.some((p) => eid.startsWith(p));
            const isOn = val === "on";
            const label = PRETTY_LABELS[key] ?? key.replace(/[_-]+/g, " ").replace(/\b\w/g, (c) => c.toUpperCase());
            return (
              <button
                key={key}
                type="button"
                aria-pressed={isToggle ? isOn : undefined}
                onClick={() => (isToggle ? void handleToggle(key, eid) : onOpenFullSmartHome())}
                className={`cevlon-tv-row ${isToggle && isOn ? "is-on" : ""}`}
              >
                <span className="flex items-center gap-2.5 min-w-0">
                  <Lightbulb className={`h-4 w-4 shrink-0 ${isOn ? "text-amber-300" : "text-slate-400"}`} aria-hidden="true" />
                  <span className="truncate text-left">
                    <span className="block text-sm font-semibold">{label}</span>
                    <span className="block text-[11px] opacity-70">{val}</span>
                  </span>
                </span>
                {isToggle && (
                  <span
                    aria-hidden="true"
                    className={`h-5 w-9 rounded-full p-0.5 transition-colors shrink-0 ${isOn ? "bg-sky-400" : "bg-white/20"}`}
                  >
                    <span className={`block h-4 w-4 rounded-full bg-white shadow transition-transform ${isOn ? "translate-x-4" : ""}`} />
                  </span>
                )}
              </button>
            );
          })
        )}
      </div>

      <button type="button" className="cevlon-tv-row mt-2 justify-center font-semibold text-sky-200" onClick={onOpenFullSmartHome}>
        Open Full Smart Home
      </button>
    </aside>
  );
}
