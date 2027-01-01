import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const DEMO_DIR = path.dirname(fileURLToPath(import.meta.url));
const DIST_DIR = path.join(DEMO_DIR, "dist");

test("installer-site dist contains required files", () => {
  assert.ok(fs.existsSync(path.join(DIST_DIR, "index.html")), "dist/index.html missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "manifest.webmanifest")), "manifest.webmanifest missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "sw.js")), "sw.js missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "install-linux.sh")), "install-linux.sh missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "macos-opencore-dualboot.sh")), "macos-opencore-dualboot.sh missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "rpi-imager-os-list.json")), "rpi-imager-os-list.json missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "installer.css")), "installer.css missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "installer.js")), "installer.js missing");
});

test("manifest.webmanifest is valid JSON", () => {
  const raw = fs.readFileSync(path.join(DIST_DIR, "manifest.webmanifest"), "utf-8");
  const parsed = JSON.parse(raw);
  assert.strictEqual(typeof parsed, "object");
  assert.ok(parsed.name);
  assert.ok(parsed.short_name);
  assert.ok(parsed.start_url);
  assert.ok(parsed.display);
  assert.ok(parsed.theme_color);
});

test("sw.js contains service worker code", () => {
  const swContent = fs.readFileSync(path.join(DIST_DIR, "sw.js"), "utf-8");
  assert.ok(swContent.includes("CACHE_NAME"));
  assert.ok(swContent.includes("fetch"));
});

test("rpi-imager-os-list.json is valid JSON", () => {
  const raw = fs.readFileSync(path.join(DIST_DIR, "rpi-imager-os-list.json"), "utf-8");
  const parsed = JSON.parse(raw);
  assert.strictEqual(typeof parsed, "object");
  assert.ok(Array.isArray(parsed.os_list) && parsed.os_list.length > 0);
  assert.ok(parsed.os_list[0].name.includes("Cevlon"));
});

test("install-linux.sh is executable", () => {
  const stat = fs.statSync(path.join(DIST_DIR, "install-linux.sh"));
  assert.ok(stat.mode & 0o111, "install-linux.sh should be executable");
});

test("macos-opencore-dualboot.sh is executable", () => {
  const stat = fs.statSync(path.join(DIST_DIR, "macos-opencore-dualboot.sh"));
  assert.ok(stat.mode & 0o111, "macos-opencore-dualboot.sh should be executable");
});

test("installer.css is valid CSS syntax and keeps toast above mobile dock", () => {
  const cssContent = fs.readFileSync(path.join(DIST_DIR, "installer.css"), "utf-8");
  assert.ok(cssContent.length > 0, "installer.css should not be empty");
  const openBraces = (cssContent.match(/\{/g) || []).length;
  const closeBraces = (cssContent.match(/\}/g) || []).length;
  assert.strictEqual(openBraces, closeBraces, "CSS braces should be balanced");
  assert.match(cssContent, /bottom:\s*5\.5rem/, "mobile toast offset should clear bottom dock");
});

test("installer.js uses case-sensitive /Cevlon/ URL and valid syntax", () => {
  const full = path.join(DEMO_DIR, "installer.js");
  assert.ok(fs.existsSync(full), "installer.js should exist in demo dir");
  const src = fs.readFileSync(full, "utf-8");
  assert.ok(!src.includes("faserf.github.io/cevlon/"), "must use case-sensitive /Cevlon/ GitHub Pages path");
  assert.ok(!src.includes("cevlon-x86_64.img.zst"), "must not hardcode unversioned 404 .img.zst URL");
  const enMatch = src.match(/\ben:\s*\{([\s\S]*?)\n  \},/);
  const deMatch = src.match(/\bde:\s*\{([\s\S]*?)\n  \},/);
  assert.ok(enMatch && deMatch, "installer.js should define en and de I18N blocks");
  for (const key of [
    "cardImacTitle", "cardImacDesc", "cardPcTitle", "cardPcDesc",
    "cardDebianTitle", "cardDebianDesc", "cardHaTitle", "cardHaDesc",
    "footerTagline", "footerRepo", "footerDesignSystem", "footerAiNotice",
    "navAria", "dockAria", "langMenuAria", "langLabelPrefix",
  ]) {
    assert.match(enMatch[1], new RegExp(`\\b${key}:`), `en block missing i18n key ${key}`);
    assert.match(deMatch[1], new RegExp(`\\b${key}:`), `de block missing i18n key ${key}`);
  }
  execFileSync(process.execPath, ["--check", full], { stdio: "pipe" });
});

test("installer.css anchors language menu popover with inset auto", () => {
  const cssContent = fs.readFileSync(path.join(DIST_DIR, "installer.css"), "utf-8");
  assert.match(cssContent, /\.faserf-lang-menu\s*\{[^}]*inset:\s*auto/s, "lang menu popover should override UA inset centering");
});