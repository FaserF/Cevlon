// SPDX-License-Identifier: GPL-3.0-only
import { useEffect } from "react";
import { applyTheme, readStoredTheme, type ThemeMode } from "./theme";

interface TelegramBackButton {
  show?: () => void;
  hide?: () => void;
  onClick?: (cb: () => void) => void;
  offClick?: (cb: () => void) => void;
}

interface TelegramWebApp {
  initData?: string;
  colorScheme?: "light" | "dark";
  BackButton?: TelegramBackButton;
  ready?: () => void;
  expand?: () => void;
  onEvent?: (event: string, cb: () => void) => void;
  offEvent?: (event: string, cb: () => void) => void;
}

declare global {
  interface Window {
    Telegram?: {
      WebApp?: TelegramWebApp;
    };
  }
}

export function detectTelegramMiniApp(): { isTelegram: boolean; initData: string; colorScheme: "light" | "dark" | null } {
  if (typeof window === "undefined") {
    return { isTelegram: false, initData: "", colorScheme: null };
  }
  const wa = window.Telegram?.WebApp;
  const hashRaw = window.location.hash || "";
  const hashMatch = hashRaw.match(/(?:^|[#&])tgWebAppData=([^&]+)/);
  let hashData = "";
  if (hashMatch) {
    try {
      hashData = decodeURIComponent(hashMatch[1]);
    } catch {
      hashData = "";
    }
  }
  const initData = (wa?.initData || hashData || "").trim();
  const isTelegram = Boolean(initData || wa?.ready);
  const colorScheme = wa?.colorScheme === "light" || wa?.colorScheme === "dark" ? wa.colorScheme : null;
  return { isTelegram, initData, colorScheme };
}

export interface UseTelegramMiniAppOptions {
  canGoBack: boolean;
  onBack: () => void;
  onThemeChange?: (mode: ThemeMode) => void;
}

/**
 * Integrates Telegram Mini App SDK lifecycle (`ready`, `expand`, `BackButton`, `colorScheme`)
 * with safe `#tgWebAppData` hash fallback and zero side effects in standard browsers.
 */
export function useTelegramMiniApp({ canGoBack, onBack, onThemeChange }: UseTelegramMiniAppOptions): boolean {
  const { isTelegram } = detectTelegramMiniApp();

  useEffect(() => {
    if (typeof window === "undefined") return;
    const wa = window.Telegram?.WebApp;
    const info = detectTelegramMiniApp();
    if (!info.isTelegram) return;
    document.documentElement.dataset.telegramMiniApp = "true";
    try {
      wa?.ready?.();
      wa?.expand?.();
    } catch {
      // Ignore host bridge errors
    }

    const syncScheme = () => {
      const current = readStoredTheme();
      if (current !== "system") return;
      const scheme = wa?.colorScheme;
      if (scheme === "light" || scheme === "dark") {
        applyTheme(scheme);
        onThemeChange?.(scheme);
      }
    };
    syncScheme();
    wa?.onEvent?.("themeChanged", syncScheme);
    return () => {
      wa?.offEvent?.("themeChanged", syncScheme);
    };
  }, [onThemeChange]);

  useEffect(() => {
    if (typeof window === "undefined") return;
    const bb = window.Telegram?.WebApp?.BackButton;
    if (!bb) return;
    try {
      if (canGoBack) {
        bb.show?.();
        bb.onClick?.(onBack);
      } else {
        bb.hide?.();
      }
    } catch {
      // Ignore host bridge errors
    }
    return () => {
      try {
        bb.offClick?.(onBack);
      } catch {
        // Ignore cleanup errors
      }
    };
  }, [canGoBack, onBack]);

  return isTelegram;
}
