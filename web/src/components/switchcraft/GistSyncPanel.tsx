// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { CloudDownload, CloudUpload } from "lucide-react";
import { useI18n } from "../../i18n";
import { fetchGistSyncStatus, pullGistSync, pushGistSync } from "../../lib/switchcraftApi";

export interface GistSyncPanelProps {
  disabled?: boolean;
}

export function GistSyncPanel({ disabled = false }: GistSyncPanelProps) {
  const { t } = useI18n();
  const [configured, setConfigured] = useState(false);
  const [token, setToken] = useState("");
  const [gistId, setGistId] = useState("");
  const [status, setStatus] = useState<string | null>(null);
  const [isError, setIsError] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (disabled) return;
    void fetchGistSyncStatus()
      .then((res) => setConfigured(Boolean(res.configured)))
      .catch(() => setConfigured(false));
  }, [disabled]);

  const runAction = async (mode: "push" | "pull") => {
    setBusy(true);
    setStatus(null);
    setIsError(false);
    try {
      const res = mode === "push"
        ? await pushGistSync(token || undefined, gistId || undefined)
        : await pullGistSync(token || undefined, gistId || undefined);
      if (res.gist_id) setGistId(res.gist_id);
      setStatus(res.ok ? `${mode.toUpperCase()} OK (${res.gist_id ?? ""})` : res.error ?? t("common.error"));
      setIsError(!res.ok);
    } catch {
      setStatus(t("common.error"));
      setIsError(true);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="rounded-2xl border border-border bg-surface/70 p-4 space-y-3">
      <div className="flex items-center justify-between">
        <span className="text-xs font-semibold text-text">{t("switchcraft.gist_sync_title")}</span>
        <span className={`rounded-full px-2 py-0.5 text-[10px] font-medium ${configured ? "bg-ok-soft text-ok" : "bg-surface-2 text-text-muted"}`}>
          {configured ? t("switchcraft.gist_configured") : t("switchcraft.gist_pat_optional")}
        </span>
      </div>
      <div className="grid gap-2 sm:grid-cols-2">
        <input
          type="password"
          value={token}
          onChange={(e) => setToken(e.target.value)}
          placeholder={t("switchcraft.gist_token_placeholder")}
          className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
        />
        <input
          type="text"
          value={gistId}
          onChange={(e) => setGistId(e.target.value)}
          placeholder={t("switchcraft.gist_id_placeholder")}
          className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
        />
      </div>
      <div className="flex flex-wrap gap-2">
        <button
          type="button"
          disabled={disabled || busy}
          onClick={() => void runAction("push")}
          className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50"
        >
          <CloudUpload className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.gist_push")}
        </button>
        <button
          type="button"
          disabled={disabled || busy}
          onClick={() => void runAction("pull")}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-semibold text-text disabled:opacity-50"
        >
          <CloudDownload className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.gist_pull")}
        </button>
      </div>
      {status && (
        <div className={`rounded-xl px-3 py-1.5 text-xs ${isError ? "bg-danger-soft text-danger" : "bg-ok-soft text-ok"}`}>
          {status}
        </div>
      )}
    </div>
  );
}
