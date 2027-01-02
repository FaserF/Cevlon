// SPDX-License-Identifier: GPL-3.0-only
import { Maximize2, Monitor, Radio, Tv } from "lucide-react";
import { useCastOnlyPrefs, type CastOnlyPrefs } from "../lib/castOnlyPrefs";
import { saveCastDevicePrefs } from "../lib/handoffApi";
import { getOrCreateWebDeviceId } from "../lib/handoffTypes";
import { useUiMode, type AdaptiveUiMode } from "../lib/uiMode";

export function UiModeAndCastCard() {
  const { uiMode, setUiMode } = useUiMode();
  const { prefs, updatePrefs: localUpdatePrefs } = useCastOnlyPrefs();
  const updatePrefs = (patch: Partial<CastOnlyPrefs>) => {
    localUpdatePrefs(patch);
    const serverPatch: Record<string, unknown> = {};
    if (patch.youtubeTargetApp !== undefined) serverPatch.youtube_target_app = patch.youtubeTargetApp;
    if (patch.dlnaTargetApp !== undefined) serverPatch.dlna_target_app = patch.dlnaTargetApp;
    if (patch.returnOnStopSec !== undefined) serverPatch.return_to_ambient_on_stop_sec = patch.returnOnStopSec;
    if (patch.returnOnPauseSec !== undefined) serverPatch.return_to_ambient_on_pause_sec = patch.returnOnPauseSec;
    if (patch.liveConnectMirror !== undefined) serverPatch.live_connect_mirror = patch.liveConnectMirror;
    if (Object.keys(serverPatch).length > 0) {
      void saveCastDevicePrefs(getOrCreateWebDeviceId(), serverPatch).catch(() => undefined);
    }
  };

  const modes: Array<{ id: AdaptiveUiMode; label: string; desc: string; icon: React.ReactNode }> = [
    {
      id: "auto",
      label: "Auto (Desktop Default)",
      desc: "Desktop on PC, Mobile on phone, TV on smart TVs",
      icon: <Monitor className="h-4 w-4" aria-hidden="true" />,
    },
    {
      id: "desktop",
      label: "Desktop",
      desc: "Standard windowed super-app layout",
      icon: <Monitor className="h-4 w-4" aria-hidden="true" />,
    },
    {
      id: "tv",
      label: "TV (Big Picture)",
      desc: "10-ft Google TV couch UI with D-pad navigation",
      icon: <Tv className="h-4 w-4" aria-hidden="true" />,
    },
    {
      id: "cast-only",
      label: "Cast-Only (Ambient)",
      desc: "Chromecast-style screensaver with phone-controlled cast",
      icon: <Radio className="h-4 w-4" aria-hidden="true" />,
    },
  ];

  const launchCastOnlyFullscreen = () => {
    setUiMode("cast-only");
    try {
      void document.documentElement.requestFullscreen?.();
    } catch {
      // User can press F11 if browser blocks fullscreen.
    }
  };

  const pillClass = (active: boolean) =>
    `min-h-[34px] rounded-full px-3 text-xs font-medium transition ${
      active
        ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
        : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
    }`;

  return (
    <div className="space-y-4 rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h3 className="text-base font-normal text-[var(--faserf-text)]">Display Mode &amp; Cast-Only</h3>
          <p className="text-xs text-[var(--faserf-text-muted)]">
            Switch between Desktop (default), TV Big Picture, or Chromecast-style Cast-Only ambient mode. Tip: launch directly via <code>?mode=cast-only</code>.
          </p>
        </div>
        <button
          type="button"
          onClick={launchCastOnlyFullscreen}
          className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)]"
        >
          <Maximize2 className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Cast-Only Fullscreen</span>
        </button>
      </div>

      <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-4">
        {modes.map((m) => {
          const active = uiMode === m.id;
          return (
            <button
              key={m.id}
              type="button"
              aria-pressed={active}
              onClick={() => setUiMode(m.id)}
              className={`flex flex-col items-start gap-1 rounded-2xl border p-3 text-left transition ${
                active
                  ? "border-[var(--faserf-accent)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)]"
                  : "border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              }`}
            >
              <span className="inline-flex items-center gap-1.5 text-sm font-semibold">
                {m.icon}
                <span>{m.label}</span>
              </span>
              <span className="text-[11px] opacity-80">{m.desc}</span>
            </button>
          );
        })}
      </div>

      <div className="grid grid-cols-1 gap-8 border-t border-[var(--faserf-border)] pt-4 sm:grid-cols-2">
        <div className="space-y-2.5">
          <div className="text-xs font-semibold text-[var(--faserf-text)]">Ambient Options</div>
          <label className="flex cursor-pointer items-center justify-start gap-2.5 text-xs text-[var(--faserf-text-muted)]">
            <input
              type="checkbox"
              checked={prefs.keepAwake}
              onChange={(e) => updatePrefs({ keepAwake: e.target.checked })}
              className="h-4 w-4 shrink-0 accent-[var(--faserf-accent)]"
            />
            <span>Keep Screen Awake (Wake Lock)</span>
          </label>
          <label className="flex cursor-pointer items-center justify-start gap-2.5 text-xs text-[var(--faserf-text-muted)]">
            <input
              type="checkbox"
              checked={prefs.showClock}
              onChange={(e) => updatePrefs({ showClock: e.target.checked })}
              className="h-4 w-4 shrink-0 accent-[var(--faserf-accent)]"
            />
            <span>Show Clock &amp; Date</span>
          </label>
          <label className="flex cursor-pointer items-center justify-start gap-2.5 text-xs text-[var(--faserf-text-muted)]">
            <input
              type="checkbox"
              checked={prefs.showSmartHomePills}
              onChange={(e) => updatePrefs({ showSmartHomePills: e.target.checked })}
              className="h-4 w-4 shrink-0 accent-[var(--faserf-accent)]"
            />
            <span>Show Smart Home Status Pills</span>
          </label>
          <label className="flex cursor-pointer items-center justify-start gap-2.5 text-xs text-[var(--faserf-text-muted)]">
            <input
              type="checkbox"
              checked={prefs.showPhoneHint}
              onChange={(e) => updatePrefs({ showPhoneHint: e.target.checked })}
              className="h-4 w-4 shrink-0 accent-[var(--faserf-accent)]"
            />
            <span>Show Phone-Control Hint</span>
          </label>
        </div>

        <div className="space-y-2.5">
          <div>
            <div className="mb-1 text-xs font-semibold text-[var(--faserf-text)]">OLED Auto-Dim</div>
            <div className="flex flex-wrap gap-1.5">
              {([
                [0, "Off"],
                [60, "60s"],
                [120, "2m"],
                [300, "5m"],
              ] as const).map(([sec, label]) => (
                <button
                  key={sec}
                  type="button"
                  aria-pressed={prefs.autoDimSeconds === sec}
                  onClick={() => updatePrefs({ autoDimSeconds: sec })}
                  className={pillClass(prefs.autoDimSeconds === sec)}
                >
                  {label}
                </button>
              ))}
            </div>
          </div>

          <div>
            <div className="mb-1 text-xs font-semibold text-[var(--faserf-text)]">Auto-Switch to Cast-Only After Idle</div>
            <div className="flex flex-wrap gap-1.5">
              {([0, 5, 10, 15, 30] as const).map((mins) => (
                <button
                  key={mins}
                  type="button"
                  aria-pressed={prefs.idleAutoCastMinutes === mins}
                  onClick={() => updatePrefs({ idleAutoCastMinutes: mins })}
                  className={pillClass(prefs.idleAutoCastMinutes === mins)}
                >
                  {mins === 0 ? "Off" : `${mins}m`}
                </button>
              ))}
            </div>
          </div>

          <label className="block space-y-1 text-xs text-[var(--faserf-text-muted)]">
            <span>Receiver Display Name (optional)</span>
            <input
              type="text"
              value={prefs.customDeviceName}
              onChange={(e) => updatePrefs({ customDeviceName: e.target.value })}
              placeholder="Cevlon Web"
              className="w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 py-1.5 text-xs text-[var(--faserf-text)]"
            />
          </label>
          <div className="flex flex-wrap gap-3 pt-1 text-xs text-[var(--faserf-text-muted)]">
            <label className="inline-flex cursor-pointer items-center gap-1.5">
              <input type="checkbox" checked={prefs.enableWebMediaSession} onChange={(e) => updatePrefs({ enableWebMediaSession: e.target.checked })} />
              <span>Media Session</span>
            </label>
            <label className="inline-flex cursor-pointer items-center gap-1.5">
              <input type="checkbox" checked={prefs.enableW3cRemotePlayback} onChange={(e) => updatePrefs({ enableW3cRemotePlayback: e.target.checked })} />
              <span>W3C Remote Playback</span>
            </label>
            <label className="inline-flex cursor-pointer items-center gap-1.5">
              <input type="checkbox" checked={prefs.enablePresentationReceiver} onChange={(e) => updatePrefs({ enablePresentationReceiver: e.target.checked })} />
              <span>Presentation Cast</span>
            </label>
          </div>
          <div className="flex flex-wrap gap-1.5">
            {([0, 15, 30, 60] as const).map((sec) => (
              <button key={sec} type="button" aria-pressed={prefs.returnOnStopSec === sec} onClick={() => updatePrefs({ returnOnStopSec: sec })} className={pillClass(prefs.returnOnStopSec === sec)}>
                {sec === 0 ? "Stop: Stay" : `Stop: ${sec}s`}
              </button>
            ))}
          </div>
          <div>
            <div className="mb-1 text-xs font-semibold text-[var(--faserf-text)]">Return to Ambient on Pause</div>
            <div className="flex flex-wrap gap-1.5">
              {([0, 60, 300, 600] as const).map((sec) => (
                <button key={sec} type="button" aria-pressed={prefs.returnOnPauseSec === sec} onClick={() => updatePrefs({ returnOnPauseSec: sec })} className={pillClass(prefs.returnOnPauseSec === sec)}>
                  {sec === 0 ? "Never" : `${Math.round(sec / 60)}m`}
                </button>
              ))}
            </div>
          </div>
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            <label className="block space-y-1 text-xs text-[var(--faserf-text-muted)]">
              <span>YouTube Target App</span>
              <select
                aria-label="YouTube Target App"
                value={prefs.youtubeTargetApp}
                onChange={(e) => updatePrefs({ youtubeTargetApp: e.target.value as CastOnlyPrefs["youtubeTargetApp"] })}
                className="w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2.5 py-1.5 text-xs text-[var(--faserf-text)]"
              >
                <option value="video_hub">Video Hub (SponsorBlock)</option>
                <option value="cinema">Cinema</option>
              </select>
            </label>
            <label className="block space-y-1 text-xs text-[var(--faserf-text-muted)]">
              <span>DLNA Target App</span>
              <select
                aria-label="DLNA Target App"
                value={prefs.dlnaTargetApp}
                onChange={(e) => updatePrefs({ dlnaTargetApp: e.target.value as CastOnlyPrefs["dlnaTargetApp"] })}
                className="w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2.5 py-1.5 text-xs text-[var(--faserf-text)]"
              >
                <option value="auto">Auto</option>
                <option value="cinema">Cinema</option>
                <option value="music_hub">Music Hub</option>
                <option value="video_hub">Video Hub</option>
              </select>
            </label>
          </div>
          <label className="flex cursor-pointer items-center justify-start gap-2.5 text-xs text-[var(--faserf-text-muted)]">
            <input
              type="checkbox"
              aria-label="Live Connect State Sync"
              checked={prefs.liveConnectMirror}
              onChange={(e) => updatePrefs({ liveConnectMirror: e.target.checked })}
              className="h-4 w-4 shrink-0 accent-[var(--faserf-accent)]"
            />
            <span>Live Connect State Sync</span>
          </label>
        </div>
      </div>
    </div>
  );
}
