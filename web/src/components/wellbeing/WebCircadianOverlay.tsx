// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { useWellbeing } from "./WellbeingContext";

/** Non-interactive CSS circadian blue-light, dim, and wind-down overlay (auto-pauses on fullscreen video). */
export function WebCircadianOverlay() {
  const { filter, snapshot } = useWellbeing();
  const [isFullscreen, setIsFullscreen] = useState(false);

  useEffect(() => {
    const onFs = () => setIsFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener("fullscreenchange", onFs);
    return () => document.removeEventListener("fullscreenchange", onFs);
  }, []);

  const pauseHdr = snapshot?.effective_config?.circadian?.pause_during_hdr !== false;
  if (!filter.active || (pauseHdr && isFullscreen)) return null;

  return (
    <div
      aria-hidden="true"
      data-testid="web-circadian-overlay"
      className="pointer-events-none fixed inset-0 z-[9990] transition-all duration-700"
      style={{
        backgroundColor: `rgba(255, 166, 77, ${filter.warmOpacity.toFixed(3)})`,
        boxShadow: filter.dimOpacity > 0 ? `inset 0 0 0 9999px rgba(0, 0, 0, ${filter.dimOpacity.toFixed(3)})` : undefined,
        backdropFilter: filter.grayscale > 0 ? `grayscale(${filter.grayscale.toFixed(2)})` : undefined,
      }}
    />
  );
}
