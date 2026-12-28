import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const DEMO_DIR = path.dirname(fileURLToPath(import.meta.url));
const DIST_DIR = path.join(DEMO_DIR, "dist");

test("demo-data.json and demo-fixture.json are valid non-empty JSON with pluginSummary", () => {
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
  assert.ok(Array.isArray(data.virtualApps) && data.virtualApps.length > 0);
  assert.ok(Array.isArray(data.wallpapers) && data.wallpapers.length > 0);
});

test("build.mjs passes node --check syntax validation", () => {
  execFileSync(process.execPath, ["--check", path.join(DEMO_DIR, "build.mjs")], { stdio: "pipe" });
});

test("demo-site/dist contains studio shell, web-hub SPA, and demo runtime", () => {
  if (!fs.existsSync(DIST_DIR)) return;
  assert.ok(fs.existsSync(path.join(DIST_DIR, "index.html")), "dist/index.html missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "faserf-demo-runtime.js")), "demo runtime missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "web-hub", "index.html")), "web-hub/index.html missing");
  const webHtml = fs.readFileSync(path.join(DIST_DIR, "web-hub", "index.html"), "utf-8");
  assert.match(webHtml, /__FASERF_DEMO_CONFIG__/, "web-hub index missing injected demo config");
});
