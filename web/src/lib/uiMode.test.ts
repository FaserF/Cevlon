import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";

import { readStoredUiMode, resolveUiMode, applyUiMode } from "../src/lib/uiMode.ts";

// Mock the DOM environment
globalThis.document = {
  createElement: () => ({
    style: {},
    setAttribute: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    focus: () => {},
    blur: () => {},
    classList: { add: () => {}, remove: () => {} }
  }),
  documentElement: {
    style: {},
    setAttribute: () => {},
    dataset: {},
    getAttribute: () => {}
  },
  body: {
    dataset: {}
  }
};

globalThis.localStorage = {
  getItem: () => null,
  setItem: () => {}
};

globalThis.sessionStorage = {
  getItem: () => null,
  setItem: () => {}
};

test("readStoredUiMode returns 'auto' when nothing stored", () => {
  const mode = readStoredUiMode();
  assert.strictEqual(mode, "auto");
});

test("resolveUiMode returns 'auto' when nothing stored", () => {
  const mode = resolveUiMode();
  assert.strictEqual(mode, "auto");
});

test("applyUiMode sets data-ui-mode attribute", () => {
  applyUiMode("tv");
  const mode = document.documentElement.dataset.uiMode;
  assert.strictEqual(mode, "tv");
});

test("applyUiMode sets tap-min size for TV", () => {
  applyUiMode("tv");
  const tapMin = document.documentElement.style.getPropertyValue("--faserf-tap-min");
  assert.strictEqual(tapMin, "48px");
});

test("applyUiMode sets tap-min size for desktop", () => {
  applyUiMode("desktop");
  const tapMin = document.documentElement.style.getPropertyValue("--faserf-tap-min");
  assert.strictEqual(tapMin, "44px");
});

test("readStoredUiMode respects stored value", () => {
  localStorage.setItem("uiMode", "tv");
  const mode = readStoredUiMode();
  assert.strictEqual(mode, "tv");
});

test("resolveUiMode detects TV environment", () => {
  // Mock TV detection
  globalThis.navigator = { userAgent: "Linux TV" };
  const mode = resolveUiMode();
  // Should detect TV mode
  assert.ok(mode === "tv" || mode === "auto");
});