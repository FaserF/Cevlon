import { existsSync } from "node:fs";
import { resolve } from "node:path";
import { defineConfig } from "vitest/config";
import { ensureStatsPlaceholders } from "./scripts/ensureStatsAssets.mjs";

const localNotificationsDist = resolve(import.meta.dirname, "../../repo-template/frontend-template/notifications/dist/index.js");
const useLocalNotifications = existsSync(localNotificationsDist);
ensureStatsPlaceholders(resolve(import.meta.dirname, "src/assets"));

export default defineConfig({
  resolve: {
    alias: {
      ...(useLocalNotifications
        ? {
            "@faserf/notifications": localNotificationsDist,
          }
        : {}),
    },
    dedupe: ["react", "react-dom", "lucide-react"],
  },
  test: {
    environment: "jsdom",
    globals: true,
    testTimeout: 20_000,
    exclude: ["node_modules/**", "dist/**", "e2e/**"],
  },
});
