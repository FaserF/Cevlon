// SPDX-License-Identifier: GPL-3.0-only
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, fireEvent, render, waitFor } from "@testing-library/react";
import { App } from "../App";
import { I18nProvider } from "../i18n";

const DANGEROUS_RE = /\b(logout|log out|sign out|delete|remove|reset|purge|uninstall|factory|wipe)\b/i;
const ALLOWLIST_EXACT = new Set(["ok", "version", "build"]);

function installBrowserShims(opts: { standalone?: boolean; mobile?: boolean } = {}) {
  const calls = { fetch: 0, open: 0, clipboard: 0 };

  const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
    calls.fetch += 1;
    const url = String(input);
    if (url.includes("/api/health")) {
      return new Response(
        JSON.stringify({ status: "ok", version: "0.11.3-dev0", upstreams: { media_hub: { ok: true }, hermes_hub: { ok: true } } }),
        { status: 200, headers: { "content-type": "application/json" } },
      );
    }
    if (url.includes("/api/bootstrap")) {
      return new Response(
        JSON.stringify({ ok: true, setupCompleted: true, preset: "default", features: {} }),
        { status: 200, headers: { "content-type": "application/json" } },
      );
    }
    return new Response(JSON.stringify({ ok: true, items: [], data: [] }), {
      status: 200,
      headers: { "content-type": "application/json" },
    });
  });

  vi.stubGlobal("fetch", fetchMock);
  vi.stubGlobal("open", vi.fn(() => { calls.open += 1; return null; }));
  vi.stubGlobal("alert", vi.fn());
  vi.stubGlobal("confirm", vi.fn(() => true));

  Object.defineProperty(window, "matchMedia", {
    writable: true,
    value: vi.fn((query: string) => ({
      matches:
        (opts.standalone && query.includes("standalone")) ||
        (opts.mobile && query.includes("max-width")) ||
        query.includes("dark"),
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  });

  if (!globalThis.ResizeObserver) {
    vi.stubGlobal(
      "ResizeObserver",
      class {
        observe() {}
        unobserve() {}
        disconnect() {}
      },
    );
  }

  Object.defineProperty(navigator, "clipboard", {
    configurable: true,
    value: {
      writeText: vi.fn(async () => { calls.clipboard += 1; }),
      readText: vi.fn(async () => ""),
    },
  });

  return calls;
}

function snapshotDom(root: HTMLElement, calls: { fetch: number; open: number; clipboard: number }): string {
  const aria = Array.from(
    root.querySelectorAll("[aria-expanded],[aria-selected],[aria-checked],[aria-pressed]"),
  )
    .map((el) => `${el.getAttribute("aria-expanded")}:${el.getAttribute("aria-selected")}:${el.getAttribute("aria-checked")}:${el.getAttribute("aria-pressed")}`)
    .join("|");
  return `${window.location.hash}|${root.innerHTML.length}|${aria}|f=${calls.fetch}|o=${calls.open}|c=${calls.clipboard}`;
}

function labelOf(el: Element): string {
  return (
    el.getAttribute("aria-label") ||
    el.getAttribute("title") ||
    el.textContent ||
    ""
  ).trim().replace(/\s+/g, " ").slice(0, 64);
}

async function crawlButtonsInContainer(
  container: HTMLElement,
  modeName: string,
  calls: { fetch: number; open: number; clipboard: number },
  maxButtons = 20,
) {
  const candidates = Array.from(
    container.querySelectorAll<HTMLElement>('button, [role="button"], [role="tab"], [role="switch"]'),
  ).filter((el) => {
    if ((el as HTMLButtonElement).disabled || el.getAttribute("aria-disabled") === "true") return false;
    // Skip already-active navigation target (`aria-current="page"`), since re-clicking it is intentionally idempotent.
    if (
      el.getAttribute("aria-current") === "page" ||
      el.getAttribute("aria-pressed") === "true" ||
      el.getAttribute("aria-selected") === "true"
    ) {
      return false;
    }
    const lbl = labelOf(el);
    if (!lbl || DANGEROUS_RE.test(lbl) || ALLOWLIST_EXACT.has(lbl.toLowerCase())) return false;
    return true;
  });

  const seen = new Set<string>();
  const uniqueLabels: string[] = [];
  for (const el of candidates) {
    const key = `${labelOf(el)}#${el.getAttribute("role") || el.tagName}`;
    if (!seen.has(key)) {
      seen.add(key);
      uniqueLabels.push(labelOf(el));
    }
  }

  const noOps: string[] = [];
  let clicked = 0;

  for (const lbl of uniqueLabels.slice(0, maxButtons)) {
    const el = Array.from(
      container.querySelectorAll<HTMLElement>('button, [role="button"], [role="tab"], [role="switch"]'),
    ).find((n) => labelOf(n) === lbl && !(n as HTMLButtonElement).disabled);
    if (!el) continue;

    const before = snapshotDom(container, calls);
    const prevHash = window.location.hash;
    await act(async () => {
      fireEvent.pointerDown(el, { clientX: 10, clientY: 10 });
      fireEvent.pointerMove(el, { clientX: 12, clientY: 12 });
      fireEvent.pointerUp(el, { clientX: 12, clientY: 12 });
      fireEvent.click(el);
      await new Promise((r) => setTimeout(r, 20));
    });
    const after = snapshotDom(container, calls);
    clicked += 1;
    if (before === after) {
      noOps.push(`[NO_OP] mode=${modeName} button="${lbl}"`);
    }
    if (window.location.hash !== prevHash) {
      window.location.hash = prevHash;
    }
    await act(async () => {
      fireEvent.keyDown(document, { key: "Escape" });
    });
  }

  return { discovered: uniqueLabels.length, clicked, noOps };
}

describe("dynamic all-buttons audit across Web, PWA, and TV modes", () => {
  const consoleErrors: string[] = [];
  let origError: typeof console.error;

  beforeEach(() => {
    consoleErrors.length = 0;
    origError = console.error;
    console.error = (...args: unknown[]) => {
      const msg = args.map((a) => String(a)).join(" ");
      if (!msg.includes("act(") && !msg.includes("Not implemented")) {
        consoleErrors.push(msg);
      }
    };
    window.location.hash = "#/";
    try {
      window.localStorage?.clear();
      window.localStorage?.setItem("cevlon.setupDone", "1");
    } catch {
      // ignore if unavailable
    }
  });

  afterEach(() => {
    console.error = origError;
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("Web Desktop & PWA standalone buttons produce observable effects without errors", async () => {
    const calls = installBrowserShims({ standalone: true });
    const { container } = render(
      <I18nProvider>
        <App />
      </I18nProvider>,
    );
    await waitFor(() => expect(container.querySelectorAll("button").length).toBeGreaterThan(2));

    const res = await crawlButtonsInContainer(container, "web-pwa-desktop", calls, 18);
    expect(res.clicked).toBeGreaterThan(2);
    expect(res.noOps).toEqual([]);
    expect(consoleErrors).toEqual([]);
  });

  it("Web TV mode buttons produce observable effects without errors", async () => {
    const calls = installBrowserShims();
    try {
      window.localStorage?.setItem("cevlon.uiMode", "tv");
    } catch {
      // ignore
    }
    window.location.hash = "#/home";
    const { container } = render(
      <I18nProvider>
        <App />
      </I18nProvider>,
    );
    await waitFor(() => expect(container.querySelectorAll("button").length).toBeGreaterThan(0));

    const res = await crawlButtonsInContainer(container, "web-tv-mode", calls, 15);
    expect(res.clicked).toBeGreaterThan(0);
    expect(res.noOps).toEqual([]);
    expect(consoleErrors).toEqual([]);
  });
});
