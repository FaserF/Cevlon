// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useLayoutEffect, useRef, type RefObject } from "react";

const useIsomorphicLayoutEffect = typeof window !== "undefined" ? useLayoutEffect : useEffect;

const FOCUSABLE_SELECTOR = [
  "a[href]",
  "button:not([disabled])",
  "input:not([disabled]):not([type='hidden'])",
  "select:not([disabled])",
  "textarea:not([disabled])",
  "[tabindex]:not([tabindex='-1'])",
].join(", ");

function isElementVisible(el: HTMLElement): boolean {
  if (el.hasAttribute("inert") || el.hidden || el.getAttribute("aria-hidden") === "true") return false;
  if (el.closest("[hidden], [inert], [aria-hidden='true']")) return false;
  const style = window.getComputedStyle(el);
  return style.display !== "none" && style.visibility !== "hidden";
}

function getFocusableElements(container: HTMLElement): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(isElementVisible);
}

export interface UseDialogA11yOptions {
  open: boolean;
  onClose?: () => void;
  containerRef?: RefObject<HTMLElement | null>;
  initialFocusRef?: RefObject<HTMLElement | null>;
  restoreFocus?: boolean;
  closeOnEscape?: boolean;
}

/**
 * Reusable modal/drawer/sheet accessibility hook:
 * - Saves and restores focus to the trigger element on close
 * - Moves initial focus inside the dialog
 * - Traps Tab / Shift+Tab within focusable children
 * - Closes on Escape (when onClose provided)
 */
export function useDialogA11y({
  open,
  onClose,
  containerRef,
  initialFocusRef,
  restoreFocus = true,
  closeOnEscape = true,
}: UseDialogA11yOptions): RefObject<HTMLDivElement | null> {
  const fallbackRef = useRef<HTMLDivElement | null>(null);
  const resolvedRef = (containerRef ?? fallbackRef) as RefObject<HTMLElement | null>;
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useIsomorphicLayoutEffect(() => {
    if (!open || typeof document === "undefined") return;
    const prevActive = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const container = resolvedRef.current;

    const focusTimer = window.setTimeout(() => {
      if (initialFocusRef?.current) {
        initialFocusRef.current.focus();
        return;
      }
      if (!container) return;
      const items = getFocusableElements(container);
      if (items.length > 0) {
        items[0].focus();
      } else {
        if (!container.hasAttribute("tabindex")) container.setAttribute("tabindex", "-1");
        container.focus();
      }
    }, 0);

    const onKeyDown = (ev: KeyboardEvent) => {
      if (closeOnEscape && ev.key === "Escape" && onCloseRef.current) {
        ev.stopPropagation();
        ev.preventDefault();
        onCloseRef.current();
        return;
      }
      if (ev.key !== "Tab" || !resolvedRef.current) return;
      const items = getFocusableElements(resolvedRef.current);
      if (items.length === 0) {
        ev.preventDefault();
        return;
      }
      const first = items[0];
      const last = items[items.length - 1];
      const active = document.activeElement as HTMLElement | null;
      if (ev.shiftKey) {
        if (!active || active === first || !resolvedRef.current.contains(active)) {
          ev.preventDefault();
          last.focus();
        }
      } else if (!active || active === last || !resolvedRef.current.contains(active)) {
        ev.preventDefault();
        first.focus();
      }
    };

    document.addEventListener("keydown", onKeyDown, true);
    return () => {
      window.clearTimeout(focusTimer);
      document.removeEventListener("keydown", onKeyDown, true);
      if (restoreFocus && prevActive && prevActive.isConnected) {
        prevActive.focus();
      }
    };
  }, [open, closeOnEscape, initialFocusRef, resolvedRef, restoreFocus]);

  return fallbackRef;
}

/**
 * ArrowLeft / ArrowRight / Home / End roving focus helper for horizontal ARIA tablists.
 */
export function handleTablistKeyDown(ev: React.KeyboardEvent<HTMLElement>): void {
  if (!["ArrowLeft", "ArrowRight", "Home", "End"].includes(ev.key)) return;
  const tabs = Array.from(ev.currentTarget.querySelectorAll<HTMLElement>('[role="tab"]:not([disabled])'));
  if (tabs.length === 0) return;
  const currentIdx = tabs.indexOf(document.activeElement as HTMLElement);
  let nextIdx = currentIdx >= 0 ? currentIdx : 0;
  if (ev.key === "ArrowRight") nextIdx = (nextIdx + 1) % tabs.length;
  else if (ev.key === "ArrowLeft") nextIdx = (nextIdx - 1 + tabs.length) % tabs.length;
  else if (ev.key === "Home") nextIdx = 0;
  else if (ev.key === "End") nextIdx = tabs.length - 1;
  ev.preventDefault();
  tabs[nextIdx].focus();
  tabs[nextIdx].click();
}
