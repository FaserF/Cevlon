// SPDX-License-Identifier: GPL-3.0-only
/**
 * Dedicated client-only localStorage snapshot store for Web PWA config backups.
 */

export const CLIENT_LOCAL_BACKUP_KEY = "cevlon_client_local_backup_v1";

export interface LocalBackupMeta {
  savedAt: number;
  encrypted: boolean;
  containsSecrets: boolean;
  deviceId: string;
  sha256: string;
  sizeBytes: number;
}

interface StoredLocalBackup {
  payload: string;
  meta: LocalBackupMeta;
}

export function saveLocalBackup(payloadJson: string, meta: Omit<LocalBackupMeta, "sizeBytes">): LocalBackupMeta {
  const fullMeta: LocalBackupMeta = {
    ...meta,
    sizeBytes: new TextEncoder().encode(payloadJson).byteLength,
  };
  const record: StoredLocalBackup = { payload: payloadJson, meta: fullMeta };
  localStorage.setItem(CLIENT_LOCAL_BACKUP_KEY, JSON.stringify(record));
  return fullMeta;
}

export function loadLocalBackup(): StoredLocalBackup | null {
  try {
    const raw = localStorage.getItem(CLIENT_LOCAL_BACKUP_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<StoredLocalBackup>;
    if (typeof parsed.payload !== "string" || !parsed.meta || typeof parsed.meta.savedAt !== "number") {
      return null;
    }
    return parsed as StoredLocalBackup;
  } catch {
    return null;
  }
}

export function getLocalBackupMeta(): LocalBackupMeta | null {
  return loadLocalBackup()?.meta ?? null;
}

export function deleteLocalBackup(): void {
  try {
    localStorage.removeItem(CLIENT_LOCAL_BACKUP_KEY);
  } catch {
    // Ignore storage errors in restricted contexts.
  }
}
