// SPDX-License-Identifier: GPL-3.0-only
/**
 * Full-payload AES-256-GCM encryption envelope for client-only backups.
 * Wire-compatible with Kotlin `de.faserf.configbackup.FullBackupEnvelopeCodec`.
 */
import {
  parseConfigJsonText,
  type ConfigPlatform,
  type LauncherConfigDocument,
} from "@faserf/ui-core";

export const ENCRYPTED_BACKUP_FORMAT = "faserf.launcher.config.encrypted" as const;
export const ENCRYPTED_BACKUP_SCHEMA_VERSION = 1 as const;
export const DEFAULT_BACKUP_PBKDF2_ITERATIONS = 210_000;
const MIN_PASSPHRASE_LEN = 6;
const SALT_BYTES = 16;
const IV_BYTES = 12;

export interface EncryptedBackupEnvelope {
  format: typeof ENCRYPTED_BACKUP_FORMAT;
  schemaVersion: typeof ENCRYPTED_BACKUP_SCHEMA_VERSION;
  encrypted: true;
  containsSecrets: boolean;
  createdAtEpochMs: number;
  deviceId: string;
  platform: ConfigPlatform | string;
  alg: "AES-256-GCM";
  kdf: "PBKDF2-HMAC-SHA256";
  iterations: number;
  saltB64: string;
  ivB64: string;
  ciphertextB64: string;
}

export type DecodedBackupPayload =
  | { kind: "plaintext"; doc: LauncherConfigDocument }
  | { kind: "decrypted"; doc: LauncherConfigDocument; envelope: EncryptedBackupEnvelope }
  | { kind: "locked"; envelope: EncryptedBackupEnvelope };

function bytesToBase64(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i += 1) {
    binary += String.fromCharCode(bytes[i]!);
  }
  return btoa(binary);
}

function base64ToBytes(b64: string): Uint8Array<ArrayBuffer> {
  const binary = atob(b64);
  const out = new Uint8Array(new ArrayBuffer(binary.length));
  for (let i = 0; i < binary.length; i += 1) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

async function deriveAesKey(
  passphrase: string,
  salt: Uint8Array<ArrayBuffer>,
  iterations: number,
  usage: KeyUsage[],
): Promise<CryptoKey> {
  const encoded = new TextEncoder().encode(passphrase);
  const baseKey = await crypto.subtle.importKey("raw", encoded, "PBKDF2", false, ["deriveKey"]);
  return crypto.subtle.deriveKey(
    { name: "PBKDF2", salt, iterations, hash: "SHA-256" },
    baseKey,
    { name: "AES-GCM", length: 256 },
    false,
    usage,
  );
}

function hasAnySecretsInDoc(doc: LauncherConfigDocument): boolean {
  if (doc.secrets && Object.keys(doc.secrets).length > 0) return true;
  if (doc.secretsEnc) return true;
  const webSecrets = (doc.sections.web as Record<string, unknown> | undefined)?.clientSecrets;
  if (webSecrets && typeof webSecrets === "object" && Object.keys(webSecrets as object).length > 0) {
    return true;
  }
  return !doc.meta.redactedSecrets;
}

export async function encryptFullBackupEnvelope(
  doc: LauncherConfigDocument,
  passphrase: string,
  iterations = DEFAULT_BACKUP_PBKDF2_ITERATIONS,
): Promise<EncryptedBackupEnvelope> {
  if (passphrase.length < MIN_PASSPHRASE_LEN) {
    throw new Error(`Passphrase must be at least ${MIN_PASSPHRASE_LEN} characters`);
  }
  if (iterations < 100_000 || iterations > 1_000_000) {
    throw new Error(`Invalid PBKDF2 iterations: ${iterations}`);
  }
  const salt = new Uint8Array(new ArrayBuffer(SALT_BYTES));
  const iv = new Uint8Array(new ArrayBuffer(IV_BYTES));
  crypto.getRandomValues(salt);
  crypto.getRandomValues(iv);

  const key = await deriveAesKey(passphrase, salt, iterations, ["encrypt"]);
  const plaintext = new TextEncoder().encode(JSON.stringify(doc));
  const ctBuf = await crypto.subtle.encrypt({ name: "AES-GCM", iv, tagLength: 128 }, key, plaintext);
  return {
    format: ENCRYPTED_BACKUP_FORMAT,
    schemaVersion: ENCRYPTED_BACKUP_SCHEMA_VERSION,
    encrypted: true,
    containsSecrets: hasAnySecretsInDoc(doc),
    createdAtEpochMs: doc.meta.exportedAtEpochMs || Date.now(),
    deviceId: doc.meta.deviceId || "web_local",
    platform: doc.meta.platform,
    alg: "AES-256-GCM",
    kdf: "PBKDF2-HMAC-SHA256",
    iterations,
    saltB64: bytesToBase64(salt),
    ivB64: bytesToBase64(iv),
    ciphertextB64: bytesToBase64(new Uint8Array(ctBuf)),
  };
}

export function isEncryptedBackupEnvelope(rawJson: string): boolean {
  const trimmed = rawJson.trimStart();
  if (!trimmed.startsWith("{")) return false;
  try {
    const parsed = JSON.parse(rawJson) as { format?: unknown };
    return parsed.format === ENCRYPTED_BACKUP_FORMAT;
  } catch {
    return false;
  }
}

export function parseEncryptedBackupEnvelope(rawJson: string): EncryptedBackupEnvelope {
  const obj = JSON.parse(rawJson) as Partial<EncryptedBackupEnvelope>;
  if (obj.format !== ENCRYPTED_BACKUP_FORMAT) {
    throw new Error(`Unsupported encrypted backup format: ${String(obj.format ?? "")}`);
  }
  if (obj.schemaVersion !== ENCRYPTED_BACKUP_SCHEMA_VERSION) {
    throw new Error(`Unsupported encrypted backup schema version: ${String(obj.schemaVersion ?? "")}`);
  }
  if (obj.alg !== "AES-256-GCM" || obj.kdf !== "PBKDF2-HMAC-SHA256") {
    throw new Error("Unsupported encryption algorithm or KDF");
  }
  const iterations = Number(obj.iterations ?? 0);
  if (!Number.isInteger(iterations) || iterations < 100_000 || iterations > 1_000_000) {
    throw new Error(`Invalid PBKDF2 iterations: ${iterations}`);
  }
  if (!obj.saltB64 || !obj.ivB64 || !obj.ciphertextB64) {
    throw new Error("Incomplete encrypted backup envelope");
  }
  return obj as EncryptedBackupEnvelope;
}

export async function decryptFullBackupEnvelope(
  envelope: EncryptedBackupEnvelope,
  passphrase: string,
): Promise<LauncherConfigDocument> {
  if (!passphrase) {
    throw new Error("Passphrase is required to decrypt backup");
  }
  const salt = base64ToBytes(envelope.saltB64);
  const iv = base64ToBytes(envelope.ivB64);
  const ct = base64ToBytes(envelope.ciphertextB64);
  const key = await deriveAesKey(passphrase, salt, envelope.iterations, ["decrypt"]);
  const ptBuf = await crypto.subtle.decrypt({ name: "AES-GCM", iv, tagLength: 128 }, key, ct);
  const decoded = new TextDecoder().decode(ptBuf);
  return parseConfigJsonText(decoded);
}

export async function decodeBackupPayload(
  rawJson: string,
  passphrase?: string,
): Promise<DecodedBackupPayload> {
  if (isEncryptedBackupEnvelope(rawJson)) {
    const envelope = parseEncryptedBackupEnvelope(rawJson);
    if (!passphrase) {
      return { kind: "locked", envelope };
    }
    const doc = await decryptFullBackupEnvelope(envelope, passphrase);
    return { kind: "decrypted", doc, envelope };
  }
  return { kind: "plaintext", doc: parseConfigJsonText(rawJson) };
}
