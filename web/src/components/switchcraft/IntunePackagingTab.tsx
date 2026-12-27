// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { FileCode2, Link2, ShieldCheck, Trash2, UploadCloud } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  assignIntuneApp,
  createIntuneScript,
  deleteIntuneApp,
  deleteIntuneScript,
  fetchGithubScripts,
  fetchIntuneApps,
  fetchIntunePermissions,
  fetchIntuneScripts,
  uploadIntuneApp,
  type IntuneAppItem,
  type IntunePermissionCheck,
  type IntuneScriptItem,
} from "../../lib/switchcraftApi";

export interface IntunePackagingTabProps {
  disabled?: boolean;
}

export function IntunePackagingTab({ disabled = false }: IntunePackagingTabProps) {
  const { t } = useI18n();
  const [apps, setApps] = useState<IntuneAppItem[]>([]);
  const [scripts, setScripts] = useState<IntuneScriptItem[]>([]);
  const [ghScripts, setGhScripts] = useState<Array<Record<string, unknown>>>([]);
  const [perms, setPerms] = useState<IntunePermissionCheck | null>(null);
  const [displayName, setDisplayName] = useState("");
  const [file, setFile] = useState<File | null>(null);
  const [assignGroupId, setAssignGroupId] = useState("");
  const [scriptName, setScriptName] = useState("");
  const [scriptBody, setScriptBody] = useState("");
  const [status, setStatus] = useState<string | null>(null);
  const [isError, setIsError] = useState(false);

  const load = useCallback(async () => {
    if (disabled) return;
    try {
      const [appList, scrList, permRes] = await Promise.all([
        fetchIntuneApps(),
        fetchIntuneScripts("powershell"),
        fetchIntunePermissions().catch(() => null),
      ]);
      setApps(appList);
      setScripts(scrList);
      setPerms(permRes);
    } catch {
      setIsError(true);
      setStatus(t("switchcraft.intune_creds_missing"));
    }
  }, [disabled, t]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleUpload = async () => {
    if (!file) return;
    const form = new FormData();
    form.append("file", file);
    form.append("app_info", JSON.stringify({ displayName: displayName || file.name }));
    try {
      await uploadIntuneApp(form);
      setIsError(false);
      setStatus(t("switchcraft.intune_upload_ok"));
      await load();
    } catch {
      setIsError(true);
      setStatus(t("common.error"));
    }
  };

  const handleCreateScript = async () => {
    if (!scriptName.trim() || !scriptBody.trim()) return;
    try {
      await createIntuneScript({ kind: "powershell", name: scriptName.trim(), script_content: scriptBody });
      setScriptName("");
      setScriptBody("");
      setIsError(false);
      setStatus(t("switchcraft.script_uploaded"));
      await load();
    } catch {
      setIsError(true);
      setStatus(t("common.error"));
    }
  };

  const handleBrowseGithub = async () => {
    try {
      setGhScripts(await fetchGithubScripts("FaserF/SwitchCraft", "scripts"));
    } catch {
      setGhScripts([]);
    }
  };

  return (
    <div className="space-y-4">
      {perms && (
        <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-surface/60 px-3 py-2 text-xs">
          <ShieldCheck className={`h-4 w-4 ${perms.missing_recommended.length === 0 ? "text-ok" : "text-warn"}`} aria-hidden="true" />
          <span className="text-text">{t("switchcraft.intune_perms_label")}:</span>
          <span className="text-text-muted">
            {perms.roles.length > 0 ? perms.roles.join(", ") : t("switchcraft.intune_perms_none")}
          </span>
        </div>
      )}
      {status && (
        <div className={`rounded-xl px-3 py-2 text-xs ${isError ? "bg-danger-soft text-danger" : "bg-ok-soft text-ok"}`}>
          {status}
        </div>
      )}

      <div className="rounded-2xl border border-border bg-surface/70 p-4 space-y-3">
        <h3 className="flex items-center gap-2 text-xs font-semibold text-text">
          <UploadCloud className="h-4 w-4 text-accent-text" aria-hidden="true" />
          {t("switchcraft.intune_upload_title")}
        </h3>
        <div className="grid gap-2 sm:grid-cols-3">
          <input
            type="text"
            value={displayName}
            onChange={(e) => setDisplayName(e.target.value)}
            placeholder={t("switchcraft.app_name_placeholder")}
            className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
          />
          <input type="file" onChange={(e) => setFile(e.target.files?.[0] ?? null)} className="text-xs text-text-muted" />
          <button
            type="button"
            disabled={disabled || !file}
            onClick={() => void handleUpload()}
            className="rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50"
          >
            {t("switchcraft.intune_upload_btn")}
          </button>
        </div>
      </div>

      <div className="rounded-2xl border border-border bg-surface/70 p-4 space-y-2">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold text-text">{t("switchcraft.intune_apps_title")}</span>
          <input
            type="text"
            value={assignGroupId}
            onChange={(e) => setAssignGroupId(e.target.value)}
            placeholder={t("switchcraft.assign_group_id_placeholder")}
            className="rounded-xl border border-border bg-bg/70 px-2.5 py-1 text-xs text-text"
          />
        </div>
        {apps.map((app) => (
          <div key={app.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
            <div>
              <div className="font-medium text-text">{app.display_name}</div>
              <div className="text-[10px] text-text-muted">{app.version ?? ""}</div>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                disabled={!assignGroupId.trim()}
                onClick={() => void assignIntuneApp(app.id, assignGroupId.trim()).then(() => setStatus("Assigned"))}
                className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-text disabled:opacity-40"
              >
                <Link2 className="h-3 w-3" aria-hidden="true" />
                {t("switchcraft.assign_btn")}
              </button>
              <button
                type="button"
                onClick={() => void deleteIntuneApp(app.id).then(load)}
                aria-label={t("common.delete")}
                className="text-text-muted hover:text-danger"
              >
                <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
            </div>
          </div>
        ))}
      </div>

      <div className="rounded-2xl border border-border bg-surface/70 p-4 space-y-3">
        <div className="flex items-center justify-between">
          <span className="flex items-center gap-2 text-xs font-semibold text-text">
            <FileCode2 className="h-4 w-4 text-accent-text" aria-hidden="true" />
            {t("switchcraft.intune_scripts_title")}
          </span>
          <button
            type="button"
            onClick={() => void handleBrowseGithub()}
            className="rounded-xl border border-border bg-bg/70 px-2.5 py-1 text-[11px] text-text hover:border-accent/40"
          >
            {t("switchcraft.browse_github_scripts")}
          </button>
        </div>
        <div className="grid gap-2">
          <input
            type="text"
            value={scriptName}
            onChange={(e) => setScriptName(e.target.value)}
            placeholder={t("switchcraft.script_name_placeholder")}
            className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
          />
          <textarea
            rows={3}
            value={scriptBody}
            onChange={(e) => setScriptBody(e.target.value)}
            placeholder={t("switchcraft.script_body_placeholder")}
            className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 font-mono text-xs text-text"
          />
          <button
            type="button"
            disabled={disabled || !scriptName.trim() || !scriptBody.trim()}
            onClick={() => void handleCreateScript()}
            className="w-fit rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50"
          >
            {t("switchcraft.script_upload_btn")}
          </button>
        </div>
        {scripts.map((s) => (
          <div key={s.id} className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs">
            <span className="text-text">{s.display_name}</span>
            <button type="button" onClick={() => void deleteIntuneScript(s.id).then(load)} className="text-text-muted hover:text-danger">
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
            </button>
          </div>
        ))}
        {ghScripts.length > 0 && (
          <div className="space-y-1 pt-2">
            {ghScripts.map((gs) => (
              <div key={String(gs.path)} className="flex items-center justify-between rounded-lg bg-bg/50 px-2.5 py-1 text-[11px] text-text-muted">
                <span>{String(gs.name)}</span>
                <a href={String(gs.html_url ?? "")} target="_blank" rel="noreferrer" className="text-accent-text hover:underline">GitHub</a>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
