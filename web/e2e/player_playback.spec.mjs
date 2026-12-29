#!/usr/bin/env node
/**
 * Real headless Chromium E2E verification for Cevlon Media, YouTube, and Music playback flows:
 *  - Verifies zero HTTP 503 responses and zero uncaught page/console errors across playback routes.
 *  - Asserts Jellyfin/Cinema, YouTube resolve, and Spotify/Music audio resolve API contracts.
 *
 * Usage:
 *   HUB_URL=http://127.0.0.1:18198 \
 *     NODE_PATH=/path/to/playwright/node_modules node web/e2e/player_playback.spec.mjs
 */
import assert from "node:assert/strict";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const { chromium } = require("playwright");

const HUB_URL = (process.env.HUB_URL || "http://127.0.0.1:18198").replace(/\/$/, "");
const API_TOKEN = process.env.API_TOKEN || "";
const EXECUTABLE_PATH = process.env.CHROMIUM_PATH || undefined;

function authHeaders(extra = {}) {
  return API_TOKEN ? { Authorization: `Bearer ${API_TOKEN}`, ...extra } : { ...extra };
}

async function fetchJson(path, opts = {}) {
  const res = await fetch(`${HUB_URL}${path}`, {
    ...opts,
    headers: authHeaders(opts.headers || {}),
  });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    json = null;
  }
  return { status: res.status, ok: res.ok, json, text };
}

async function verifyPlaybackContracts() {
  const health = await fetchJson("/api/health");
  assert.equal(health.status, 200, `GET /api/health -> ${health.status}`);

  // Cinema playback endpoint must never return an unactionable 503 without clear config guidance.
  const cinema = await fetchJson("/api/v1/cinema/playback/nonexistent-test-id");
  assert.notEqual(cinema.status, 500, `Cinema playback crashed with 500: ${cinema.text}`);
  if (cinema.status === 503) {
    assert.ok(
      /JELLYFIN_URL|configured/i.test(cinema.text),
      `Cinema 503 must include actionable JELLYFIN_URL hint, got: ${cinema.text}`,
    );
  }

  // YouTube video resolve endpoint must respond 200 with structured tier telemetry.
  const video = await fetchJson("/api/v1/video/resolve?id=dQw4w9WgXcQ");
  assert.equal(video.status, 200, `GET /api/v1/video/resolve -> ${video.status}: ${video.text}`);
  assert.ok(
    video.json && "resolved" in video.json && Array.isArray(video.json.tried_tiers),
    `Video resolve missing resolved/tried_tiers: ${video.text}`,
  );

  // Music / Spotify reference resolve must return structured JSON without 500/503.
  const audio = await fetchJson("/api/v1/resolve/audio", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ uri: "https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT" }),
  });
  assert.ok(
    audio.status !== 500 && audio.status !== 503,
    `Audio resolve returned ${audio.status}: ${audio.text}`,
  );
}

async function verifyWebPlayerRoutes() {
  const browser = await chromium.launch({
    headless: true,
    ...(EXECUTABLE_PATH ? { executablePath: EXECUTABLE_PATH } : {}),
  });
  const context = await browser.newContext({ viewport: { width: 1280, height: 720 } });
  if (API_TOKEN) {
    // Only attach Authorization on non-auth-probe HTTP requests because Playwright route()
    // cannot attach headers to browser WebSocket upgrades (/api/ws/playback -> 403).
    await context.route(`${HUB_URL}/**`, (route) => {
      if (route.request().url().includes("/api/v1/auth/me")) {
        return route.continue();
      }
      return route.continue({
        headers: { ...route.request().headers(), Authorization: `Bearer ${API_TOKEN}` },
      });
    });
  }
  const page = await context.newPage();
  const errors = [];
  const server503s = [];

  page.on("pageerror", (err) => errors.push(`pageerror: ${err.message}`));
  page.on("console", (msg) => {
    if (msg.type() === "error") {
      const txt = msg.text();
      if (
        txt.includes("Failed to load resource") &&
        (txt.includes("fonts.googleapis.com") || txt.includes("fonts.gstatic.com"))
      ) {
        return;
      }
      if (API_TOKEN && txt.includes("WebSocket handshake: Unexpected response code: 403")) {
        return;
      }
      errors.push(`console.error: ${txt}`);
    }
  });
  page.on("response", (res) => {
    if (res.url().includes("/api/") && res.status() === 503) {
      server503s.push(`${res.status()} ${res.url()}`);
    }
  });

  try {
    for (const route of ["/", "/media", "/music"]) {
      await page.goto(`${HUB_URL}${route}`, { waitUntil: "domcontentloaded", timeout: 20_000 });
      await page.waitForTimeout(600);
      const bodyLen = await page.evaluate(() => (document.body?.innerText || "").trim().length);
      assert.ok(bodyLen > 0, `Route ${route} rendered empty body`);
    }
    assert.deepEqual(server503s, [], `Unexpected HTTP 503 API responses: ${server503s.join(", ")}`);
    assert.deepEqual(errors, [], `Uncaught browser errors: ${errors.join(" | ")}`);
  } finally {
    await browser.close();
  }
}

async function main() {
  await verifyPlaybackContracts();
  await verifyWebPlayerRoutes();
  console.log("player_playback.spec.mjs: PASS");
}

main().catch((err) => {
  console.error("player_playback.spec.mjs: FAIL", err);
  process.exit(1);
});
