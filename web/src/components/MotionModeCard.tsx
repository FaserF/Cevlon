// SPDX-License-Identifier: GPL-3.0-only
import { useMotionMode, type FaserfMotionMode } from "../lib/useQolMotion";

const MOTION_OPTIONS: ReadonlyArray<{ id: FaserfMotionMode; label: string }> = [
  { id: "full", label: "Full (Expressive)" },
  { id: "subtle", label: "Subtle" },
  { id: "reduced", label: "Reduced" },
];

export function MotionModeCard() {
  const { preferred, osReduced, setMotionMode } = useMotionMode();
  return (
    <div className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-normal text-[var(--faserf-text)]">Motion &amp; Micro-Feedback</h3>
        {osReduced && (
          <span className="rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2.5 py-0.5 text-[11px] font-medium text-[var(--faserf-text-muted)]">
            OS Reduced Motion active
          </span>
        )}
      </div>
      <div className="flex flex-wrap gap-2">
        {MOTION_OPTIONS.map((opt) => (
          <button
            key={opt.id}
            type="button"
            onClick={() => setMotionMode(opt.id)}
            aria-pressed={preferred === opt.id}
            className={`faserf-pressable inline-flex min-h-[40px] items-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${
              preferred === opt.id
                ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
            }`}
          >
            <span>{opt.label}</span>
          </button>
        ))}
      </div>
    </div>
  );
}
