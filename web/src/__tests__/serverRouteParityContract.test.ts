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

const RUNTIME_EXTERNAL_PREFIXES = ["/api/hassio_ingress/"];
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
  const routeRe = /["'](\/api(?:\/[a-zA-Z0-9_\-{}:]+)+\/?)["']/g;
  const routes = new Set<string>();
  for (const file of pyFiles) {
    const text = fs.readFileSync(file, "utf-8");
    for (const m of text.matchAll(routeRe)) {
      routes.add(m[1]);
    }
  }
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
      const clean = m[1].split("?")[0];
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
