import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const DEMO_DIR = path.dirname(fileURLToPath(import.meta.url));
const DIST_DIR = path.join(DEMO_DIR, "dist");

test("demo-data.json and demo-fixture.json are valid non-empty JSON with dynamic summaries", () => {
  for (const name of ["demo-data.json", "demo-fixture.json"]) {
    const raw = fs.readFileSync(path.join(DEMO_DIR, name), "utf-8");
    const parsed = JSON.parse(raw);
    assert.equal(typeof parsed, "object");
    assert.ok(parsed && Object.keys(parsed).length > 0, `${name} should not be empty`);
  }
  const data = JSON.parse(fs.readFileSync(path.join(DEMO_DIR, "demo-data.json"), "utf-8"));
  assert.equal(data.brand, "Cevlon");
  assert.ok(data.pluginSummary.total > 0);
  assert.equal(
    data.pluginSummary.total,
    data.pluginSummary.coreOs + data.pluginSummary.defaultOn + data.pluginSummary.optIn,
  );
  assert.ok(data.virtualAppSummary && data.virtualAppSummary.total >= 25);
  assert.equal(
    data.virtualAppSummary.total,
    data.virtualAppSummary.core + data.virtualAppSummary.hermes,
  );
  assert.ok(Array.isArray(data.virtualApps) && data.virtualApps.length >= 25);
  assert.ok(Array.isArray(data.wallpapers) && data.wallpapers.length > 0);
  const fixtures = JSON.parse(fs.readFileSync(path.join(DEMO_DIR, "demo-fixture.json"), "utf-8")).fixtures;
  assert.ok(fixtures["GET /api/smarthome/ecosystem"]);
  assert.ok(fixtures["GET /api/v1/cinema/continue-watching"]);
  assert.ok(fixtures["GET /api/v1/home"]);
  assert.ok(fixtures["GET /api/v1/video/feed"]);
});

test("build.mjs passes node --check syntax validation", () => {
  execFileSync(process.execPath, ["--check", path.join(DEMO_DIR, "build.mjs")], { stdio: "pipe" });
});

test("demo-site/dist mounts real React SPA directly with hidden demo bar", () => {
  if (!fs.existsSync(DIST_DIR)) return;
  assert.ok(fs.existsSync(path.join(DIST_DIR, "index.html")), "dist/index.html missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "faserf-demo-runtime.js")), "demo runtime missing");
  const html = fs.readFileSync(path.join(DIST_DIR, "index.html"), "utf-8");
  assert.match(html, /__FASERF_DEMO_CONFIG__/, "index missing injected demo config");
  assert.match(html, /"demoBarPosition":"hidden"/, "demo bar should be hidden by default");
  assert.ok(!fs.existsSync(path.join(DIST_DIR, "web-hub", "index.html")), "obsolete nested web-hub should not exist");
  const raw = fs.readFileSync(path.join(DEMO_DIR, "demo-data.json"), "utf-8") + fs.readFileSync(path.join(DEMO_DIR, "demo-fixture.json"), "utf-8");
  const refs = new Set([...raw.matchAll(/"\.\/(assets\/[^"]+)"/g)].map((m) => m[1]));
  for (const rel of refs) {
    assert.ok(fs.existsSync(path.join(DIST_DIR, rel)), `missing referenced demo asset in dist: ${rel}`);
  }
});
