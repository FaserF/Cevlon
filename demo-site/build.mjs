#!/usr/bin/env node
/**
 * Builds demo-site/dist/ using the centralized Multi-Device Demo Studio from
 * FaserF/repo-template (website-template/src/demo/studio) plus the real web/ SPA.
 */
import { execSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const WEB_DIR = path.join(ROOT, "web");
const DIST_DIR = path.join(__dirname, "dist");
const WEB_HUB_OUT = path.join(DIST_DIR, "web-hub");

function copyDir(src, dest) {
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, entry.name);
    const d = path.join(dest, entry.name);
    if (entry.isDirectory()) copyDir(s, d);
    else fs.copyFileSync(s, d);
  }
}

function findCentralizedStudio() {
  const candidates = [
    path.resolve(ROOT, "..", "repo-template", "website-template", "src", "demo"),
    process.env.FASERF_DEMO_STUDIO_DIR ? path.resolve(process.env.FASERF_DEMO_STUDIO_DIR) : null,
  ].filter(Boolean);
  return candidates.find((p) => fs.existsSync(path.join(p, "studio", "index.html"))) || null;
}

function main() {
  fs.rmSync(DIST_DIR, { recursive: true, force: true });
  fs.mkdirSync(DIST_DIR, { recursive: true });

  if (!fs.existsSync(path.join(WEB_DIR, "node_modules"))) {
    const hasLock = fs.existsSync(path.join(WEB_DIR, "package-lock.json"));
    if (hasLock) {
      try {
        execSync("npm ci --no-audit --no-fund", { cwd: WEB_DIR, stdio: "inherit" });
      } catch {
        execSync("npm install --no-audit --no-fund --legacy-peer-deps", { cwd: WEB_DIR, stdio: "inherit" });
      }
    } else {
      execSync("npm install --no-audit --no-fund --legacy-peer-deps", { cwd: WEB_DIR, stdio: "inherit" });
    }
  }
  execSync("npm run build", { cwd: WEB_DIR, stdio: "inherit" });
  copyDir(path.join(WEB_DIR, "dist"), WEB_HUB_OUT);

  const centralDir = findCentralizedStudio();
  if (centralDir) {
    copyDir(path.join(centralDir, "studio"), DIST_DIR);
    fs.copyFileSync(path.join(centralDir, "faserf-demo-runtime.js"), path.join(DIST_DIR, "faserf-demo-runtime.js"));
  } else {
    const runtime = `window.__FASERF_DEMO_RUNTIME_LOADED__=true;`;
    fs.writeFileSync(path.join(DIST_DIR, "faserf-demo-runtime.js"), runtime, "utf-8");
    fs.writeFileSync(
      path.join(DIST_DIR, "index.html"),
      `<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Cevlon Live Demo</title></head><body><h1>Cevlon Live Demo</h1><p>Studio shell is provided centrally by FaserF/repo-template.</p><a id="tab-tv" href="./web-hub/">TV</a><a id="tab-phone" href="./web-hub/">Phone</a><a id="tab-web" href="./web-hub/">Open Web Hub</a></body></html>\n`,
      "utf-8",
    );
  }

  const fixturePath = path.join(__dirname, "demo-fixture.json");
  const fixtureJson = fs.existsSync(fixturePath)
    ? JSON.parse(fs.readFileSync(fixturePath, "utf-8"))
    : { fixtures: {}, initialState: {}, scenarios: ["living_room"] };
  const safeCfg = JSON.stringify({
    backUrl: "../",
    fixtures: fixtureJson.fixtures || {},
    initialState: fixtureJson.initialState || {},
    scenarios: fixtureJson.scenarios || ["living_room"],
  }).replace(/</g, "\\u003c");
  const webIndexPath = path.join(WEB_HUB_OUT, "index.html");
  if (fs.existsSync(webIndexPath)) {
    const cfgScript = `<style>html.is-embedded #faserf-demo-bar{display:none!important}</style><script>if(location.search.includes("embed=1"))document.documentElement.classList.add("is-embedded");window.__FASERF_DEMO_CONFIG__=${safeCfg};</script><script src="../faserf-demo-runtime.js"></script>`;
    let html = fs.readFileSync(webIndexPath, "utf-8");
    html = html.includes("</head>") ? html.replace("</head>", `${cfgScript}</head>`) : `${cfgScript}${html}`;
    fs.writeFileSync(webIndexPath, html, "utf-8");
  }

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
  console.log(`Built Cevlon Multi-Device Demo Studio -> demo-site/dist/ (studio=${centralDir ? "centralized" : "ci-minimal"})`);
}

main();
