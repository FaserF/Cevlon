#!/usr/bin/env node
/**
 * Live Playwright dynamic all-buttons audit across Desktop, Mobile/PWA, and TV viewports.
 * Uses FaserF/repo-template ui_e2e_crawler.mjs when checked out at .faserf-template/.
 *
 * Usage:
 *   HUB_URL=http://127.0.0.1:18198 NODE_PATH="$(pwd)/node_modules" node web/e2e/all_buttons_audit.spec.mjs
 */
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";

const require = createRequire(import.meta.url);
const { chromium } = require("playwright");

const HUB_URL = (process.env.HUB_URL || "http://127.0.0.1:18198").replace(/\/+$/, "");
const API_TOKEN = process.env.API_TOKEN || "";
const ALLOWLIST_PATH = path.resolve(process.cwd(), "e2e/crawl_allowlist.json");

function loadAllowlistLabels() {
  try {
    const raw = JSON.parse(fs.readFileSync(ALLOWLIST_PATH, "utf-8"));
    return Array.isArray(raw.exact_labels) ? raw.exact_labels : [];
  } catch {
    return ["OK", "Version", "Build"];
  }
}

async function runFallbackAudit(page, routeLabel, errs, allowlistLabels) {
  const allowSet = new Set(allowlistLabels.map((s) => s.toLowerCase()));
  const dangerousRe = /\b(logout|log out|sign out|delete|remove|reset|purge|uninstall|factory|wipe)\b/i;
  const deadline = Date.now() + 25_000;
  const targets = await page.evaluate(() => {
    const out = [];
    const seen = new Set();
    for (const el of document.querySelectorAll('button, [role="button"], [role="tab"], [role="switch"]')) {
      if (el.closest('dialog:not([open])')) continue;
      const r = el.getBoundingClientRect();
      if (r.width < 4 || r.height < 4) continue;
      if (el.disabled || el.getAttribute("aria-disabled") === "true") continue;
      if (
        el.getAttribute("aria-current") === "page" ||
        el.getAttribute("aria-pressed") === "true" ||
        el.getAttribute("aria-selected") === "true"
      ) continue;
      const label = (el.getAttribute("aria-label") || el.getAttribute("title") || el.textContent || "")
        .trim().replace(/\s+/g, " ").slice(0, 64);
      const key = `${label}#${el.getAttribute("role") || el.tagName}`;
      if (!label || seen.has(key)) continue;
      seen.add(key);
      el.setAttribute("data-cevlon-btn-idx", String(out.length));
      out.push({ idx: out.length, label });
    }
    return out;
  });

  let tested = 0;
  for (const t of targets.slice(0, 12)) {
    if (Date.now() > deadline) break;
    if (allowSet.has(t.label.toLowerCase()) || dangerousRe.test(t.label)) continue;
    const before = await page.evaluate(() => ({
      url: location.href,
      len: document.body ? document.body.innerHTML.length : 0,
      aria: [...document.querySelectorAll("[aria-expanded],[aria-selected],[aria-checked],[aria-pressed]")]
        .map((e) => `${e.getAttribute("aria-expanded")}:${e.getAttribute("aria-selected")}:${e.getAttribute("aria-checked")}:${e.getAttribute("aria-pressed")}`)
        .join("|"),
    }));
    const loc = page.locator(`[data-cevlon-btn-idx="${t.idx}"]`).first();
    const box = await loc.boundingBox({ timeout: 2000 }).catch(() => null);
    if (!box) continue;
    let clickErr = null;
    await loc.click({ timeout: 2000 }).catch((e) => {
      clickErr = e;
    });
    if (clickErr) {
      errs.push(`[${routeLabel}] [CLICK_FAILED] button="${t.label}": ${clickErr.message.split("\n")[0]}`);
      continue;
    }
    await page.waitForTimeout(150);
    const after = await page.evaluate(() => ({
      url: location.href,
      len: document.body ? document.body.innerHTML.length : 0,
      aria: [...document.querySelectorAll("[aria-expanded],[aria-selected],[aria-checked],[aria-pressed]")]
        .map((e) => `${e.getAttribute("aria-expanded")}:${e.getAttribute("aria-selected")}:${e.getAttribute("aria-checked")}:${e.getAttribute("aria-pressed")}`)
        .join("|"),
    }));
    tested += 1;
    if (before.url === after.url && before.len === after.len && before.aria === after.aria) {
      errs.push(`[${routeLabel}] [NO_OP] button="${t.label}" produced no observable delta`);
    }
    if (before.url !== after.url) {
      await page.goBack({ waitUntil: "domcontentloaded", timeout: 5000 }).catch(() => {});
      await page.waitForTimeout(120);
    } else {
      await page.keyboard.press("Escape").catch(() => {});
      await page.waitForTimeout(80);
    }
  }
  return tested;
}

async function main() {
  const allowlistLabels = loadAllowlistLabels();
  const templateCrawler = path.resolve(process.cwd(), ".faserf-template/scripts/ui_e2e_crawler.mjs");
  let auditRouteButtons = null;
  if (fs.existsSync(templateCrawler)) {
    const mod = await import(pathToFileURL(templateCrawler).href);
    if (typeof mod.auditRouteButtons === "function") auditRouteButtons = mod.auditRouteButtons;
  }

  const executablePath = process.env.CHROMIUM_PATH || undefined;
  const browser = await chromium.launch({
    headless: true,
    ...(executablePath ? { executablePath } : {}),
  });
  const errs = [];
  const viewports = [
    { name: "desktop-pwa", width: 1440, height: 900, hash: "#/" },
    { name: "mobile-pwa", width: 390, height: 844, hash: "#/" },
    { name: "tv-1080p", width: 1920, height: 1080, hash: "#/home", tvMode: true },
  ];

  try {
    for (const vp of viewports) {
      const ctx = await browser.newContext({ viewport: { width: vp.width, height: vp.height }, colorScheme: "dark" });
      if (API_TOKEN) {
        // Only attach Authorization on non-auth-probe HTTP requests because Playwright route()
        // cannot attach headers to browser WebSocket upgrades (/api/ws/playback -> 403).
        await ctx.route(`${HUB_URL}/**`, (route) => {
          if (route.request().url().includes("/api/v1/auth/me")) {
            return route.continue();
          }
          return route.continue({
            headers: { ...route.request().headers(), Authorization: `Bearer ${API_TOKEN}` },
          });
        });
      }
      await ctx.addInitScript((isTv) => {
        try {
          window.localStorage.setItem("cevlon.setupDone", "1");
          if (isTv) window.localStorage.setItem("cevlon_ui_mode", "tv");
        } catch {
          // ignore
        }
      }, Boolean(vp.tvMode));
      const page = await ctx.newPage();
      page.on("pageerror", (e) => errs.push(`[${vp.name} pageerror] ${e.message}`));
      page.on("console", (msg) => {
        if (msg.type() !== "error") return;
        const txt = msg.text();
        if (/favicon|fonts\.g/i.test(txt)) return;
        if (API_TOKEN && txt.includes("WebSocket handshake: Unexpected response code: 403")) return;
        errs.push(`[${vp.name} console.error] ${txt}`);
      });
      await page.goto(`${HUB_URL}/${vp.hash}`, { waitUntil: "domcontentloaded", timeout: 25000 });
      await page.waitForTimeout(800);
      // Dismiss first-boot Setup Wizard modal if it blocks underlying controls.
      const wizardDialog = page.locator('[role="dialog"][aria-labelledby="setup-wizard-title"]');
      await wizardDialog.waitFor({ state: "visible", timeout: 2500 }).catch(() => {});
      if (await wizardDialog.isVisible().catch(() => false)) {
        const dismissBtn = wizardDialog.getByRole("button", { name: /skip|überspringen|close|schließen/i }).first();
        if (await dismissBtn.isVisible().catch(() => false)) {
          await dismissBtn.click({ timeout: 3000 });
        } else {
          await page.keyboard.press("Escape");
        }
        await wizardDialog.waitFor({ state: "hidden", timeout: 2000 }).catch(() => {});
        await page.waitForTimeout(150);
      }
      // Exclude already-active aria-pressed="true" toggle buttons (e.g. current UI surface mode)
      // because auditRouteButtons skips aria-current="page" but not aria-pressed="true".
      const activePressedLabels = await page.evaluate(() => {
        const labels = [];
        for (const el of document.querySelectorAll('button[aria-pressed="true"], [role="button"][aria-pressed="true"]')) {
          const r = el.getBoundingClientRect();
          if (r.width < 4 || r.height < 4) continue;
          const label = (el.getAttribute("aria-label") || el.getAttribute("title") || el.textContent || "")
            .trim().replace(/\s+/g, " ").slice(0, 64);
          if (label) labels.push(label);
        }
        return labels;
      });
      const vpAllowlist = [...new Set([...allowlistLabels, ...activePressedLabels])];
      const tested = auditRouteButtons
        ? await auditRouteButtons({ page, routeLabel: vp.name, errs, allowlistLabels: vpAllowlist, maxButtons: 20, strictNoOp: true })
        : await runFallbackAudit(page, vp.name, errs, vpAllowlist);
      console.log(`[all-buttons-audit] viewport=${vp.name} tested=${tested} errs=${errs.length}`);
      await ctx.close();
    }
  } finally {
    await browser.close();
  }

  assert.equal(errs.length, 0, `Dynamic all-buttons audit failed:\n${errs.join("\n")}`);
  console.log("[all-buttons-audit] PASS");
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
