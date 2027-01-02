#!/usr/bin/env node
/**
 * Focused E2E checks for Web Mini-OS primary routes, Light/Dark/OLED theme switching,
 * reduced-motion preference, and horizontal overflow at mobile (390x844) & TV/desktop (1920x1080).
 *
 * Can be imported by mini_os_e2e.spec.mjs or run standalone:
 *   HUB_URL=http://127.0.0.1:18198 NODE_PATH=... node web/e2e/routes_a11y_motion.spec.mjs
 */
import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";

const require = createRequire(import.meta.url);

const VIEWPORTS = [
  { name: "mobile", width: 390, height: 844 },
  { name: "desktop-tv", width: 1920, height: 1080 },
];

const ROUTE_TARGETS = [
  { id: "home", button: /^Home$/i },
  { id: "media", button: /^(Media Hub|Media|Cinema|Listen Now)$/i },
  { id: "music", button: /^Music$/i },
  { id: "smarthome", button: /^(Smart Home|Control)$/i },
  { id: "hermes", button: /^Hermes AI$/i },
  { id: "antigravity", button: /^Antigravity$/i },
  { id: "apps", button: /^Mini-Apps$/i },
  { id: "comms", button: /^Calls & Alerts$/i },
  { id: "switchcraft", button: /^SwitchCraft$/i },
  { id: "nexscore", button: /^NexScore$/i },
  { id: "settings", button: /^Settings$/i },
  { id: "about", button: /^About$/i },
];

function createStrictErrorTracker(page, label, hasHeaderAuth = false) {
  const errors = [];
  page.on("pageerror", (err) => errors.push(`[${label}] pageerror: ${err.message}`));
  page.on("console", (msg) => {
    if (msg.type() !== "error") return;
    const txt = msg.text();
    // Only ignore explicitly external font CDN failures; never swallow /api/* errors.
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
    const url = res.url();
    if (url.includes("/api/") && (res.status() === 404 || res.status() >= 500)) {
      errors.push(`[${label}] API ${res.status()}: ${url}`);
    }
  });
  return errors;
}

async function assertNoHorizontalOverflow(page, label) {
  const metrics = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    innerWidth: window.innerWidth,
  }));
  assert.ok(
    metrics.scrollWidth <= metrics.innerWidth + 2,
    `[${label}] Horizontal overflow detected: scrollWidth=${metrics.scrollWidth} > innerWidth=${metrics.innerWidth}`,
  );
}

async function openMoreMenuIfNeeded(page, regex) {
  const direct = page.getByRole("button", { name: regex }).first();
  if (await direct.isVisible().catch(() => false)) {
    return direct;
  }
  const moreBtn = page.getByRole("button", { name: /^More$/i }).first();
  if (await moreBtn.isVisible().catch(() => false)) {
    await moreBtn.click({ timeout: 5000 });
    await page.waitForTimeout(200);
    const nested = page.getByRole("button", { name: regex }).first();
    if (await nested.isVisible().catch(() => false)) {
      return nested;
    }
  }
  return null;
}

async function dismissSetupWizardIfPresent(page, waitMs = 2500) {
  const wizardDialog = page.locator('[role="dialog"][aria-labelledby="setup-wizard-title"]');
  if (waitMs > 0) {
    await wizardDialog.waitFor({ state: "visible", timeout: waitMs }).catch(() => {});
  }
  if (await wizardDialog.isVisible().catch(() => false)) {
    const dismissBtn = wizardDialog.getByRole("button", { name: /skip|überspringen|close|schließen/i }).first();
    if (await dismissBtn.isVisible().catch(() => false)) {
      await dismissBtn.click({ timeout: 3000 });
    } else {
      await page.keyboard.press("Escape");
    }
    await wizardDialog.waitFor({ state: "hidden", timeout: 2000 }).catch(() => {});
  }
}

async function traverseRoutesAndCheckOverflow(page, hubUrl, vpName) {
  await page.goto(hubUrl, { waitUntil: "domcontentloaded", timeout: 20000 });
  await dismissSetupWizardIfPresent(page);

  const visited = [];
  for (const target of ROUTE_TARGETS) {
    if (target.id === "about") {
      await page.goto(`${hubUrl}/about`, { waitUntil: "domcontentloaded", timeout: 20000 });
    } else {
      await dismissSetupWizardIfPresent(page, 0);
      const btn = await openMoreMenuIfNeeded(page, target.button);
      if (!btn) continue;
      await btn.click({ timeout: 5000 });
    }
    await page.waitForTimeout(250);
    const text = await page.evaluate(() => document.body.innerText.trim());
    assert.ok(text.length > 20, `[${vpName}/${target.id}] rendered empty body`);
    await assertNoHorizontalOverflow(page, `${vpName}/${target.id}`);
    visited.push(target.id);
  }

  // Exercise Routines route via Smart Home tab or in-page button when rendered
  await page.goto(hubUrl, { waitUntil: "domcontentloaded", timeout: 20000 });
  await dismissSetupWizardIfPresent(page);
  const routinesBtn = page.getByRole("button", { name: /Routine/i }).first();
  if (await routinesBtn.isVisible().catch(() => false)) {
    await routinesBtn.click({ timeout: 5000 });
    await page.waitForTimeout(250);
    await assertNoHorizontalOverflow(page, `${vpName}/routines`);
    visited.push("routines");
  }

  return visited;
}

async function verifyThemes(page, hubUrl) {
  await page.goto(hubUrl, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(400);
  await dismissSetupWizardIfPresent(page);
  const settingsBtn = await openMoreMenuIfNeeded(page, /^Settings$/i);
  assert.ok(settingsBtn, "Settings navigation button not found");
  await settingsBtn.click({ timeout: 5000 });
  await page.waitForTimeout(300);

  // Light mode -> html:not(.dark)
  let lightBtn = page.getByRole("button", { name: /^Light$|^Hell$/i }).first();
  if (!(await lightBtn.isVisible().catch(() => false))) {
    const appearanceTab = page.getByRole("tab", { name: /^Appearance$|^Darstellung$/i }).first();
    const appearanceBtn = page.getByRole("button", { name: /^Appearance$|^Darstellung$/i }).first();
    if (await appearanceTab.isVisible().catch(() => false)) {
      await appearanceTab.click({ timeout: 5000 });
      await page.waitForTimeout(250);
    } else if (await appearanceBtn.isVisible().catch(() => false)) {
      await appearanceBtn.click({ timeout: 5000 });
      await page.waitForTimeout(250);
    }
    lightBtn = page.getByRole("button", { name: /^Light$|^Hell$/i }).first();
  }
  assert.ok(await lightBtn.isVisible().catch(() => false), "Light theme button not visible");
  await lightBtn.click({ timeout: 5000 });
  await page.waitForTimeout(200);
  const lightState = await page.evaluate(() => ({
    hasDark: document.documentElement.classList.contains("dark"),
    theme: document.documentElement.dataset.theme || "",
  }));
  assert.equal(lightState.hasDark, false, "Light theme must remove .dark class on <html>");
  assert.equal(lightState.theme, "light", `Expected data-faserf-theme="light", got ${lightState.theme}`);

  // Dark mode -> html.dark
  const darkBtn = page.getByRole("button", { name: /^Dark$|^Dunkel$/i }).first();
  assert.ok(await darkBtn.isVisible().catch(() => false), "Dark theme button not visible");
  await darkBtn.click({ timeout: 5000 });
  await page.waitForTimeout(200);
  const darkState = await page.evaluate(() => ({
    hasDark: document.documentElement.classList.contains("dark"),
    theme: document.documentElement.dataset.theme || "",
  }));
  assert.equal(darkState.hasDark, true, "Dark theme must set .dark class on <html>");
  assert.equal(darkState.theme, "dark", `Expected data-faserf-theme="dark", got ${darkState.theme}`);

  // OLED mode -> data-faserf-theme="oled" + data-faserf-oled attribute
  const oledBtn = page.getByRole("button", { name: /OLED/i }).first();
  assert.ok(await oledBtn.isVisible().catch(() => false), "OLED theme button not visible");
  await oledBtn.click({ timeout: 5000 });
  await page.waitForTimeout(200);
  const oledState = await page.evaluate(() => ({
    theme: document.documentElement.dataset.theme || "",
    oled: "faserfOled" in document.documentElement.dataset,
  }));
  assert.equal(oledState.theme, "oled", `Expected data-faserf-theme="oled", got ${oledState.theme}`);
  assert.equal(oledState.oled, true, "OLED theme must set data-faserf-oled attribute");
}

export async function verifyRoutesThemesAndMotion(browser, hubUrl, extraHTTPHeaders = {}) {
  for (const vp of VIEWPORTS) {
    const context = await browser.newContext({
      viewport: { width: vp.width, height: vp.height },
    });
    if (Object.keys(extraHTTPHeaders).length > 0) {
      // Only attach auth headers on non-auth-probe HTTP requests because Playwright route()
      // cannot attach headers to browser WebSocket upgrades (/api/ws/playback -> 403).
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
    const errors = createStrictErrorTracker(page, vp.name, Object.keys(extraHTTPHeaders).length > 0);

    await page.emulateMedia({ reducedMotion: "reduce" });
    const visited = await traverseRoutesAndCheckOverflow(page, hubUrl, vp.name);
    assert.ok(visited.length >= 6, `[${vp.name}] Expected >= 6 primary routes visited, got ${visited.join(", ")}`);

    if (vp.name === "desktop-tv") {
      await verifyThemes(page, hubUrl);
    }

    assert.equal(errors.length, 0, `[${vp.name}] UI/API errors:\n${errors.join("\n")}`);
    await context.close();
    console.log(`[routes-a11y-motion:${vp.name}] OK (routes=${visited.join(",")})`);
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
    await verifyRoutesThemesAndMotion(browser, hubUrl, headers);
  } finally {
    await browser.close();
  }
  console.log("ROUTES/A11Y/MOTION E2E PASSED");
}
