import { useCallback, useEffect, useState } from "react";
import { Keyboard, Lightbulb, RefreshCw } from "lucide-react";
import { apiJson } from "../../lib/api";

interface OmniDeskState {
  keyboard_profile: string;
  polling_rate_hz: number;
  rapid_trigger_mm: number;
  desk_glow_enabled: boolean;
  desk_glow_brightness: number;
  desk_glow_scene: string;
  ambilight_enabled: boolean;
  ambilight_mode: string;
}

const DEFAULT_STATE: OmniDeskState = {
  keyboard_profile: "Gaming",
  polling_rate_hz: 8000,
  rapid_trigger_mm: 0.3,
  desk_glow_enabled: true,
  desk_glow_brightness: 0.7,
  desk_glow_scene: "Focus",
  ambilight_enabled: true,
  ambilight_mode: "Screen Sync",
};

const PROFILES = ["FPS 0.1mm", "Gaming", "Typing", "Silent"];
const POLLING_RATES = [1000, 2000, 4000, 8000];

export function OmniDeskPanel() {
  const [state, setState] = useState<OmniDeskState>(DEFAULT_STATE);
  const [notice, setNotice] = useState("");
  const [loading, setLoading] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const res = await apiJson<Partial<OmniDeskState>>("/api/v1/omnidesk/state");
      setState({ ...DEFAULT_STATE, ...res });
      setNotice("");
    } catch {
      setNotice("OmniDesk offline; showing defaults.");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const apply = async (patch: Partial<OmniDeskState>) => {
    const next = { ...state, ...patch };
    setState(next);
    try {
      await apiJson("/api/v1/omnidesk/command", { method: "POST", body: JSON.stringify(patch) });
      setNotice("Applied OmniDesk update.");
    } catch {
      setNotice("Queued locally (OmniDesk unavailable).");
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Keyboard className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-base font-semibold text-text">OmniDesk &amp; Peripherals</h2>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
        </button>
      </div>

      {notice && <p className="text-xs text-text-muted">{notice}</p>}

      <div className="rounded-2xl border border-border bg-surface/60 p-4 space-y-3">
        <div className="text-xs font-semibold text-text">Hall-Effect Keyboard Profile</div>
        <div className="flex flex-wrap gap-2">
          {PROFILES.map((p) => (
            <button
              key={p}
              type="button"
              onClick={() => void apply({ keyboard_profile: p })}
              className={`rounded-xl border px-3 py-1.5 text-xs transition ${
                state.keyboard_profile === p ? "border-accent bg-accent/15 text-text" : "border-border bg-surface text-text-muted"
              }`}
            >
              {p}
            </button>
          ))}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-xs text-text-muted">Polling Rate:</span>
          {POLLING_RATES.map((hz) => (
            <button
              key={hz}
              type="button"
              onClick={() => void apply({ polling_rate_hz: hz })}
              className={`rounded-lg border px-2.5 py-1 text-xs ${
                state.polling_rate_hz === hz ? "border-accent bg-accent/15 text-text" : "border-border bg-surface text-text-muted"
              }`}
            >
              {hz} Hz
            </button>
          ))}
        </div>
      </div>

      <div className="rounded-2xl border border-border bg-surface/60 p-4 space-y-3">
        <div className="flex items-center gap-2 text-xs font-semibold text-text">
          <Lightbulb className="h-4 w-4 text-accent" aria-hidden="true" /> Desk Glow &amp; Ambilight
        </div>
        <div className="flex flex-wrap gap-3 text-xs">
          <label className="inline-flex items-center gap-2 text-text">
            <input
              type="checkbox"
              checked={state.desk_glow_enabled}
              onChange={(e) => void apply({ desk_glow_enabled: e.target.checked })}
            />
            Desk Glow ({state.desk_glow_scene})
          </label>
          <label className="inline-flex items-center gap-2 text-text">
            <input
              type="checkbox"
              checked={state.ambilight_enabled}
              onChange={(e) => void apply({ ambilight_enabled: e.target.checked })}
            />
            Ambilight ({state.ambilight_mode})
          </label>
        </div>
        <label className="block text-xs text-text-muted">
          Brightness: {Math.round(state.desk_glow_brightness * 100)}%
          <input
            type="range"
            min={0}
            max={1}
            step={0.05}
            value={state.desk_glow_brightness}
            onChange={(e) => void apply({ desk_glow_brightness: Number(e.target.value) })}
            className="mt-1 w-full accent-accent"
          />
        </label>
      </div>
    </div>
  );
}
