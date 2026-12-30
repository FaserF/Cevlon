// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { FileCode2, GitMerge, Link2, ShieldCheck, Trash2, UploadCloud, Users } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  addIntuneSupersedence,
  assignIntuneApp,
  createIntuneScript,
  deleteIntuneApp,
  deleteIntuneAppAssignment,
  deleteIntuneScript,
  fetchGithubScripts,
  fetchIntuneAppAssignments,
  fetchIntuneApps,
  fetchIntunePermissions,
  fetchIntuneScripts,
  uploadIntuneApp,
  type IntuneAppItem,
  type IntuneAssignmentItem,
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
  const [parentAppId, setParentAppId] = useState("");
  const [activeAppId, setActiveAppId] = useState<string | null>(null);
  const [assignments, setAssignments] = useState<IntuneAssignmentItem[]>([]);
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

  const showErr = (err?: unknown) => {
    setIsError(true);
    setStatus(err instanceof Error && err.message ? err.message : t("common.error"));
  };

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
    } catch (err) {
      showErr(err);
    }
  };

  const handleLoadAssignments = async (appId: string) => {
    setActiveAppId(appId);
    try {
      setAssignments(await fetchIntuneAppAssignments(appId));
    } catch (err) {
      showErr(err);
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
    } catch (err) {
      showErr(err);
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
          <span className="text-text-muted">{perms.roles.length > 0 ? perms.roles.join(", ") : t("switchcraft.intune_perms_none")}</span>
        </div>
      )}
      {status && (
        <div role="status" className={`rounded-xl px-3 py-2 text-xs ${isError ? "bg-danger-soft text-danger" : "bg-ok-soft text-ok"}`}>
          {status}
        </div>
      )}

      <div className="space-y-3 rounded-2xl border border-border bg-surface/70 p-4">
        <h3 className="flex items-center gap-2 text-xs font-semibold text-text">
          <UploadCloud className="h-4 w-4 text-accent-text" aria-hidden="true" />
          {t("switchcraft.intune_upload_title")}
        </h3>
        <div className="grid gap-2 sm:grid-cols-3">
          <input type="text" value={displayName} onChange={(e) => setDisplayName(e.target.value)} placeholder={t("switchcraft.app_name_placeholder")} className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text" />
          <input type="file" onChange={(e) => setFile(e.target.files?.[0] ?? null)} className="text-xs text-text-muted" />
          <button type="button" disabled={disabled || !file} onClick={() => void handleUpload()} className="rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
            {t("switchcraft.intune_upload_btn")}
          </button>
        </div>
      </div>

      <div className="space-y-2 rounded-2xl border border-border bg-surface/70 p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-xs font-semibold text-text">{t("switchcraft.intune_apps_title")} ({apps.length})</span>
          <div className="flex flex-wrap gap-2">
            <input type="text" value={assignGroupId} onChange={(e) => setAssignGroupId(e.target.value)} placeholder={t("switchcraft.assign_group_id_placeholder")} className="rounded-xl border border-border bg-bg/70 px-2.5 py-1 text-xs text-text" />
            <input type="text" value={parentAppId} onChange={(e) => setParentAppId(e.target.value)} placeholder={t("switchcraft.supersedence_parent_placeholder")} className="rounded-xl border border-border bg-bg/70 px-2.5 py-1 text-xs text-text" />
          </div>
        </div>
        {apps.map((app) => {
          const title = app.display_name || app.displayName || app.id;
          const ver = app.version || app.displayVersion || "";
          return (
            <div key={app.id} className="space-y-2 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <div className="font-medium text-text">{title}</div>
                  <div className="text-[10px] text-text-muted">{ver}</div>
                </div>
                <div className="flex flex-wrap items-center gap-1.5">
                  <button
                    type="button"
                    disabled={disabled}
                    onClick={() => void handleLoadAssignments(app.id)}
                    className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-text disabled:opacity-40"
                  >
                    <Users className="h-3 w-3" aria-hidden="true" />
                    {t("switchcraft.assignments_btn")}
                  </button>
                  <button
                    type="button"
                    disabled={disabled || !assignGroupId.trim()}
                    onClick={() =>
                      void assignIntuneApp(app.id, assignGroupId.trim())
                        .then(() => { setIsError(false); setStatus(t("switchcraft.assigned_ok")); })
                        .catch(showErr)
                    }
                    className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-text disabled:opacity-40"
                  >
                    <Link2 className="h-3 w-3" aria-hidden="true" />
                    {t("switchcraft.assign_btn")}
                  </button>
                  <button
                    type="button"
                    disabled={disabled || !parentAppId.trim()}
                    onClick={() =>
                      void addIntuneSupersedence(app.id, parentAppId.trim())
                        .then(() => { setIsError(false); setStatus(t("switchcraft.supersedence_ok")); })
                        .catch(showErr)
                    }
                    className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-text disabled:opacity-40"
                  >
                    <GitMerge className="h-3 w-3" aria-hidden="true" />
                    {t("switchcraft.supersede_btn")}
                  </button>
                  <button
                    type="button"
                    disabled={disabled}
                    onClick={() => void deleteIntuneApp(app.id).then(load).catch(showErr)}
                    aria-label={t("common.delete")}
                    className="text-text-muted hover:text-danger"
                  >
                    <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                </div>
              </div>
              {activeAppId === app.id && (
                <div className="space-y-1 border-t border-border pt-2">
                  {assignments.length === 0 ? (
                    <span className="text-[11px] text-text-muted">{t("switchcraft.assignments_empty")}</span>
                  ) : (
                    assignments.map((a) => (
                      <div key={a.id} className="flex items-center justify-between rounded bg-surface/60 px-2 py-1 text-[11px]">
                        <span className="font-mono text-text-muted">{a.intent ?? "required"} · {String((a.target as Record<string, unknown> | undefined)?.groupId ?? a.id)}</span>
                        <button
                          type="button"
                          onClick={() => void deleteIntuneAppAssignment(app.id, a.id).then(() => handleLoadAssignments(app.id)).catch(showErr)}
                          className="text-danger hover:underline"
                        >
                          {t("common.delete")}
                        </button>
                      </div>
                    ))
                  )}
                </div>
              )}
            </div>
          );
        })}
      </div>

      <div className="space-y-3 rounded-2xl border border-border bg-surface/70 p-4">
        <div className="flex items-center justify-between">
          <span className="flex items-center gap-2 text-xs font-semibold text-text">
            <FileCode2 className="h-4 w-4 text-accent-text" aria-hidden="true" />
            {t("switchcraft.intune_scripts_title")}
          </span>
          <button type="button" onClick={() => void handleBrowseGithub()} className="rounded-xl border border-border bg-bg/70 px-2.5 py-1 text-[11px] text-text hover:border-accent/40">
            {t("switchcraft.browse_github_scripts")}
          </button>
        </div>
        <div className="grid gap-2">
          <input type="text" value={scriptName} onChange={(e) => setScriptName(e.target.value)} placeholder={t("switchcraft.script_name_placeholder")} className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text" />
          <textarea rows={3} value={scriptBody} onChange={(e) => setScriptBody(e.target.value)} placeholder={t("switchcraft.script_body_placeholder")} className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 font-mono text-xs text-text" />
          <button type="button" disabled={disabled || !scriptName.trim() || !scriptBody.trim()} onClick={() => void handleCreateScript()} className="w-fit rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
            {t("switchcraft.script_upload_btn")}
          </button>
        </div>
        {scripts.map((s) => (
          <div key={s.id} className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs">
            <span className="text-text">{s.display_name || s.displayName || s.id}</span>
            <button type="button" disabled={disabled} aria-label={`Delete script ${s.display_name || s.displayName || s.id}`} onClick={() => void deleteIntuneScript(s.id).then(load).catch(showErr)} className="text-text-muted hover:text-danger">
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
