// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { Github, HardDrive, KeyRound, Lock, LockOpen, RefreshCw, Trash2, Unlink } from "lucide-react";
import { useI18n } from "../i18n";
import {
  clearGistAuth,
  connectGistWithPat,
  downloadGistDeviceBackup,
  getGistAuth,
  listGistDeviceBackups,
  pollWebGistDeviceFlow,
  startWebGistDeviceFlow,
  uploadBackupToGist,
  type GistDeviceBackupEntry,
  type WebGistAuth,
} from "../lib/clientGistBackup";
import {
  deleteLocalBackup,
  getLocalBackupMeta,
  loadLocalBackup,
  saveLocalBackup,
  type LocalBackupMeta,
} from "../lib/clientLocalBackupStore";
import { exportWebPwaBackupPayload, getWebDeviceId } from "../lib/configBackupBridge";

export interface ClientOnlyBackupSectionProps {
  passphrase: string;
  language: string;
  activePreset: string;
  hideUnavailableFeatures: boolean;
  featureOverrides?: Record<string, boolean>;
  onLoadBackupPayload: (rawJson: string, sourceLabel: string) => void;
  onStatus: (message: string) => void;
}

export function ClientOnlyBackupSection({
  passphrase,
  language,
  activePreset,
  hideUnavailableFeatures,
  featureOverrides,
  onLoadBackupPayload,
  onStatus,
}: ClientOnlyBackupSectionProps) {
  const { t } = useI18n();
  const [localMeta, setLocalMeta] = useState<LocalBackupMeta | null>(() => getLocalBackupMeta());
  const [gistAuth, setGistAuth] = useState<WebGistAuth | null>(() => getGistAuth());
  const [gistDevices, setGistDevices] = useState<GistDeviceBackupEntry[]>([]);
  const [busy, setBusy] = useState(false);
  const [showPat, setShowPat] = useState(false);
  const [patInput, setPatInput] = useState("");
  const [devicePrompt, setDevicePrompt] = useState<{ userCode: string; uri: string } | null>(null);
  const pollTimerRef = useRef<number | null>(null);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      if (pollTimerRef.current !== null) window.clearTimeout(pollTimerRef.current);
    };
  }, []);

  const refreshGistDevices = async (auth: WebGistAuth | null = gistAuth) => {
    if (!auth) return;
    setBusy(true);
    try {
      const list = await listGistDeviceBackups(auth.token, auth.gistId);
      if (mountedRef.current) setGistDevices(list);
    } catch (err) {
      onStatus(`Gist refresh failed: ${err instanceof Error ? err.message : String(err)}`);
    } finally {
      if (mountedRef.current) setBusy(false);
    }
  };

  useEffect(() => {
    if (gistAuth) void refreshGistDevices(gistAuth);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [gistAuth?.token, gistAuth?.gistId]);

  const trimmedPw = passphrase.trim();
  const isEncrypted = trimmedPw.length >= 6;
  const isShortPw = trimmedPw.length > 0 && trimmedPw.length < 6;

  const buildPayload = () =>
    exportWebPwaBackupPayload({
      language,
      activePreset,
      hideUnavailableFeatures,
      featureOverrides,
      passphrase: trimmedPw || undefined,
    });

  const handleSaveLocal = async () => {
    setBusy(true);
    try {
      const res = await buildPayload();
      const meta = saveLocalBackup(res.payloadJson, {
        savedAt: Date.now(),
        encrypted: res.encrypted,
        containsSecrets: res.containsSecrets,
        deviceId: res.doc.meta.deviceId,
        sha256: res.doc.meta.contentSha256,
      });
      setLocalMeta(meta);
      onStatus(
        res.encrypted
          ? `Saved encrypted local backup (${res.doc.meta.contentSha256.slice(0, 8)})`
          : `Saved unencrypted local backup without secrets (${res.doc.meta.contentSha256.slice(0, 8)})`,
      );
    } catch (err) {
      onStatus(`Local save failed: ${err instanceof Error ? err.message : String(err)}`);
    } finally {
      setBusy(false);
    }
  };

  const handleRestoreLocal = () => {
    const stored = loadLocalBackup();
    if (!stored) {
      onStatus(t("backup.local_empty"));
      return;
    }
    onLoadBackupPayload(stored.payload, "localStorage");
  };

  const handleDeleteLocal = () => {
    deleteLocalBackup();
    setLocalMeta(null);
    onStatus("Deleted local browser backup");
  };

  const handleStartDeviceFlow = async () => {
    if (pollTimerRef.current !== null) {
      window.clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    setBusy(true);
    try {
      const start = await startWebGistDeviceFlow();
      if (!start.ok || !start.device_code || !start.user_code) {
        onStatus(start.error || "GitHub Device Login unavailable");
        setBusy(false);
        return;
      }
      const uri = start.verification_uri || "https://github.com/login/device";
      setDevicePrompt({ userCode: start.user_code, uri });
      onStatus(`Open ${uri} and enter ${start.user_code}`);
      const intervalMs = Math.max(5, Number(start.interval ?? 5)) * 1000;
      const deadline = Date.now() + Number(start.expires_in ?? 900) * 1000;
      const code = start.device_code;
      const poll = async () => {
        if (!mountedRef.current) return;
        if (Date.now() > deadline) {
          setDevicePrompt(null);
          setBusy(false);
          onStatus("GitHub Device Login expired");
          return;
        }
        try {
          const res = await pollWebGistDeviceFlow(code);
          if (!mountedRef.current) return;
          if (res.ok && res.status === "authorized" && res.access_token) {
            const auth: WebGistAuth = {
              token: res.access_token,
              login: res.user?.login || "github",
              authMode: "device_flow",
            };
            try {
              localStorage.setItem("cevlon_client_gist_auth_v1", JSON.stringify(auth));
            } catch {
              // Keep in-memory session when storage is unavailable
            }
            setGistAuth(auth);
            setDevicePrompt(null);
            setBusy(false);
            onStatus(`Connected GitHub Secret Gist as @${auth.login}`);
            return;
          }
          if (res.status === "authorization_pending" || res.status === "slow_down") {
            const nextDelay = res.status === "slow_down" ? intervalMs + 5000 : intervalMs;
            pollTimerRef.current = window.setTimeout(() => void poll(), nextDelay);
          } else {
            setDevicePrompt(null);
            setBusy(false);
            onStatus(res.error || res.status || "Device Login cancelled");
          }
        } catch (err) {
          setDevicePrompt(null);
          setBusy(false);
          onStatus(`Device Login error: ${err instanceof Error ? err.message : String(err)}`);
        }
      };
      pollTimerRef.current = window.setTimeout(() => void poll(), intervalMs);
    } catch (err) {
      setBusy(false);
      onStatus(`Device Login error: ${err instanceof Error ? err.message : String(err)}`);
    }
  };

  const handleConnectPat = async () => {
    setBusy(true);
    try {
      const auth = await connectGistWithPat(patInput);
      setGistAuth(auth);
      setPatInput("");
      setShowPat(false);
      onStatus(`Connected GitHub Secret Gist as @${auth.login}`);
    } catch (err) {
      onStatus(`PAT connect failed: ${err instanceof Error ? err.message : String(err)}`);
    } finally {
      setBusy(false);
    }
  };

  const handleSaveToGist = async () => {
    if (!gistAuth) return;
    setBusy(true);
    try {
      const res = await buildPayload();
      const up = await uploadBackupToGist({
        token: gistAuth.token,
        deviceId: getWebDeviceId(),
        platform: res.doc.meta.platform,
        payloadJson: res.payloadJson,
        encrypted: res.encrypted,
        contentSha256: res.doc.meta.contentSha256,
        knownGistId: gistAuth.gistId,
      });
      const updatedAuth: WebGistAuth = { ...gistAuth, gistId: up.gistId };
      setGistAuth(updatedAuth);
      await refreshGistDevices(updatedAuth);
      onStatus(`Saved ${res.encrypted ? "encrypted" : "unencrypted"} backup to Secret Gist (${up.fileName})`);
    } catch (err) {
      onStatus(`Gist upload failed: ${err instanceof Error ? err.message : String(err)}`);
    } finally {
      setBusy(false);
    }
  };

  const handleRestoreFromGist = async (fileName: string) => {
    if (!gistAuth) return;
    setBusy(true);
    try {
      const raw = await downloadGistDeviceBackup(gistAuth.token, fileName, gistAuth.gistId);
      onLoadBackupPayload(raw, `GitHub Gist (${fileName})`);
    } catch (err) {
      onStatus(`Gist restore failed: ${err instanceof Error ? err.message : String(err)}`);
    } finally {
      setBusy(false);
    }
  };

  const handleDisconnectGist = () => {
    if (pollTimerRef.current !== null) window.clearTimeout(pollTimerRef.current);
    clearGistAuth();
    setGistAuth(null);
    setGistDevices([]);
    setDevicePrompt(null);
    onStatus("Disconnected GitHub Gist");
  };

  return (
    <div data-testid="client-only-backup-section" className="space-y-3 border-t border-border/60 pt-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 className="text-xs font-semibold text-text">{t("backup.client_only_title")}</h3>
          <p className="text-[11px] text-text-muted">{t("backup.client_only_subtitle")}</p>
        </div>
        <span
          className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[10px] font-semibold ${
            isEncrypted
              ? "bg-ok-soft text-ok"
              : isShortPw
                ? "bg-danger-soft text-danger"
                : "bg-surface-2 text-text-muted"
          }`}
        >
          {isEncrypted ? <Lock className="h-3 w-3" aria-hidden="true" /> : <LockOpen className="h-3 w-3" aria-hidden="true" />}
          {isEncrypted
            ? t("backup.mode_encrypted")
            : isShortPw
              ? t("backup.mode_short_passphrase")
              : t("backup.mode_unencrypted")}
        </span>
      </div>

      {/* Local Storage Snapshot */}
      <div className="space-y-2 rounded-2xl border border-border/70 bg-bg/50 p-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="inline-flex items-center gap-1.5 text-xs font-medium text-text">
            <HardDrive className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            {t("backup.local_title")}
          </span>
          {localMeta && (
            <span className="text-[10px] text-text-muted">
              {new Date(localMeta.savedAt).toLocaleString()} · {localMeta.encrypted ? "AES-256" : "No secrets"} · {localMeta.sizeBytes} B
            </span>
          )}
        </div>
        {!localMeta && <p className="text-[11px] text-text-muted">{t("backup.local_empty")}</p>}
        <div className="flex flex-wrap gap-2">
          <button type="button" disabled={busy} onClick={() => void handleSaveLocal()} className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2 disabled:opacity-50">
            {t("backup.local_save")}
          </button>
          <button type="button" disabled={busy || !localMeta} onClick={handleRestoreLocal} className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2 disabled:opacity-50">
            {t("backup.local_restore")}
          </button>
          {localMeta && (
            <button type="button" disabled={busy} onClick={handleDeleteLocal} className="inline-flex items-center gap-1 rounded-xl border border-danger/40 px-3 py-1.5 text-xs text-danger hover:bg-danger-soft disabled:opacity-50">
              <Trash2 className="h-3 w-3" aria-hidden="true" />
              {t("backup.local_delete")}
            </button>
          )}
        </div>
      </div>

      {/* GitHub Secret Gist */}
      <div className="space-y-2 rounded-2xl border border-border/70 bg-bg/50 p-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="inline-flex items-center gap-1.5 text-xs font-medium text-text">
            <Github className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            {t("backup.gist_title")}
          </span>
          {gistAuth && (
            <span className="text-[10px] text-ok">
              @{gistAuth.login} {gistAuth.gistId ? `· ${gistAuth.gistId.slice(0, 8)}` : ""}
            </span>
          )}
        </div>

        {!gistAuth ? (
          <div className="space-y-2">
            <div className="flex flex-wrap gap-2">
              <button type="button" disabled={busy} onClick={() => void handleStartDeviceFlow()} className="inline-flex items-center gap-1.5 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
                <Github className="h-3.5 w-3.5" aria-hidden="true" />
                {t("backup.gist_device_login")}
              </button>
              <button type="button" onClick={() => setShowPat((v) => !v)} className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2">
                <KeyRound className="h-3.5 w-3.5" aria-hidden="true" />
                {t("backup.gist_pat_toggle")}
              </button>
            </div>
            {devicePrompt && (
              <div className="rounded-xl border border-accent/40 bg-bg/80 p-2.5 text-xs">
                <div className="font-mono text-base font-bold text-accent-text">{devicePrompt.userCode}</div>
                <a href={devicePrompt.uri} target="_blank" rel="noopener noreferrer" className="text-accent-text underline">
                  {devicePrompt.uri}
                </a>
              </div>
            )}
            {showPat && (
              <div className="flex flex-wrap gap-2">
                <input
                  type="password"
                  value={patInput}
                  onChange={(e) => setPatInput(e.target.value)}
                  placeholder={t("backup.gist_pat_placeholder")}
                  aria-label={t("backup.gist_pat_placeholder")}
                  className="min-w-[180px] flex-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
                />
                <button type="button" disabled={busy || !patInput.trim()} onClick={() => void handleConnectPat()} className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2 disabled:opacity-50">
                  {t("backup.gist_pat_connect")}
                </button>
              </div>
            )}
          </div>
        ) : (
          <div className="space-y-2">
            <div className="flex flex-wrap gap-2">
              <button type="button" disabled={busy} onClick={() => void handleSaveToGist()} className="rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
                {t("backup.gist_save")}
              </button>
              <button type="button" disabled={busy} onClick={() => void refreshGistDevices()} className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2 disabled:opacity-50">
                <RefreshCw className="h-3 w-3" aria-hidden="true" />
                {t("backup.gist_refresh")}
              </button>
              <button type="button" onClick={handleDisconnectGist} className="inline-flex items-center gap-1 rounded-xl border border-danger/40 px-3 py-1.5 text-xs text-danger hover:bg-danger-soft">
                <Unlink className="h-3 w-3" aria-hidden="true" />
                {t("backup.gist_disconnect")}
              </button>
            </div>
            {gistDevices.length === 0 ? (
              <p className="text-[11px] text-text-muted">{t("backup.gist_empty")}</p>
            ) : (
              <div className="space-y-1">
                {gistDevices.map((d) => (
                  <div key={d.fileName} className="flex items-center justify-between rounded-xl border border-border/50 bg-bg/40 px-2.5 py-1.5 text-xs">
                    <span className="inline-flex items-center gap-1.5 text-text">
                      {d.encrypted ? <Lock className="h-3 w-3 text-ok" aria-hidden="true" /> : <LockOpen className="h-3 w-3 text-text-muted" aria-hidden="true" />}
                      {d.deviceId} <span className="text-text-muted">({d.platform})</span>
                    </span>
                    <button type="button" disabled={busy} onClick={() => void handleRestoreFromGist(d.fileName)} className="text-accent-text hover:underline disabled:opacity-50">
                      {t("backup.gist_restore")}
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
