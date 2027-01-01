#!/usr/bin/env node
/**
 * Builds demo-site/dist/ directly from the real React 19 web/ SPA
 * (zero fake JS simulators, zero iframe wrapper) plus synthetic artwork & wallpapers.
 */
import { execSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const WEB_DIR = path.join(ROOT, "web");
const DIST_DIR = path.join(__dirname, "dist");

function copyDir(src, dest) {
  if (!fs.existsSync(src)) return;
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, entry.name);
    const d = path.join(dest, entry.name);
    if (entry.isDirectory()) copyDir(s, d);
    else fs.copyFileSync(s, d);
  }
}

function findDemoRuntime() {
  const candidates = [
    path.resolve(ROOT, "..", "repo-template", "website-template", "src", "demo", "faserf-demo-runtime.js"),
    path.resolve(ROOT, "..", "template-repo", "website-template", "src", "demo", "faserf-demo-runtime.js"),
    process.env.FASERF_DEMO_RUNTIME_FILE ? path.resolve(process.env.FASERF_DEMO_RUNTIME_FILE) : null,
  ].filter(Boolean);
  return candidates.find((p) => fs.existsSync(p)) || null;
}

function main() {
  fs.rmSync(DIST_DIR, { recursive: true, force: true });
  fs.mkdirSync(DIST_DIR, { recursive: true });

  if (!fs.existsSync(path.join(WEB_DIR, "node_modules"))) {
    const hasLock = fs.existsSync(path.join(WEB_DIR, "package-lock.json"));
    execSync(hasLock ? "npm ci --no-audit --no-fund" : "npm install --no-audit --no-fund", {
      cwd: WEB_DIR,
      stdio: "inherit",
    });
  }
  execSync("npm run build", { cwd: WEB_DIR, stdio: "inherit" });
  copyDir(path.join(WEB_DIR, "dist"), DIST_DIR);

  const assetsSrc = path.join(__dirname, "assets");
  if (fs.existsSync(assetsSrc)) copyDir(assetsSrc, path.join(DIST_DIR, "assets"));

  const runtimeSrc = findDemoRuntime();
  if (runtimeSrc) {
    fs.copyFileSync(runtimeSrc, path.join(DIST_DIR, "faserf-demo-runtime.js"));
  } else {
    fs.writeFileSync(
      path.join(DIST_DIR, "faserf-demo-runtime.js"),
      `window.__FASERF_DEMO_RUNTIME_LOADED__=true;`,
      "utf-8",
    );
  }

  const fixturePath = path.join(__dirname, "demo-fixture.json");
  const fixtureJson = fs.existsSync(fixturePath)
    ? JSON.parse(fs.readFileSync(fixturePath, "utf-8"))
    : { fixtures: {}, initialState: {}, scenarios: ["living_room"] };
  const safeCfg = JSON.stringify({
    backUrl: "../",
    demoBarPosition: "hidden",
    fixtures: fixtureJson.fixtures || {},
    initialState: fixtureJson.initialState || {},
    scenarios: fixtureJson.scenarios || ["living_room"],
  }).replace(/</g, "\\u003c");

  const indexPath = path.join(DIST_DIR, "index.html");
  const cfgScript = `<style>#faserf-demo-bar{display:none!important}</style><script>window.__FASERF_DEMO_CONFIG__=${safeCfg};</script><script src="./faserf-demo-runtime.js"></script>`;
  let html = fs.readFileSync(indexPath, "utf-8");
  html = html.includes("</head>") ? html.replace("</head>", () => `${cfgScript}</head>`) : `${cfgScript}${html}`;
  fs.writeFileSync(indexPath, html, "utf-8");

  const dataSrc = path.join(__dirname, "demo-data.json");
  if (fs.existsSync(dataSrc)) fs.copyFileSync(dataSrc, path.join(DIST_DIR, "demo-data.json"));
  const primaryLogo = path.join(ROOT, "assets", "logo.png");
  const fallbackLogo = path.join(ROOT, "docs", "assets", "logo.png");
  const logoSrc = fs.existsSync(primaryLogo) ? primaryLogo : fallbackLogo;
  if (fs.existsSync(logoSrc)) {
    const dest = path.join(DIST_DIR, "assets", "logo.png");
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    fs.copyFileSync(logoSrc, dest);
  }
  console.log(`Built Cevlon real-SPA Live Demo -> demo-site/dist/ (runtime=${runtimeSrc ? "centralized" : "ci-minimal"})`);
}

main();
