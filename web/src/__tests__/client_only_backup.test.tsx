import { describe, expect, it, vi, beforeEach, afterEach } from "vitest";
import { render, screen } from "@testing-library/react";
import {
  decodeBackupPayload,
  decryptFullBackupEnvelope,
  encryptFullBackupEnvelope,
} from "../lib/clientBackupCrypto";
import {
  deleteLocalBackup,
  getLocalBackupMeta,
  loadLocalBackup,
  saveLocalBackup,
} from "../lib/clientLocalBackupStore";
import {
  clearGistAuth,
  connectGistWithPat,
  downloadGistDeviceBackup,
  getGistAuth,
  listGistDeviceBackups,
  uploadBackupToGist,
} from "../lib/clientGistBackup";
import { exportWebPwaBackupPayload } from "../lib/configBackupBridge";
import { BackupRestoreCard } from "../components/BackupRestoreCard";
import { I18nProvider } from "../i18n";

function installMemoryStorage() {
  const map = new Map<string, string>();
  const storage = {
    get length() {
      return map.size;
    },
    key: (i: number) => Array.from(map.keys())[i] ?? null,
    getItem: (k: string) => map.get(k) ?? null,
    setItem: (k: string, v: string) => {
      map.set(k, v);
    },
    removeItem: (k: string) => {
      map.delete(k);
    },
    clear: () => {
      map.clear();
    },
  };
  vi.stubGlobal("localStorage", storage);
  return storage;
}

describe("client-only backup (local storage + GitHub Secret Gist + full AES-256-GCM)", () => {
  beforeEach(() => {
    installMemoryStorage();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("encrypts full payload with all secrets when password set and strips secrets when unencrypted", async () => {
    localStorage.setItem("cevlon_api_token", "super-secret-web-token");
    localStorage.setItem("ha_access_token", "ha-secret-value-42");

    const enc = await exportWebPwaBackupPayload({
      language: "de",
      activePreset: "default",
      passphrase: "my-strong-password",
    });
    expect(enc.encrypted).toBe(true);
    expect(enc.containsSecrets).toBe(true);
    expect(enc.payloadJson).not.toContain("super-secret-web-token");
    expect(enc.payloadJson).not.toContain("ha-secret-value-42");

    const locked = await decodeBackupPayload(enc.payloadJson);
    expect(locked.kind).toBe("locked");

    const unlocked = await decodeBackupPayload(enc.payloadJson, "my-strong-password");
    expect(unlocked.kind).toBe("decrypted");
    if (unlocked.kind === "decrypted") {
      const secrets = (unlocked.doc.sections.web as Record<string, unknown>).clientSecrets as Record<string, string>;
      expect(secrets.cevlon_api_token).toBe("super-secret-web-token");
      expect(secrets.ha_access_token).toBe("ha-secret-value-42");
    }

    await expect(
      decryptFullBackupEnvelope(JSON.parse(enc.payloadJson), "wrong-password"),
    ).rejects.toThrow();
    await expect(
      encryptFullBackupEnvelope(enc.doc, "12345"),
    ).rejects.toThrow(/6 characters/);

    const plain = await exportWebPwaBackupPayload({
      language: "en",
      activePreset: "default",
    });
    expect(plain.encrypted).toBe(false);
    expect(plain.containsSecrets).toBe(false);
    expect(plain.payloadJson).not.toContain("super-secret-web-token");
    expect(plain.payloadJson).not.toContain("ha-secret-value-42");
  });

  it("saves, reads metadata, loads, and deletes local storage backup snapshots", () => {
    expect(getLocalBackupMeta()).toBeNull();
    const meta = saveLocalBackup('{"format":"faserf.launcher.config.encrypted"}', {
      savedAt: 1735500000000,
      encrypted: true,
      containsSecrets: true,
      deviceId: "web_1",
      sha256: "abc123",
    });
    expect(meta.sizeBytes).toBeGreaterThan(10);
    expect(getLocalBackupMeta()?.encrypted).toBe(true);
    expect(loadLocalBackup()?.payload).toContain("encrypted");
    deleteLocalBackup();
    expect(getLocalBackupMeta()).toBeNull();
  });

  it("supports PAT connect and multi-device Secret Gist (public: false) create/patch/restore", async () => {
    const gists = new Map<string, { id: string; html_url: string; description: string; public: boolean; files: Record<string, { content: string; truncated: boolean }> }>();
    let createPublic: boolean | undefined;

    vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? "GET").toUpperCase();
      if (url.endsWith("/user")) {
        return new Response(JSON.stringify({ login: "bob" }), { status: 200 });
      }
      if (url.includes("/gists?per_page=")) {
        return new Response(JSON.stringify(Array.from(gists.values())), { status: 200 });
      }
      if (url.endsWith("/gists") && method === "POST") {
        const body = JSON.parse(String(init?.body)) as { public: boolean; description: string; files: Record<string, { content: string }> };
        createPublic = body.public;
        const files: Record<string, { content: string; truncated: boolean }> = {};
        for (const [k, v] of Object.entries(body.files)) files[k] = { content: v.content, truncated: false };
        const g = { id: "g_001", html_url: "https://gist.github.com/bob/g_001", description: body.description, public: body.public, files };
        gists.set(g.id, g);
        return new Response(JSON.stringify(g), { status: 201 });
      }
      if (url.endsWith("/gists/g_001") && method === "GET") {
        const g = gists.get("g_001");
        return new Response(JSON.stringify(g), { status: g ? 200 : 404 });
      }
      if (url.endsWith("/gists/g_001") && method === "PATCH") {
        const body = JSON.parse(String(init?.body)) as { files: Record<string, { content: string }> };
        const g = gists.get("g_001")!;
        for (const [k, v] of Object.entries(body.files)) g.files[k] = { content: v.content, truncated: false };
        return new Response(JSON.stringify(g), { status: 200 });
      }
      return new Response("not found", { status: 404 });
    }));

    const auth = await connectGistWithPat("ghp_mock");
    expect(auth.login).toBe("bob");
    expect(getGistAuth()?.login).toBe("bob");

    const up1 = await uploadBackupToGist({
      token: auth.token,
      deviceId: "web_a",
      platform: "web_pwa",
      payloadJson: '{"a":1}',
      encrypted: true,
      contentSha256: "sha_a",
    });
    expect(createPublic).toBe(false);
    expect(up1.gistId).toBe("g_001");

    await uploadBackupToGist({
      token: auth.token,
      deviceId: "phone_b",
      platform: "android_phone",
      payloadJson: '{"b":2}',
      encrypted: false,
      contentSha256: "sha_b",
      knownGistId: up1.gistId,
    });

    const devices = await listGistDeviceBackups(auth.token, up1.gistId);
    expect(devices.map((d) => d.deviceId).sort()).toEqual(["phone_b", "web_a"]);
    expect(await downloadGistDeviceBackup(auth.token, "cevlon-backup-web_a.json", up1.gistId)).toBe('{"a":1}');
    expect(await downloadGistDeviceBackup(auth.token, "cevlon-backup-phone_b.json", up1.gistId)).toBe('{"b":2}');

    clearGistAuth();
    expect(getGistAuth()).toBeNull();
  });

  it("renders Live Server Sync badge and client-only backup controls", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({ ok: true, devices: [] }), { status: 200 })));
    localStorage.setItem("faserf_web_auto_backup_enabled", "false");
    render(
      <I18nProvider>
        <BackupRestoreCard
          language="en"
          activePreset="default"
          hideUnavailableFeatures={false}
          onLanguageChange={vi.fn()}
        />
      </I18nProvider>,
    );
    expect(await screen.findByTestId("client-only-backup-section")).toBeTruthy();
    expect(screen.getByText(/Live Server Sync/)).toBeTruthy();
    expect(screen.getByRole("button", { name: /Save Local/i })).toBeTruthy();
    expect(screen.getByRole("button", { name: /GitHub Device Login/i })).toBeTruthy();
  });
});
