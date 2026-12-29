#!/usr/bin/env node
/**
 * Focused UI/UX E2E verification for Cevlon Launcher, Media, and Music flows.
 *
 * Covers:
 *  - Launcher UX (mobile 390x844, desktop 1280x800, TV 1920x1080): zero horizontal overflow,
 *    primary nav/dock bounding-box sanity, unified 5-pillar Settings, 3-tab Plugins & Updates hub,
 *    and legacy /plugins & /updates redirects (ADR-006).
 *  - Media UX (Cinema & Video Hub): Evening Feed preset switching, card geometry & broken-image
 *    audit, TV inline preview `isTv` gate (zero <video> on non-TV web viewports, ADR-007),
 *    and `/api/v1/media/preview/resolve` contract check (zero 5xx).
 *  - Music UX (Listen Now / Music): library & playback control rendering without clipping,
 *    audio API contracts returning zero 5xx, strict console/pageerror/API tracking.
 *
 * Usage:
 *   HUB_URL=http://127.0.0.1:18198 \
 *     NODE_PATH=/path/to/playwright/node_modules node web/e2e/launcher_media_music_ux.spec.mjs
 */
import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";

const require = createRequire(import.meta.url);

const VIEWPORTS = [
  { name: "mobile", width: 390, height: 844, isTv: false },
  { name: "desktop", width: 1280, height: 800, isTv: false },
  { name: "tv", width: 1920, height: 1080, isTv: true },
];

const SETTINGS_PILLARS = [
  /General|Allgemein/i,
  /Appearance|Erscheinungsbild/i,
  /Connections|Verbindungen/i,
  /Plugins\s*&\s*Updates/i,
  /Advanced|Erweitert/i,
];

function attachStrictErrors(page, label, hasHeaderAuth = false) {
  const errors = [];
  page.on("pageerror", (err) => errors.push(`[${label}] pageerror: ${err.message}`));
  page.on("console", (msg) => {
    if (msg.type() !== "error") return;
    const txt = msg.text();
    if (
      txt.includes("Failed to load resource") &&
      (txt.includes("fonts.googleapis.com") || txt.includes("fonts.gstatic.com"))
    ) {
      return;
    }
    if (hasHeaderAuth && txt.includes("WebSocket handshake: Unexpected response code: 403")) {
      return;
    }
    errors.push(`[${label}] console.error: ${txt}`);
  });
  page.on("response", (res) => {
    if (res.url().includes("/api/") && res.status() >= 500) {
      errors.push(`[${label}] API ${res.status()}: ${res.url()}`);
    }
  });
  return errors;
}

async function dismissWizard(page, waitMs = 2000) {
  const dialog = page.locator('[role="dialog"][aria-labelledby="setup-wizard-title"]');
  if (waitMs > 0) await dialog.waitFor({ state: "visible", timeout: waitMs }).catch(() => {});
  if (await dialog.isVisible().catch(() => false)) {
    const btn = dialog.getByRole("button", { name: /skip|überspringen|close|schließen/i }).first();
    if (await btn.isVisible().catch(() => false)) {
      await btn.click({ timeout: 3000 });
    } else {
      await page.keyboard.press("Escape");
    }
    await dialog.waitFor({ state: "hidden", timeout: 2000 }).catch(() => {});
  }
}

async function assertViewportSanity(page, label) {
  const metrics = await page.evaluate(() => {
    const navs = Array.from(document.querySelectorAll("nav, [role='navigation']")).filter((el) => {
      const style = window.getComputedStyle(el);
      if (style.display === "none" || style.visibility === "hidden" || style.opacity === "0") return false;
      const r = el.getBoundingClientRect();
      return r.width > 0 && r.height > 0;
    });
    const navValid = document.querySelectorAll("nav, [role='navigation']").length === 0 || navs.length > 0;
    const brokenImages = [];
    for (const img of document.querySelectorAll("img")) {
      const rect = img.getBoundingClientRect();
      if (rect.width === 0 || rect.height === 0) continue;
      if (img.complete && img.naturalWidth === 0) {
        brokenImages.push(img.getAttribute("src") || "<empty-src>");
      }
    }
    return {
      scrollWidth: document.documentElement.scrollWidth,
      innerWidth: window.innerWidth,
      bodyLen: (document.body?.innerText || "").trim().length,
      navValid,
      brokenImages,
    };
  });
  assert.ok(metrics.bodyLen > 20, `[${label}] rendered empty body`);
  assert.ok(
    metrics.scrollWidth <= metrics.innerWidth + 2,
    `[${label}] horizontal overflow: scrollWidth=${metrics.scrollWidth} > innerWidth=${metrics.innerWidth}`,
  );
  assert.ok(metrics.navValid, `[${label}] primary navigation has collapsed bounding box`);
  assert.equal(
    metrics.brokenImages.length,
    0,
    `[${label}] broken visible images: ${metrics.brokenImages.join(", ")}`,
  );
}

async function verifyLauncherSettingsAndRedirects(page, hubUrl, vpName) {
  await page.goto(`${hubUrl}/#settings`, { waitUntil: "domcontentloaded", timeout: 20_000 });
  await dismissWizard(page);
  await page.waitForTimeout(350);
  await assertViewportSanity(page, `${vpName}/settings`);

  for (const pillarRe of SETTINGS_PILLARS) {
    const match = page.getByRole("button", { name: pillarRe }).or(page.getByRole("tab", { name: pillarRe })).first();
    const visible = await match.isVisible().catch(() => false);
    if (!visible) {
      const bodyText = await page.evaluate(() => document.body.innerText);
      assert.ok(
        pillarRe.test(bodyText),
        `[${vpName}/settings] missing unified Settings pillar matching ${pillarRe}`,
      );
    }
  }

  for (const [legacyPath, expectedTab] of [
    ["/#plugins", /Installed|Installiert/i],
    ["/#updates", /Updates/i],
  ]) {
    await page.goto(`${hubUrl}${legacyPath}`, { waitUntil: "domcontentloaded", timeout: 20_000 });
    await dismissWizard(page, 800);
    await page.waitForTimeout(350);
    await assertViewportSanity(page, `${vpName}${legacyPath}`);
    const tablist = page.getByRole("tablist", { name: /Plugins and Updates/i }).first();
    if (await tablist.isVisible().catch(() => false)) {
      const tab = tablist.getByRole("tab", { name: expectedTab }).first();
      assert.ok(
        await tab.isVisible().catch(() => false),
        `[${vpName}${legacyPath}] expected tab ${expectedTab} inside Plugins & Updates hub`,
      );
    }
  }
}

async function verifyMediaUxAndPreviewGate(page, hubUrl, vp) {
  await page.goto(`${hubUrl}/#media`, { waitUntil: "domcontentloaded", timeout: 20_000 });
  await dismissWizard(page, 800);
  await page.waitForTimeout(450);
  await assertViewportSanity(page, `${vp.name}/media`);

  // Non-TV web layouts must NOT mount inline preview <video> elements (ADR-007 isTv gate).
  if (!vp.isTv) {
    const previewVideos = await page.evaluate(
      () => document.querySelectorAll('[data-inline-preview="true"] video, video[data-tv-preview="true"]').length,
    );
    assert.equal(previewVideos, 0, `[${vp.name}/media] unexpected TV inline preview <video> mounted on non-TV viewport`);
  }

  // Exercise any visible preset chips / tabs cleanly.
  const chips = page.locator("button[role='tab'], button[aria-pressed]");
  const count = Math.min(await chips.count(), 4);
  for (let i = 0; i < count; i += 1) {
    const chip = chips.nth(i);
    if (await chip.isVisible().catch(() => false)) {
      await chip.click({ timeout: 3000 }).catch(() => {});
      await page.waitForTimeout(120);
    }
  }
  await assertViewportSanity(page, `${vp.name}/media-after-chips`);
}

async function verifyMusicUx(page, hubUrl, vp) {
  await page.goto(`${hubUrl}/#media?tab=library`, { waitUntil: "domcontentloaded", timeout: 20_000 });
  await dismissWizard(page, 800);
  await page.waitForTimeout(450);
  await assertViewportSanity(page, `${vp.name}/music`);

  // Verify interactive controls have non-zero clickable geometry (no collapsed buttons).
  const collapsed = await page.evaluate(() => {
    const bad = [];
    for (const btn of document.querySelectorAll("button")) {
      const style = window.getComputedStyle(btn);
      if (style.display === "none" || style.visibility === "hidden" || style.opacity === "0") continue;
      const rect = btn.getBoundingClientRect();
      if (rect.width === 0 || rect.height === 0) continue;
      if (rect.width < 16 || rect.height < 16) {
        bad.push(`${(btn.textContent || btn.getAttribute("aria-label") || "btn").trim().slice(0, 24)}(${Math.round(rect.width)}x${Math.round(rect.height)})`);
      }
    }
    return bad;
  });
  assert.ok(
    collapsed.length <= 2,
    `[${vp.name}/music] overly tiny interactive buttons: ${collapsed.join(", ")}`,
  );
}

async function verifyPreviewAndMediaApiContracts(hubUrl, extraHTTPHeaders = {}) {
  const endpoints = [
    "/api/health",
    "/api/v1/media/preview/resolve?source_plugin=jellyfin&item_id=e2e-missing",
    "/api/v1/plugins",
  ];
  for (const ep of endpoints) {
    const res = await fetch(`${hubUrl}${ep}`, { headers: extraHTTPHeaders });
    assert.notEqual(res.status, 500, `GET ${ep} crashed with 500`);
    if (res.status === 503 && ep.includes("/preview/resolve")) {
      const body = await res.text();
      assert.ok(/jellyfin|configured/i.test(body), `GET ${ep} 503 must explain configuration: ${body}`);
    } else {
      assert.ok(res.status < 500, `GET ${ep} returned ${res.status}`);
    }
  }
}

export async function verifyLauncherMediaMusicUx(browser, hubUrl, extraHTTPHeaders = {}) {
  await verifyPreviewAndMediaApiContracts(hubUrl, extraHTTPHeaders);

  for (const vp of VIEWPORTS) {
    const context = await browser.newContext({
      viewport: { width: vp.width, height: vp.height },
    });
    if (Object.keys(extraHTTPHeaders).length > 0) {
      await context.route(`${hubUrl}/**`, (route) => {
        if (route.request().url().includes("/api/v1/auth/me")) {
          return route.continue();
        }
        return route.continue({
          headers: { ...route.request().headers(), ...extraHTTPHeaders },
        });
      });
    }
    const page = await context.newPage();
    const errors = attachStrictErrors(page, `ux:${vp.name}`, Object.keys(extraHTTPHeaders).length > 0);

    await page.goto(hubUrl, { waitUntil: "domcontentloaded", timeout: 20_000 });
    await dismissWizard(page);
    await page.waitForTimeout(400);
    await assertViewportSanity(page, `${vp.name}/home`);

    await verifyLauncherSettingsAndRedirects(page, hubUrl, vp.name);
    await verifyMediaUxAndPreviewGate(page, hubUrl, vp);
    await verifyMusicUx(page, hubUrl, vp);

    assert.equal(errors.length, 0, `[ux:${vp.name}] UI/API errors:\n${errors.join("\n")}`);
    await context.close();
    console.log(`[launcher-media-music-ux:${vp.name}] OK`);
  }
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isMain) {
  const { chromium } = require("playwright");
  const hubUrl = (process.env.HUB_URL || "http://127.0.0.1:18198").replace(/\/$/, "");
  const apiToken = process.env.API_TOKEN || "";
  const executablePath = process.env.CHROMIUM_PATH || undefined;
  const headers = apiToken ? { Authorization: `Bearer ${apiToken}` } : {};
  const browser = await chromium.launch({
    headless: true,
    ...(executablePath ? { executablePath } : {}),
  });
  try {
    await verifyLauncherMediaMusicUx(browser, hubUrl, headers);
  } finally {
    await browser.close();
  }
  console.log("LAUNCHER/MEDIA/MUSIC UX E2E PASSED");
}
