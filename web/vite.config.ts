import { existsSync, readFileSync } from "node:fs";
import { resolve } from "node:path";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import { statsAssetsVitePlugin } from "./scripts/ensureStatsAssets.mjs";

const identityPath = resolve(import.meta.dirname, "../app-identity.json");
const appIdentityRaw = JSON.parse(readFileSync(identityPath, "utf-8")) as {
  displayName: string;
  shortName: string;
  subtitle: string;
  description: string;
  slug: string;
  serviceId: string;
  imageRepo: string;
  repoSlug: string;
  repoUrl?: string;
  pagesUrl?: string;
  customDomain?: string;
  branch?: string;
  packageId: string;
  version?: string;
  uriScheme?: string;
  defaultPort: number;
};

const [repoOwner = "", repoName = ""] = appIdentityRaw.repoSlug.split("/");
const repoUrl = (appIdentityRaw.repoUrl || `https://github.com/${appIdentityRaw.repoSlug}`).replace(/\/+$/, "");
const customDomain = (appIdentityRaw.customDomain || "").replace(/^https?:\/\//i, "").replace(/\/+$/, "");
const pagesUrl = customDomain
  ? `https://${customDomain}/`
  : appIdentityRaw.pagesUrl
    ? `${appIdentityRaw.pagesUrl.replace(/\/+$/, "")}/`
    : repoOwner && repoName
      ? `https://${repoOwner.toLowerCase()}.github.io/${repoName}/`
      : "";
const appIdentity = {
  ...appIdentityRaw,
  repoUrl,
  pagesUrl,
  releasesUrl: `${repoUrl}/releases`,
  changelogUrl: `${repoUrl}/blob/${appIdentityRaw.branch || "main"}/CHANGELOG.md`,
  uriScheme: appIdentityRaw.uriScheme || appIdentityRaw.slug,
  version: appIdentityRaw.version || "",
};

const localNotificationsDist = resolve(import.meta.dirname, "../../repo-template/frontend-template/notifications/dist/index.js");
const useLocalNotifications = existsSync(localNotificationsDist);
const localAddonUiDist = resolve(import.meta.dirname, "../../repo-template/frontend-template/addon-ui/dist/index.js");
const localAddonUiCss = resolve(import.meta.dirname, "../../repo-template/frontend-template/addon-ui/tailwind.css");
const useLocalAddonUi = existsSync(localAddonUiDist) && existsSync(localAddonUiCss);
const localUniversalSearchDist = resolve(import.meta.dirname, "../../repo-template/frontend-template/universal-search/dist/index.js");
const useLocalUniversalSearch = existsSync(localUniversalSearchDist);

export default defineConfig({
  base: "./",
  resolve: {
    dedupe: ["react", "react-dom", "lit", "@lit/reactive-element", "lucide-react"],
    alias: {
      ...(useLocalNotifications
        ? {
            "@faserf/notifications": localNotificationsDist,
          }
        : {}),
      ...(useLocalAddonUi
        ? {
            "@faserf/addon-ui/tailwind.css": localAddonUiCss,
            "@faserf/addon-ui": localAddonUiDist,
          }
        : {}),
      ...(useLocalUniversalSearch
        ? {
            "@faserf/universal-search": localUniversalSearchDist,
          }
        : {}),
    },
  },
  define: {
    __APP_IDENTITY__: JSON.stringify(appIdentity),
  },
  plugins: [
    react(),
    tailwindcss(),
    statsAssetsVitePlugin({
      repoRoot: resolve(import.meta.dirname, ".."),
      assetsDir: resolve(import.meta.dirname, "src/assets"),
      repoName: appIdentity.slug || "cevlon",
    }),
    {
      name: "app-identity-html-and-manifest",
      transformIndexHtml(html) {
        return html.replace(/<title>.*?<\/title>/, `<title>${appIdentity.displayName}</title>`);
      },
      generateBundle() {
        const manifestPath = resolve(import.meta.dirname, "public/manifest.webmanifest");
        const manifest = JSON.parse(readFileSync(manifestPath, "utf-8")) as Record<string, unknown>;
        manifest.name = appIdentity.displayName;
        manifest.short_name = appIdentity.shortName;
        manifest.description = appIdentity.description;
        this.emitFile({
          type: "asset",
          fileName: "manifest.webmanifest",
          source: `${JSON.stringify(manifest, null, 2)}\n`,
        });
      },
    },
    {
      name: "cast-receiver-dev-alias",
      configureServer(server) {
        server.middlewares.use((req, _res, next) => {
          if (req.url === "/cast-receiver.js") {
            req.url = "/src/cast-receiver/receiver.ts";
          }
          next();
        });
      },
    },
  ],
  build: {
    outDir: "dist",
    assetsDir: "assets",
    sourcemap: false,
    rollupOptions: {
      input: {
        main: resolve(import.meta.dirname, "index.html"),
        "cast-receiver": resolve(import.meta.dirname, "src/cast-receiver/receiver.ts"),
      },
      output: {
        entryFileNames: (chunk) =>
          chunk.name === "cast-receiver" ? "cast-receiver.js" : "assets/[name]-[hash].js",
        manualChunks(id) {
          if (id.includes("node_modules")) {
            if (/[\\/]node_modules[\\/](react|react-dom|scheduler)[\\/]/.test(id)) {
              return "vendor-react";
            }
            if (/[\\/]node_modules[\\/]lucide-react[\\/]/.test(id)) {
              return "vendor-icons";
            }
            if (/[\\/]node_modules[\\/](lit|lit-html|lit-element|@lit)[\\/]/.test(id)) {
              return "vendor-lit";
            }
            if (/[\\/]node_modules[\\/](@faserf|framer-motion|motion-dom|motion-utils)[\\/]/.test(id)) {
              return "vendor-ui";
            }
            return undefined;
          }
          if (/[\\/]src[\\/](components[\\/]media[\\/](Cinema|WebLiveTv)|media[\\/]cinemaApi)/.test(id)) {
            return "feature-cinema";
          }
          if (/[\\/]src[\\/](components[\\/]media[\\/]Video|media[\\/]video)/.test(id)) {
            return "feature-video";
          }
          if (/[\\/]src[\\/](components[\\/]media|media)[\\/]/.test(id)) {
            return "feature-media";
          }
          return undefined;
        },
      },
    },
  },
  server: {
    proxy: {
      "/api": `http://127.0.0.1:${appIdentity.defaultPort}`,
      "/ws": { target: `ws://127.0.0.1:${appIdentity.defaultPort}`, ws: true },
    },
  },
});
