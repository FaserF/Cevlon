import React from "react";
import { createRoot } from "react-dom/client";
import { MotionConfig } from "framer-motion";
import { ErrorBoundary } from "@faserf/addon-ui";
import "./index.css";
import { I18nProvider } from "./i18n";
import { App } from "./App";
import { cevlonLogger, installWebObservability } from "./lib/logger";
import { migrateAllLegacyStorageKeys } from "./lib/legacyStorage";

migrateAllLegacyStorageKeys();
installWebObservability();

const rootEl = document.getElementById("root");
if (rootEl) {
  createRoot(rootEl).render(
    <React.StrictMode>
      <ErrorBoundary name="CevlonWeb" logger={cevlonLogger}>
        <MotionConfig reducedMotion="user">
          <I18nProvider>
            <App />
          </I18nProvider>
        </MotionConfig>
      </ErrorBoundary>
    </React.StrictMode>,
  );
}

if (typeof window !== "undefined" && "serviceWorker" in navigator) {
  const inIngress = window.location.pathname.includes("/api/hassio_ingress/");
  const isLoopback =
    window.location.hostname === "localhost" || window.location.hostname === "127.0.0.1";
  if (!inIngress && (window.isSecureContext || isLoopback)) {
    navigator.serviceWorker.register("./sw.js", { scope: "./" }).catch(() => undefined);
  }
}
