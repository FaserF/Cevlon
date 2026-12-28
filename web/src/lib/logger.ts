import {
  createFaserfLogger,
  installGlobalErrorHandlers,
  type FaserfLogger,
} from "@faserf/ui-core";

export const cevlonLogger: FaserfLogger = createFaserfLogger({
  source: "cevlon-web",
  level: "info",
  forwardLevel: "warning",
  endpoint: "./api/logs/client",
  flushIntervalMs: 2000,
  batchMaxSize: 20,
  rateLimitEvents: 30,
  rateLimitWindowMs: 60_000,
});

let teardownHandlers: (() => void) | null = null;

export function installWebObservability(): void {
  if (typeof window === "undefined" || teardownHandlers) return;
  teardownHandlers = installGlobalErrorHandlers(cevlonLogger, {
    interceptFetch: true,
    ignoreUrlSubstring: "/api/logs/client",
  });
  window.setTimeout(() => {
    const root = document.getElementById("root");
    if (root && root.childElementCount === 0 && (root.textContent ?? "").trim().length === 0) {
      cevlonLogger.error("[anomaly:blank_root_render] Web root remained empty after hydration", {
        source: "cevlon-web",
        component: "integrity",
        error_type: "blank_root_render",
      });
    }
  }, 4000);
}

export function reportWebAnomaly(anomalyType: string, message: string): void {
  cevlonLogger.error(`[anomaly:${anomalyType}] ${message}`, {
    source: "cevlon-web",
    component: "integrity",
    error_type: anomalyType,
  });
}
