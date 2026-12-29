// SPDX-License-Identifier: GPL-3.0-only
/**
 * One-time localStorage key migration from legacy keys to Cevlon keys.
 * Preserves existing user preferences across the rebrand without runtime dual-writes.
 */
const LEGACY_KEY_MAP: ReadonlyArray<readonly [string, string]> = [
  ["smarthome_launcher_lang", "cevlon_lang"],
  ["smarthome_launcher_theme", "cevlon_theme"],
  ["smarthome_launcher_spatial_depth", "cevlon_spatial_depth"],
  ["smarthome_launcher_ecosystem_look", "cevlon_ecosystem_look"],
  ["smarthome_launcher_ui_mode", "cevlon_ui_mode"],
  ["smarthome_launcher_web_device_id", "cevlon_web_device_id"],
];

export function migrateLegacyStorageKey(newKey: string, legacyKey?: string): string | null {
  try {
    const existing = localStorage.getItem(newKey);
    if (existing !== null) return existing;
    const oldKey =
      legacyKey ?? LEGACY_KEY_MAP.find(([, mapped]) => mapped === newKey)?.[0];
    if (!oldKey) return null;
    const legacy = localStorage.getItem(oldKey);
    if (legacy !== null) {
      localStorage.setItem(newKey, legacy);
      localStorage.removeItem(oldKey);
      return legacy;
    }
  } catch {
    // Ignore storage access errors (private browsing / SSR / sandboxed iframes).
  }
  return null;
}

export function migrateAllLegacyStorageKeys(): void {
  for (const [oldKey, newKey] of LEGACY_KEY_MAP) {
    migrateLegacyStorageKey(newKey, oldKey);
  }
}
