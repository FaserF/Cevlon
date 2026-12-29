// SPDX-License-Identifier: GPL-3.0-only
import { APP_IDENTITY } from "../config/appIdentity";
import { uploadLauncherConfigBackup } from "./ecosystemApi";
import { encryptFullBackupEnvelope } from "./clientBackupCrypto";
import { CLIENT_LOCAL_BACKUP_KEY } from "./clientLocalBackupStore";
import { CLIENT_GIST_AUTH_KEY } from "./clientGistBackup";
import {
  AutoBackup24hController,
  createLauncherConfigDocument,
  filterConfigSections,
  type ConfigSection,
  type LauncherConfigDocument,
} from "@faserf/ui-core";
import {
  applySpatialDepth,
  applyTheme,
  readStoredSpatialDepth,
  readStoredTheme,
  type SpatialDepthMode,
  type ThemeMode,
} from "./theme";

const WEB_DEVICE_ID_KEY = "faserf_web_device_id";
const AUTO_BACKUP_ENABLED_KEY = "faserf_web_auto_backup_enabled";
const SECRET_KEY_RE = /(token|secret|apikey|api_key|password|oauth|credential|vault)/i;
const EXCLUDED_BACKUP_KEYS = new Set([CLIENT_LOCAL_BACKUP_KEY, CLIENT_GIST_AUTH_KEY]);

export function collectWebClientSecrets(): Record<string, string> {
  const out: Record<string, string> = {};
  try {
    for (let i = 0; i < localStorage.length; i += 1) {
      const key = localStorage.key(i);
      if (!key || EXCLUDED_BACKUP_KEYS.has(key) || !SECRET_KEY_RE.test(key)) continue;
      const val = localStorage.getItem(key);
      if (val && val.trim().length > 0) {
        out[key] = val;
      }
    }
  } catch {
    // Ignore storage enumeration errors.
  }
  return out;
}

export interface WebBackupExportOptions {
  language?: string;
  activePreset?: string;
  hideUnavailableFeatures?: boolean;
  featureOverrides?: Record<string, boolean>;
  passphrase?: string;
}

export interface WebBackupExportPayload {
  payloadJson: string;
  encrypted: boolean;
  containsSecrets: boolean;
  doc: LauncherConfigDocument;
}

export async function exportWebPwaBackupPayload(
  options?: WebBackupExportOptions,
): Promise<WebBackupExportPayload> {
  const passphrase = options?.passphrase?.trim() ?? "";
  const doc = await exportWebPwaConfigDocument({
    ...options,
    passphrase: undefined,
    includeClientSecrets: passphrase.length > 0,
  });
  if (passphrase.length > 0) {
    const envelope = await encryptFullBackupEnvelope(doc, passphrase);
    return {
      payloadJson: JSON.stringify(envelope, null, 2),
      encrypted: true,
      containsSecrets: envelope.containsSecrets,
      doc,
    };
  }
  return {
    payloadJson: JSON.stringify(doc, null, 2),
    encrypted: false,
    containsSecrets: false,
    doc,
  };
}

export function getWebDeviceId(): string {
  try {
    const existing = localStorage.getItem(WEB_DEVICE_ID_KEY);
    if (existing && /^[a-zA-Z0-9._-]{1,64}$/.test(existing)) return existing;
    const created = `web_${Math.random().toString(36).slice(2, 10)}`;
    localStorage.setItem(WEB_DEVICE_ID_KEY, created);
    return created;
  } catch {
    return "web_local";
  }
}

export function isWebAutoBackupEnabled(): boolean {
  try {
    const raw = localStorage.getItem(AUTO_BACKUP_ENABLED_KEY);
    return raw === null ? true : raw === "true";
  } catch {
    return true;
  }
}

export function setWebAutoBackupEnabled(enabled: boolean): void {
  try {
    localStorage.setItem(AUTO_BACKUP_ENABLED_KEY, enabled ? "true" : "false");
  } catch {
    // Ignore storage quota errors.
  }
}

export async function exportWebPwaConfigDocument(options?: {
  language?: string;
  activePreset?: string;
  hideUnavailableFeatures?: boolean;
  featureOverrides?: Record<string, boolean>;
  passphrase?: string;
  includeClientSecrets?: boolean;
}): Promise<LauncherConfigDocument> {
  let haExclusions: Record<string, unknown> = {};
  try {
    const rawEx = localStorage.getItem("ha_exclusions");
    if (rawEx) haExclusions = JSON.parse(rawEx) as Record<string, unknown>;
  } catch {
    haExclusions = {};
  }
  const webSection: Record<string, unknown> = {
    theme: readStoredTheme(),
    spatialDepth: readStoredSpatialDepth(),
    language: options?.language ?? localStorage.getItem("lang") ?? "system",
    activePreset: options?.activePreset ?? "default",
    hideUnavailableFeatures: options?.hideUnavailableFeatures ?? false,
    featureOverrides: options?.featureOverrides ?? {},
    haExclusions,
    autoBackupEnabled: isWebAutoBackupEnabled(),
  };
  const clientSecrets = options?.includeClientSecrets ? collectWebClientSecrets() : {};
  const hasClientSecrets = Object.keys(clientSecrets).length > 0;
  const doc = await createLauncherConfigDocument({
    platform: "web_pwa",
    deviceId: getWebDeviceId(),
    deviceName: APP_IDENTITY.displayName || "Smart Home Web PWA",
    appVersion: "1.0.0",
    passphrase: options?.passphrase,
    sections: {
      web: webSection,
    },
  });
  if (hasClientSecrets) {
    // Attach client secrets ONLY for full-payload AES-256-GCM encryption wrappers.
    return {
      ...doc,
      meta: { ...doc.meta, redactedSecrets: false },
      sections: {
        ...doc.sections,
        web: { ...doc.sections.web, clientSecrets },
      },
    };
  }
  return doc;
}

export function applyWebPwaConfigDocument(
  doc: LauncherConfigDocument,
  selectedSections: ConfigSection[],
  callbacks?: {
    onLanguage?: (lang: string) => void;
    onPreset?: (preset: string) => void;
    onHideUnavailable?: (hide: boolean) => void;
    onFeatureChange?: (featureId: string, enabled: boolean) => void;
  },
): number {
  const filtered = filterConfigSections(doc, selectedSections);
  const w = filtered.web;
  if (!w) return 0;
  let applied = 0;
  if (typeof w.theme === "string") {
    applyTheme(w.theme as ThemeMode);
    applied += 1;
  }
  if (typeof w.spatialDepth === "string") {
    applySpatialDepth(w.spatialDepth as SpatialDepthMode);
    applied += 1;
  }
  if (typeof w.language === "string" && callbacks?.onLanguage) {
    callbacks.onLanguage(w.language);
    applied += 1;
  }
  if (typeof w.activePreset === "string" && callbacks?.onPreset) {
    callbacks.onPreset(w.activePreset);
    applied += 1;
  }
  if (typeof w.hideUnavailableFeatures === "boolean" && callbacks?.onHideUnavailable) {
    callbacks.onHideUnavailable(w.hideUnavailableFeatures);
    applied += 1;
  }
  if (typeof w.autoBackupEnabled === "boolean") {
    setWebAutoBackupEnabled(w.autoBackupEnabled);
    applied += 1;
  }
  if (w.featureOverrides && typeof w.featureOverrides === "object" && callbacks?.onFeatureChange) {
    for (const [k, v] of Object.entries(w.featureOverrides as Record<string, unknown>)) {
      if (typeof v === "boolean") {
        callbacks.onFeatureChange(k, v);
        applied += 1;
      }
    }
  }
  if (w.haExclusions && typeof w.haExclusions === "object") {
    try {
      localStorage.setItem("ha_exclusions", JSON.stringify(w.haExclusions));
      applied += 1;
    } catch {
      // Ignore storage errors.
    }
  }
  const rawSecrets = (doc.sections.web as Record<string, unknown> | undefined)?.clientSecrets;
  if (rawSecrets && typeof rawSecrets === "object" && selectedSections.includes("services")) {
    for (const [k, v] of Object.entries(rawSecrets as Record<string, unknown>)) {
      if (typeof v === "string" && !EXCLUDED_BACKUP_KEYS.has(k)) {
        try {
          localStorage.setItem(k, v);
          applied += 1;
        } catch {
          // Ignore storage quota errors.
        }
      }
    }
  }
  return applied;
}

export function createWebAutoBackupController(): AutoBackup24hController {
  return new AutoBackup24hController(
    getWebDeviceId(),
    () => exportWebPwaConfigDocument(),
    (doc) => uploadLauncherConfigBackup(doc, { auto: true, note: "web-auto-24h" }),
    () => isWebAutoBackupEnabled(),
  );
}
