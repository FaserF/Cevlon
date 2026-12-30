// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { Download, Lock, RefreshCw, Server, Upload } from "lucide-react";
import { useI18n, type LangMode } from "../i18n";
import type { PresetId } from "../lib/api";
import {
  decodeBackupPayload,
  type EncryptedBackupEnvelope,
} from "../lib/clientBackupCrypto";
import {
  applyWebPwaConfigDocument,
  createWebAutoBackupController,
  exportWebPwaBackupPayload,
  exportWebPwaConfigDocument,
  getWebDeviceId,
  isWebAutoBackupEnabled,
  setWebAutoBackupEnabled,
} from "../lib/configBackupBridge";
import {
  downloadLatestLauncherBackup,
  listFleetBackupDevices,
  uploadLauncherConfigBackup,
  type FleetBackupDeviceMeta,
} from "../lib/ecosystemApi";
import {
  ALL_CONFIG_SECTIONS,
  computeConfigDiff,
  type ConfigSection,
  type LauncherConfigDocument,
} from "@faserf/ui-core";
import { ClientOnlyBackupSection } from "./ClientOnlyBackupSection";

export function BackupRestoreCard({
  language,
  activePreset,
  hideUnavailableFeatures,
  featureOverrides,
  onLanguageChange,
  onPresetChange,
  onHideUnavailableChange,
  onFeatureChange,
}: {
  language: LangMode;
  activePreset: PresetId;
  hideUnavailableFeatures: boolean;
  featureOverrides?: Record<string, boolean>;
  onLanguageChange: (mode: LangMode) => void;
  onPresetChange?: (preset: PresetId) => void;
  onHideUnavailableChange?: (value: boolean) => void;
  onFeatureChange?: (featureId: string, enabled: boolean) => void;
}) {
  const { t } = useI18n();
  const fileRef = useRef<HTMLInputElement | null>(null);
  const [autoEnabled, setAutoEnabled] = useState<boolean>(isWebAutoBackupEnabled);
  const [passphrase, setPassphrase] = useState("");
  const [unlockPassphrase, setUnlockPassphrase] = useState("");
  const [lockedPayload, setLockedPayload] = useState<{
    rawJson: string;
    source: string;
    envelope: EncryptedBackupEnvelope;
  } | null>(null);
  const [status, setStatus] = useState("");
  const [pendingDoc, setPendingDoc] = useState<LauncherConfigDocument | null>(null);
  const [selectedSections, setSelectedSections] = useState<ConfigSection[]>([...ALL_CONFIG_SECTIONS]);
  const [fleetDevices, setFleetDevices] = useState<FleetBackupDeviceMeta[]>([]);
  const [lastBackup, setLastBackup] = useState<{ lastBackupAt: number; lastSha256: string }>({
    lastBackupAt: 0,
    lastSha256: "",
  });

  useEffect(() => {
    const ctrl = createWebAutoBackupController();
    setLastBackup(ctrl.getState());
    ctrl.start();
    void listFleetBackupDevices().then(setFleetDevices);
    return () => ctrl.stop();
  }, []);

  const refreshDevices = () => {
    void listFleetBackupDevices().then(setFleetDevices);
  };

  const handleLoadBackupPayload = async (rawJson: string, sourceLabel: string) => {
    try {
      const decoded = await decodeBackupPayload(rawJson, passphrase.trim() || undefined);
      if (decoded.kind === "locked") {
        setLockedPayload({ rawJson, source: sourceLabel, envelope: decoded.envelope });
        setPendingDoc(null);
        setStatus(`Encrypted backup loaded from ${sourceLabel} — enter password to unlock`);
        return;
      }
      setLockedPayload(null);
      setPendingDoc(decoded.doc);
      setStatus(
        decoded.kind === "decrypted"
          ? `Decrypted ${decoded.doc.meta.platform} backup from ${sourceLabel} (${decoded.doc.meta.contentSha256.slice(0, 8)})`
          : `Loaded ${decoded.doc.meta.platform} config from ${sourceLabel} (${decoded.doc.meta.contentSha256.slice(0, 8)})`,
      );
    } catch (err) {
      setStatus(`Invalid config: ${err instanceof Error ? err.message : String(err)}`);
    }
  };

  const handleUnlockPayload = async () => {
    if (!lockedPayload) return;
    try {
      const decoded = await decodeBackupPayload(lockedPayload.rawJson, unlockPassphrase);
      if (decoded.kind === "locked") {
        setStatus("Password required to decrypt backup");
        return;
      }
      setLockedPayload(null);
      setUnlockPassphrase("");
      setPendingDoc(decoded.doc);
      setStatus(`Decrypted backup from ${lockedPayload.source} (${decoded.doc.meta.contentSha256.slice(0, 8)})`);
    } catch (err) {
      setStatus(`Decrypt failed: ${err instanceof Error ? err.message : String(err)}`);
    }
  };

  const handleExport = async () => {
    try {
      const res = await exportWebPwaBackupPayload({
        language,
        activePreset,
        hideUnavailableFeatures,
        featureOverrides,
        passphrase: passphrase || undefined,
      });
      const blob = new Blob([res.payloadJson], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `cevlon-backup-${res.doc.meta.deviceId}${res.encrypted ? ".enc" : ""}.json`;
      a.click();
      URL.revokeObjectURL(url);
      setStatus(
        res.encrypted
          ? `Exported encrypted JSON with secrets (${res.doc.meta.contentSha256.slice(0, 8)})`
          : `Exported unencrypted JSON without secrets (${res.doc.meta.contentSha256.slice(0, 8)})`,
      );
    } catch (err) {
      setStatus(`Export failed: ${err instanceof Error ? err.message : String(err)}`);
    }
  };

  const handleFileChange = async (ev: React.ChangeEvent<HTMLInputElement>) => {
    const file = ev.target.files?.[0];
    ev.target.value = "";
    if (!file) return;
    await handleLoadBackupPayload(await file.text(), file.name);
  };

  const handleApply = () => {
    if (!pendingDoc) return;
    const count = applyWebPwaConfigDocument(pendingDoc, selectedSections, {
      onLanguage: (l) => onLanguageChange(l as LangMode),
      onPreset: onPresetChange ? (p) => onPresetChange(p as PresetId) : undefined,
      onHideUnavailable: onHideUnavailableChange,
      onFeatureChange,
    });
    setPendingDoc(null);
    setStatus(`Restored ${count} settings`);
  };

  const handleUploadNow = async () => {
    try {
      const doc = await exportWebPwaConfigDocument({
        language,
        activePreset,
        hideUnavailableFeatures,
        featureOverrides,
      });
      const res = await uploadLauncherConfigBackup(doc, { auto: false, note: "Web PWA manual" });
      const ts = Date.now();
      setLastBackup({ lastBackupAt: ts, lastSha256: doc.meta.contentSha256 });
      setStatus(res.unchanged ? "Server already up to date" : `Uploaded latest (${doc.meta.contentSha256.slice(0, 8)})`);
      refreshDevices();
    } catch (err) {
      setStatus(`Upload failed: ${err instanceof Error ? err.message : String(err)}`);
    }
  };

  const handleRestoreLatest = async (deviceId: string) => {
    try {
      const raw = await downloadLatestLauncherBackup(deviceId);
      await handleLoadBackupPayload(raw, `server (${deviceId})`);
    } catch (err) {
      setStatus(`Download failed: ${err instanceof Error ? err.message : String(err)}`);
    }
  };

  const toggleSection = (sec: ConfigSection) => {
    setSelectedSections((prev) =>
      prev.includes(sec) ? prev.filter((s) => s !== sec) : [...prev, sec],
    );
  };

  const diff = pendingDoc ? computeConfigDiff(pendingDoc) : null;

  return (
    <section
      data-testid="backup-restore-card"
      className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h2 className="text-sm font-semibold text-text">Config Backup &amp; Restore (v2)</h2>
          <p className="text-xs text-text-muted">
            24h auto-backup keeps strictly 1 latest snapshot per device ({getWebDeviceId()})
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <span className="inline-flex items-center gap-1 rounded-full bg-ok-soft px-2.5 py-0.5 text-[10px] font-semibold text-ok">
            <Server className="h-3 w-3" aria-hidden="true" />
            {t("backup.live_server_sync")}: {autoEnabled ? t("backup.live_server_active") : t("backup.live_server_manual")}
          </span>
          <button
            type="button"
            role="switch"
            aria-checked={autoEnabled}
            aria-label="24h Server Auto-Backup"
            onClick={() => {
              const next = !autoEnabled;
              setAutoEnabled(next);
              setWebAutoBackupEnabled(next);
            }}
            className={`rounded-lg px-3 py-1 text-xs font-semibold ${
              autoEnabled ? "bg-ok-soft text-ok ring-1 ring-ok/30" : "bg-surface-2 text-text-muted"
            }`}
          >
            {autoEnabled ? "24h Auto ON" : "24h Auto OFF"}
          </button>
        </div>
      </div>

      <p className="text-[11px] text-text-muted">
        Last synced:{" "}
        {lastBackup.lastBackupAt > 0 ? new Date(lastBackup.lastBackupAt).toLocaleString() : "Never"} ·{" "}
        {lastBackup.lastSha256 ? lastBackup.lastSha256.slice(0, 8) : "—"}
      </p>

      <input
        type="password"
        value={passphrase}
        onChange={(e) => setPassphrase(e.target.value)}
        placeholder="Optional AES-256 passphrase for secrets"
        aria-label="Optional AES-256 passphrase for secrets"
        className="w-full rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs text-text"
      />

      <div className="flex flex-wrap gap-2">
        <button
          type="button"
          onClick={handleExport}
          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2"
        >
          <Download className="h-3.5 w-3.5" aria-hidden="true" />
          Export JSON
        </button>
        <button
          type="button"
          onClick={() => fileRef.current?.click()}
          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2"
        >
          <Upload className="h-3.5 w-3.5" aria-hidden="true" />
          Import File
        </button>
        <button
          type="button"
          onClick={handleUploadNow}
          className="inline-flex items-center gap-1.5 rounded-xl bg-accent px-3 py-2 text-xs font-semibold text-on-accent hover:bg-accent-hover"
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Back Up Now
        </button>
        <button
          type="button"
          onClick={() => void handleRestoreLatest(getWebDeviceId())}
          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2"
        >
          <Server className="h-3.5 w-3.5" aria-hidden="true" />
          Restore Latest
        </button>
        <input ref={fileRef} type="file" accept=".json,application/json" onChange={handleFileChange} className="hidden" />
      </div>

      {lockedPayload && (
        <div className="space-y-2 rounded-2xl border border-accent/40 bg-bg/80 p-3">
          <div className="flex items-center gap-1.5 text-xs font-semibold text-text">
            <Lock className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            {t("backup.unlock_title")} ({lockedPayload.source})
          </div>
          <p className="text-[11px] text-text-muted">{t("backup.unlock_hint")}</p>
          <div className="flex flex-wrap gap-2">
            <input
              type="password"
              value={unlockPassphrase}
              onChange={(e) => setUnlockPassphrase(e.target.value)}
              placeholder="Backup password"
              aria-label="Backup password"
              className="min-w-[180px] flex-1 rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs text-text"
            />
            <button
              type="button"
              onClick={() => void handleUnlockPayload()}
              className="rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent"
            >
              {t("backup.unlock_button")}
            </button>
            <button
              type="button"
              onClick={() => {
                setLockedPayload(null);
                setUnlockPassphrase("");
              }}
              className="rounded-xl border border-border px-3 py-1.5 text-xs text-text"
            >
              Cancel
            </button>
          </div>
        </div>
      )}

      {pendingDoc && diff && (
        <div className="space-y-2 rounded-2xl border border-accent/30 bg-bg/70 p-3">
          <p className="text-xs font-medium text-text">
            Preview: {diff.platform} · {diff.sectionSummaries.map((s) => s.label).join(" · ") || "no changes"}
          </p>
          <div className="flex flex-wrap gap-3">
            {ALL_CONFIG_SECTIONS.map((sec) => (
              <label key={sec} className="inline-flex items-center gap-1.5 text-xs text-text-muted">
                <input
                  type="checkbox"
                  checked={selectedSections.includes(sec)}
                  onChange={() => toggleSection(sec)}
                />
                {sec}
              </label>
            ))}
          </div>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={handleApply}
              className="rounded-lg bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent"
            >
              Apply Restore
            </button>
            <button
              type="button"
              onClick={() => setPendingDoc(null)}
              className="rounded-lg border border-border px-3 py-1.5 text-xs text-text"
            >
              Cancel
            </button>
          </div>
        </div>
      )}

      {fleetDevices.length > 0 && (
        <div className="space-y-1.5 pt-1">
          <p className="text-[11px] font-semibold uppercase tracking-wide text-text-muted">Fleet Latest Backups</p>
          {fleetDevices.map((d) => (
            <div
              key={d.device_id}
              className="flex items-center justify-between rounded-xl border border-border/60 bg-bg/40 px-3 py-1.5 text-xs"
            >
              <span className="text-text">
                {d.device_id} <span className="text-text-muted">({d.platform})</span>
              </span>
              <button
                type="button"
                onClick={() => void handleRestoreLatest(d.device_id)}
                className="text-accent-text hover:underline"
              >
                Load latest
              </button>
            </div>
          ))}
        </div>
      )}

      <ClientOnlyBackupSection
        passphrase={passphrase}
        language={language}
        activePreset={activePreset}
        hideUnavailableFeatures={hideUnavailableFeatures}
        featureOverrides={featureOverrides}
        onLoadBackupPayload={(raw, src) => void handleLoadBackupPayload(raw, src)}
        onStatus={setStatus}
      />

      {status && <p className="text-xs text-accent-text">{status}</p>}
    </section>
  );
}
