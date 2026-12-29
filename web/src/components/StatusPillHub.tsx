// SPDX-License-Identifier: GPL-3.0-only
import { useState, type ReactNode } from "react";
import { BellRing, ChevronDown, X } from "lucide-react";
import { RollingNumber } from "../lib/useQolMotion";

export interface StatusPillItem {
  id: string;
  label: string;
  tone?: "neutral" | "info" | "warn" | "ok";
  content: ReactNode;
}

/**
 * Single compact header status pill consolidating transient handoff, PWA,
 * connectivity, and update notices so zero automatic banners stack on screen.
 */
export function StatusPillHub({ items }: { items: StatusPillItem[] }) {
  const [open, setOpen] = useState(false);

  if (items.length === 0) return null;

  const primary = items[0];
  const toneClass =
    primary.tone === "warn"
      ? "border-amber-500/40 bg-amber-500/15 text-[var(--faserf-text)]"
      : primary.tone === "ok"
        ? "border-emerald-500/40 bg-emerald-500/15 text-[var(--faserf-text)]"
        : "border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] text-[var(--faserf-text)]";

  return (
    <div className="relative">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        aria-expanded={open}
        aria-label={items.length > 1 ? `${primary.label} (+${items.length - 1} more)` : primary.label}
        className={`faserf-pressable inline-flex min-h-[36px] items-center gap-1.5 rounded-full border px-3 text-xs font-medium transition hover:bg-[var(--faserf-surface-3)] ${toneClass}`}
      >
        <BellRing className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
        <span className="max-w-[140px] truncate">{primary.label}</span>
        {items.length > 1 && (
          <span className="rounded-full bg-[var(--faserf-surface-3)] px-1.5 py-0.5 text-[10px] font-semibold tabular-nums">
            +<RollingNumber value={items.length - 1} />
          </span>
        )}
        <ChevronDown
          className={`h-3 w-3 shrink-0 transition-transform ${open ? "rotate-180" : ""}`}
          aria-hidden="true"
        />
      </button>

      {open && (
        <div
          role="region"
          aria-label="Status details"
          className="fixed inset-x-3 top-16 z-50 max-h-[75dvh] overflow-y-auto rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-3 shadow-lg sm:absolute sm:inset-x-auto sm:right-0 sm:top-[calc(100%+8px)] sm:w-[380px]"
        >
          <div className="mb-2 flex items-center justify-between gap-2 px-1">
            <span className="text-xs font-semibold text-[var(--faserf-text)]">
              Status ({items.length})
            </span>
            <button
              type="button"
              onClick={() => setOpen(false)}
              aria-label="Close"
              className="grid h-7 w-7 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-surface-2)] hover:text-[var(--faserf-text)]"
            >
              <X className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
          <div className="space-y-2.5">
            {items.map((item) => (
              <div
                key={item.id}
                className="rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] p-2.5"
              >
                <div className="mb-1 text-[11px] font-semibold text-[var(--faserf-text-muted)]">
                  {item.label}
                </div>
                {item.content}
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
