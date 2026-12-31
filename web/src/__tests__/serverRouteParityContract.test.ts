// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";

interface DirEntryLike {
  name: string;
  isDirectory(): boolean;
}

interface FsLike {
  existsSync(targetPath: string): boolean;
  readdirSync(targetPath: string, opts: { withFileTypes: true }): DirEntryLike[];
  readFileSync(targetPath: string, encoding: "utf-8"): string;
}

interface PathLike {
  resolve(...parts: string[]): string;
  join(...parts: string[]): string;
  dirname(p: string): string;
  relative(from: string, to: string): string;
}

interface UrlLike {
  fileURLToPath(url: string): string;
}

async function loadNodeBuiltins(): Promise<{ fs: FsLike; path: PathLike; url: UrlLike }> {
  const fsMod = "node:fs";
  const pathMod = "node:path";
  const urlMod = "node:url";
  const [fs, path, url] = (await Promise.all([
    import(/* @vite-ignore */ fsMod),
    import(/* @vite-ignore */ pathMod),
    import(/* @vite-ignore */ urlMod),
  ])) as [FsLike, PathLike, UrlLike];
  return { fs, path, url };
}

const RUNTIME_EXTERNAL_PREFIXES = [
  "/api/hassio_ingress/",
  // Mounted at runtime from centralized faserf-addon-sdk (sibling repo-template absent in standalone CI)
  "/api/issue-reporter/",
];
const LEGACY_HERMES_FALLTHROUGH = new Set([
  "/api/agents",
  "/api/shop/drafts",
  "/api/games/discover",
]);
const TV_COMPANION_DIRECT_ROUTES = new Set([
  "/api/v1/apps",
  "/api/v1/apps/launch",
  "/api/v1/debloat",
  "/api/v1/debloat/apply",
  "/api/v1/tweaks",
  "/api/v1/shell",
  "/api/v1/remote/pointer",
]);

function walkFiles(
  fs: FsLike,
  path: PathLike,
  dir: string,
  exts: string[],
  skipDirs: Set<string>,
): string[] {
  if (!fs.existsSync(dir)) return [];
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (skipDirs.has(entry.name)) continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...walkFiles(fs, path, full, exts, skipDirs));
    } else if (exts.some((ext) => entry.name.endsWith(ext))) {
      out.push(full);
    }
  }
  return out;
}

function stripComments(source: string): string {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(?<!:)\/\/.*$/gm, "");
}

function normalizeSegments(rawPath: string): string[] {
  return rawPath
    .split("?")[0]
    .replace(/\$\{[^}]+\}/g, "{param}")
    .replace(/\{[^}]+\}/g, "{param}")
    .split("/")
    .filter(Boolean);
}

function segmentsMatch(fePath: string, bePath: string): boolean {
  const fsSegs = normalizeSegments(fePath);
  const bsSegs = normalizeSegments(bePath);
  if (fsSegs.length !== bsSegs.length) return false;
  return fsSegs.every(
    (seg, i) => seg === bsSegs[i] || seg === "{param}" || bsSegs[i] === "{param}",
  );
}

function loadGatewayMediaPrefixes(fs: FsLike, path: PathLike, serverDir: string): string[] {
  const gwPath = path.join(serverDir, "gateway.py");
  if (!fs.existsSync(gwPath)) return [];
  const gwText = fs.readFileSync(gwPath, "utf-8");
  const match = gwText.match(/MEDIA_HUB_PREFIXES\s*(?::[^=]+)?=\s*\(([\s\S]*?)\)/);
  if (!match) return [];
  const prefixes: string[] = [];
  for (const m of match[1].matchAll(/["'](\/api[^"']*)["']/g)) {
    prefixes.push(m[1]);
  }
  return prefixes;
}

function loadBackendRoutes(fs: FsLike, path: PathLike, serverDir: string): Set<string> {
  const pyFiles = walkFiles(
    fs,
    path,
    serverDir,
    [".py"],
    new Set(["tests", "__pycache__", ".pytest_cache", ".ruff_cache"]),
  );
  const routeRe = /["'](\/api(?:\/[a-zA-Z0-9._\-{}:]+)+\/?)["']/g;
  const routerPrefixRe = /APIRouter\([^)]*prefix\s*=\s*["'](\/api(?:\/[a-zA-Z0-9_\-{}:]+)*)["']/g;
  const decoratorPathRe = /@router\.(?:get|post|put|patch|delete|api_route|websocket)\(\s*["'](\/[^"']*)["']/g;
  const routes = new Set<string>();
  for (const file of pyFiles) {
    const text = fs.readFileSync(file, "utf-8");
    for (const m of text.matchAll(routeRe)) {
      routes.add(m[1]);
    }
    const prefixes = Array.from(text.matchAll(routerPrefixRe)).map((m) => m[1].replace(/\/+$/, ""));
    if (prefixes.length === 1) {
      const base = prefixes[0];
      for (const dm of text.matchAll(decoratorPathRe)) {
        routes.add(`${base}${dm[1]}`);
      }
    }
  }
  // Register mounted video & cinema sub-routers that share parent APIRouter prefixes.
  const routesVideoDir = path.join(serverDir, "media_hub");
  for (const sibling of ["routes_video_sync.py", "video_enhancement_routes.py", "video_feed_routes.py"]) {
    const full = path.join(routesVideoDir, sibling);
    if (!fs.existsSync(full)) continue;
    const text = fs.readFileSync(full, "utf-8");
    for (const dm of text.matchAll(decoratorPathRe)) {
      routes.add(`/api/v1/video${dm[1]}`);
    }
  }
  const watchPartyPath = path.join(routesVideoDir, "cinema_watch_party.py");
  if (fs.existsSync(watchPartyPath)) {
    const text = fs.readFileSync(watchPartyPath, "utf-8");
    for (const dm of text.matchAll(decoratorPathRe)) {
      routes.add(`/api/v1/cinema${dm[1]}`);
    }
  }
  // Register mounted SwitchCraft sub-routers (included under /api/v1/switchcraft).
  const switchcraftDir = path.join(serverDir, "switchcraft");
  if (fs.existsSync(switchcraftDir)) {
    const crudCollectionRe = /_register_collection\(\s*["']([^"']+)["']/g;
    for (const file of walkFiles(fs, path, switchcraftDir, [".py"], new Set(["__pycache__"]))) {
      const text = fs.readFileSync(file, "utf-8");
      for (const dm of text.matchAll(decoratorPathRe)) {
        routes.add(`/api/v1/switchcraft${dm[1]}`);
      }
      for (const cm of text.matchAll(crudCollectionRe)) {
        routes.add(`/api/v1/switchcraft/${cm[1]}`);
      }
    }
  }
  // Register mounted NexScore sub-routers (discover, couch).
  const nexscoreDir = path.join(serverDir, "nexscore");
  for (const [subfile, base] of [
    ["discover.py", "/api/v1/nexscore/discover"],
    ["couch_routes.py", "/api/v1/nexscore/couch"],
  ] as const) {
    const full = path.join(nexscoreDir, subfile);
    if (!fs.existsSync(full)) continue;
    const text = fs.readFileSync(full, "utf-8");
    for (const dm of text.matchAll(decoratorPathRe)) {
      routes.add(`${base}${dm[1]}`);
    }
  }
  // Register centralized faserf-addon-sdk logging & issue-reporter routes when sibling repo-template exists.
  const addonSdkDir = path.resolve(serverDir, "../../repo-template/packages/faserf-addon-sdk/src/faserf_addon_sdk");
  const issueRouterPath = path.join(addonSdkDir, "issue_reporter_routers.py");
  if (fs.existsSync(issueRouterPath)) {
    const text = fs.readFileSync(issueRouterPath, "utf-8");
    for (const dm of text.matchAll(decoratorPathRe)) {
      routes.add(`/api/issue-reporter${dm[1]}`);
    }
  }
  routes.add("/api/logs/client");
  routes.add("/api/logs");
  // Registered dynamically by faserf_search_core.create_search_vector_routes
  routes.add("/api/v1/search/signals");
  routes.add("/api/v1/search/profile");
  return routes;
}

function collectFrontendApiPaths(
  fs: FsLike,
  path: PathLike,
  repoRoot: string,
  webSrc: string,
): Map<string, string[]> {
  const files = walkFiles(
    fs,
    path,
    webSrc,
    [".ts", ".tsx"],
    new Set(["__tests__", "node_modules"]),
  ).filter((f) => !f.endsWith(".test.ts") && !f.endsWith(".test.tsx") && !f.endsWith(".spec.ts"));

  const apiRe = /["'`](\/api\/[a-zA-Z0-9_\-/${}?&=.]+)["'`]/g;
  const collected = new Map<string, string[]>();
  for (const file of files) {
    const text = stripComments(fs.readFileSync(file, "utf-8"));
    const rel = path.relative(repoRoot, file);
    for (const m of text.matchAll(apiRe)) {
      const raw = m[1].split("?")[0];
      if (raw === "/api/scrum/tasks/${key}${path}") {
        for (const sub of text.matchAll(/postAction\(\s*["'](\/[a-zA-Z0-9_\-/]+)["']/g)) {
          const expanded = `/api/scrum/tasks/{param}${sub[1]}`;
          if (!collected.has(expanded)) collected.set(expanded, []);
          collected.get(expanded)!.push(rel);
        }
        continue;
      }
      const clean = raw;
      if (!collected.has(clean)) collected.set(clean, []);
      collected.get(clean)!.push(rel);
    }
  }
  return collected;
}

describe("frontend <-> server API route parity contract", () => {
  it("registers every static frontend /api/ endpoint prefix in gateway.py or server modules", async () => {
    const { fs, path, url } = await loadNodeBuiltins();
    const here = path.dirname(url.fileURLToPath(import.meta.url));
    const repoRoot = path.resolve(here, "../../..");
    const webSrc = path.join(repoRoot, "web", "src");
    const serverDir = path.join(repoRoot, "server");

    const mediaPrefixes = loadGatewayMediaPrefixes(fs, path, serverDir);
    const backendRoutes = loadBackendRoutes(fs, path, serverDir);
    const fePaths = collectFrontendApiPaths(fs, path, repoRoot, webSrc);

    const hasLegacyGateway = fs.existsSync(path.join(serverDir, "gateway.py"));
    if (hasLegacyGateway) {
      expect(mediaPrefixes.length).toBeGreaterThan(20);
    }
    expect(backendRoutes.size).toBeGreaterThan(100);
    expect(fePaths.size).toBeGreaterThan(30);

    const unmatched: Array<{ endpoint: string; files: string[] }> = [];
    for (const [endpoint, files] of fePaths.entries()) {
      if (RUNTIME_EXTERNAL_PREFIXES.some((prefix) => endpoint.startsWith(prefix))) continue;
      if (LEGACY_HERMES_FALLTHROUGH.has(endpoint)) continue;
      if (TV_COMPANION_DIRECT_ROUTES.has(endpoint)) continue;

      const normalized = endpoint.replace(/\$\{[^}]+\}/g, "{param}");
      const staticPrefix = normalized.split("{param}")[0].replace(/\/+$/, "");
      if (!staticPrefix || staticPrefix === "/api") continue;

      const exactMatch = Array.from(backendRoutes).some((be) => segmentsMatch(normalized, be));
      const prefixMatch = Array.from(backendRoutes).some(
        (be) => be === staticPrefix || be.startsWith(`${staticPrefix}/`),
      );
      const gatewayMatch = mediaPrefixes.some((gp) =>
        normalized.startsWith(gp.replace(/\/+$/, "")),
      );

      if (!exactMatch && !prefixMatch && !gatewayMatch) {
        unmatched.push({ endpoint, files: Array.from(new Set(files)).slice(0, 3) });
      }
    }

    expect(unmatched).toEqual([]);
  });
});
