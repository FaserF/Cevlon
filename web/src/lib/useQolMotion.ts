// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "framer-motion";
import { createElement, type ReactNode } from "react";

export type FaserfMotionMode = "full" | "subtle" | "reduced";
export type WebHapticKind = "tick" | "confirm" | "reject" | "edge";
export type EdgeBumpDirection = "left" | "right" | "up" | "down";

const STORAGE_KEY = "cevlon.motion_mode";
const EMPTY_BACKSPACE_DEBOUNCE_MS = 240;

const HAPTIC_PATTERNS: Record<WebHapticKind, number | number[]> = {
  tick: 8,
  edge: 12,
  confirm: [10, 28, 16],
  reject: [22, 34, 26],
};

export function parseMotionMode(raw: string | null | undefined): FaserfMotionMode {
  const norm = raw?.trim().toLowerCase();
  if (norm === "subtle" || norm === "minimal" || norm === "calm" || norm === "soft") return "subtle";
  if (norm === "reduced" || norm === "off" || norm === "none" || norm === "false" || norm === "0") return "reduced";
  return "full";
}

export function prefersOsReducedMotion(): boolean {
  if (typeof window === "undefined" || typeof window.matchMedia !== "function") return false;
  return window.matchMedia("(prefers-reduced-motion: reduce)").matches;
}

export function resolveEffectiveMotionMode(
  preferred: FaserfMotionMode,
  osReduced: boolean = prefersOsReducedMotion(),
): FaserfMotionMode {
  return osReduced ? "reduced" : preferred;
}

export function shouldTriggerEmptyBackspace(key: string, value: string): boolean {
  return (key === "Backspace" || key === "Delete") && value.length === 0;
}

export function triggerWebHaptic(kind: WebHapticKind, mode: FaserfMotionMode = readEffectiveMotionMode()): boolean {
  if (mode === "reduced") return false;
  const nav = typeof navigator !== "undefined" ? (navigator as Navigator & { vibrate?: (p: number | number[]) => boolean }) : undefined;
  if (!nav || typeof nav.vibrate !== "function") return false;
  try {
    return nav.vibrate(HAPTIC_PATTERNS[kind]);
  } catch {
    return false;
  }
}

export function readStoredMotionMode(): FaserfMotionMode {
  if (typeof window === "undefined") return "full";
  try {
    return parseMotionMode(window.localStorage.getItem(STORAGE_KEY));
  } catch {
    return "full";
  }
}

export function readEffectiveMotionMode(): FaserfMotionMode {
  return resolveEffectiveMotionMode(readStoredMotionMode());
}

export function applyMotionModeToDocument(mode: FaserfMotionMode): void {
  if (typeof document === "undefined") return;
  document.documentElement.dataset.motionMode = resolveEffectiveMotionMode(mode);
}

export function useMotionMode() {
  const [preferred, setPreferred] = useState<FaserfMotionMode>(() => readStoredMotionMode());
  const [osReduced, setOsReduced] = useState<boolean>(() => prefersOsReducedMotion());

  useEffect(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return;
    const mq = window.matchMedia("(prefers-reduced-motion: reduce)");
    const onChange = (ev: MediaQueryListEvent) => setOsReduced(ev.matches);
    mq.addEventListener?.("change", onChange);
    return () => mq.removeEventListener?.("change", onChange);
  }, []);

  const effective = resolveEffectiveMotionMode(preferred, osReduced);

  useEffect(() => {
    if (typeof document !== "undefined") {
      document.documentElement.dataset.motionMode = effective;
    }
  }, [effective]);

  const setMotionMode = useCallback((next: FaserfMotionMode) => {
    setPreferred(next);
    try {
      window.localStorage.setItem(STORAGE_KEY, next);
    } catch {
      // Storage may be unavailable in private browsing.
    }
    window.dispatchEvent(new CustomEvent("cevlon:motion-mode", { detail: next }));
  }, []);

  useEffect(() => {
    const onSync = (ev: Event) => {
      const detail = (ev as CustomEvent<string>).detail;
      setPreferred(parseMotionMode(detail));
    };
    window.addEventListener("cevlon:motion-mode", onSync);
    return () => window.removeEventListener("cevlon:motion-mode", onSync);
  }, []);

  return { preferred, effective, osReduced, setMotionMode };
}

export function useRejectShake() {
  const [className, setClassName] = useState("");
  const lastFiredRef = useRef(0);
  const timerRef = useRef<number | null>(null);

  const trigger = useCallback((debounce = false) => {
    const mode = readEffectiveMotionMode();
    if (debounce) {
      const now = Date.now();
      if (now - lastFiredRef.current < EMPTY_BACKSPACE_DEBOUNCE_MS) return;
      lastFiredRef.current = now;
    }
    triggerWebHaptic("reject", mode);
    if (mode === "reduced") return;
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    setClassName("");
    window.requestAnimationFrame(() => {
      setClassName("faserf-shake-reject");
      timerRef.current = window.setTimeout(() => setClassName(""), 300);
    });
  }, []);

  useEffect(() => () => {
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
  }, []);

  return { className, trigger };
}

export function useEdgeBump() {
  const [className, setClassName] = useState("");
  const timerRef = useRef<number | null>(null);

  const bump = useCallback((direction: EdgeBumpDirection) => {
    const mode = readEffectiveMotionMode();
    triggerWebHaptic("edge", mode);
    if (mode === "reduced") return;
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    setClassName("");
    window.requestAnimationFrame(() => {
      setClassName(`faserf-edge-bump-${direction}`);
      timerRef.current = window.setTimeout(() => setClassName(""), 200);
    });
  }, []);

  useEffect(() => () => {
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
  }, []);

  return { className, bump };
}

export function useConfirmPop() {
  const [className, setClassName] = useState("");
  const timerRef = useRef<number | null>(null);

  const pop = useCallback(() => {
    const mode = readEffectiveMotionMode();
    triggerWebHaptic("confirm", mode);
    if (mode === "reduced") return;
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    setClassName("");
    window.requestAnimationFrame(() => {
      setClassName("faserf-confirm-pop");
      timerRef.current = window.setTimeout(() => setClassName(""), 260);
    });
  }, []);

  useEffect(() => () => {
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
  }, []);

  return { className, pop };
}

export function RollingNumber({ value, className }: { value: string | number; className?: string }) {
  const text = String(value);
  const { effective } = useMotionMode();
  if (effective === "reduced") {
    return createElement("span", { className: `tabular-nums ${className ?? ""}`.trim() }, text);
  }
  return createElement(
    "span",
    { className: `inline-flex items-baseline tabular-nums overflow-hidden ${className ?? ""}`.trim() },
    Array.from(text).map((ch, idx) =>
      createElement(
        AnimatePresence,
        { key: `${text.length - idx}`, mode: "popLayout", initial: false },
        createElement(
          motion.span,
          {
            key: ch,
            initial: { y: "65%", opacity: 0 },
            animate: { y: 0, opacity: 1 },
            exit: { y: "-65%", opacity: 0 },
            transition: { type: "spring", stiffness: 560, damping: 32 },
            className: "inline-block",
          },
          ch,
        ),
      ),
    ),
  );
}

export function ConfirmActionButton({
  confirmed,
  onClick,
  ariaLabel,
  className,
  defaultIcon,
  confirmedIcon,
}: {
  confirmed: boolean;
  onClick: () => void;
  ariaLabel: string;
  className?: string;
  defaultIcon: ReactNode;
  confirmedIcon: ReactNode;
}) {
  const { effective } = useMotionMode();
  return createElement(
    "button",
    {
      type: "button",
      "aria-label": ariaLabel,
      onClick: () => {
        triggerWebHaptic("confirm", effective);
        onClick();
      },
      className: `faserf-pressable inline-flex items-center justify-center ${className ?? ""}`.trim(),
    },
    createElement(
      AnimatePresence,
      { mode: "wait", initial: false },
      createElement(
        motion.span,
        {
          key: confirmed ? "ok" : "idle",
          initial: effective === "reduced" ? false : { scale: 0.6, opacity: 0 },
          animate: { scale: 1, opacity: 1 },
          exit: effective === "reduced" ? undefined : { scale: 0.7, opacity: 0 },
          transition: { type: "spring", stiffness: 560, damping: 26 },
          className: "inline-flex items-center",
        },
        confirmed ? confirmedIcon : defaultIcon,
      ),
    ),
  );
}
