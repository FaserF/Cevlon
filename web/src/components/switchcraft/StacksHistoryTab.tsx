// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Download, Play, Plus, Search, Share2, Trash2 } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  buildCommunityContribution,
  clearSwitchCraftHistory,
  deleteHistoryItem,
  deleteLibraryItem,
  deleteSwitchCraftStack,
  deploySwitchCraftStack,
  downloadSwitchCraftFile,
  downloadTextFile,
  fetchHistory,
  fetchLibrary,
  fetchStacks,
  formatSwitchCraftTime,
  saveLibraryItem,
  saveSwitchCraftStack,
  searchCommunitySwitches,
  type CommunitySwitchEntry,
  type SwitchCraftHistoryItem,
  type SwitchCraftLibraryItem,
  type SwitchCraftStack,
} from "../../lib/switchcraftApi";
import { GistSyncPanel } from "./GistSyncPanel";

export function StacksHistoryTab({ disabled = false }: { disabled?: boolean }) {
  const { t } = useI18n();
  const [stacks, setStacks] = useState<SwitchCraftStack[]>([]);
  const [library, setLibrary] = useState<SwitchCraftLibraryItem[]>([]);
  const [history, setHistory] = useState<SwitchCraftHistoryItem[]>([]);
  const [switches, setSwitches] = useState<CommunitySwitchEntry[]>([]);
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [appIdsRaw, setAppIdsRaw] = useState("");
  const [libName, setLibName] = useState("");
  const [libType, setLibType] = useState("MSI");
  const [libSwitch, setLibSwitch] = useState("");
  const [switchQuery, setSwitchQuery] = useState("");
  const [deployedScript, setDeployedScript] = useState<{ filename: string; script: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    setBusy(true);
    try {
      const [s, l, h] = await Promise.all([fetchStacks(), fetchLibrary(), fetchHistory()]);
      setStacks(s);
      setLibrary(l);
      setHistory(h);
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  }, [t]);

  useEffect(() => {
    if (disabled) return;
    void load();
  }, [disabled, load]);

  const handleSaveStack = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim() || disabled) return;
    const app_ids = appIdsRaw.split(",").map((s) => s.trim()).filter(Boolean);
    setBusy(true);
    try {
      const created = await saveSwitchCraftStack({ name: name.trim(), description: description.trim() || undefined, app_ids });
      setStacks((prev) => [created, ...prev]);
      setName("");
      setDescription("");
      setAppIdsRaw("");
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleDeployStack = async (stackId: string) => {
    setBusy(true);
    try {
      const res = await deploySwitchCraftStack(stackId, "script");
      const script = String(res.script ?? "");
      const filename = String(res.filename ?? `deploy-${stackId}.ps1`);
      if (script) {
        setDeployedScript({ filename, script });
        setNotice(`${t("switchcraft.deploy_ready")}: ${filename}`);
      } else {
        setNotice(t("switchcraft.deploy_ready"));
      }
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleContribute = async (item: SwitchCraftLibraryItem) => {
    try {
      const res = await buildCommunityContribution({
        app_name: item.name,
        installer_type: item.installer_type ?? "exe",
        silent_switch: item.silent_install ?? "",
      });
      if (res.issue_url) window.open(res.issue_url, "_blank", "noreferrer");
      setNotice(t("switchcraft.contribute_ready"));
    } catch {
      setNotice(t("common.error"));
    }
  };

  const handleDeleteStack = async (id: string) => {
    setBusy(true);
    try {
      await deleteSwitchCraftStack(id);
      setStacks((prev) => prev.filter((s) => s.id !== id));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleSaveLib = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!libName.trim() || disabled) return;
    setBusy(true);
    try {
      const created = await saveLibraryItem({ name: libName.trim(), installer_type: libType, silent_install: libSwitch.trim() || undefined });
      setLibrary((prev) => [created, ...prev]);
      setLibName("");
      setLibSwitch("");
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleSearchSwitches = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    try {
      setSwitches(await searchCommunitySwitches(switchQuery));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const inputCls = "rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text";

  return (
    <div className="space-y-4">
      <form onSubmit={(e) => void handleSaveStack(e)} className="space-y-2.5 rounded-2xl border border-border bg-surface/50 p-4">
        <h3 className="text-xs font-semibold text-text">{t("switchcraft.stacks_create")}</h3>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
          <input value={name} onChange={(e) => setName(e.target.value)} disabled={disabled} placeholder={t("switchcraft.stack_name")} className={inputCls} />
          <input value={appIdsRaw} onChange={(e) => setAppIdsRaw(e.target.value)} disabled={disabled} placeholder="7zip.7zip, Mozilla.Firefox" className={`${inputCls} font-mono`} />
          <input value={description} onChange={(e) => setDescription(e.target.value)} disabled={disabled} placeholder={t("switchcraft.stack_desc")} className={inputCls} />
        </div>
        <button type="submit" disabled={disabled || busy || !name.trim()} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3.5 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
          <Plus className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.add")}
        </button>
      </form>

      {notice && <p role="status" className="text-xs font-medium text-accent-text">{notice}</p>}

      {deployedScript && (
        <div className="space-y-2 rounded-2xl border border-ok/30 bg-ok-soft p-3 text-xs">
          <div className="flex items-center justify-between gap-2">
            <span className="font-mono font-semibold text-ok">{deployedScript.filename}</span>
            <button type="button" onClick={() => downloadTextFile(deployedScript.filename, deployedScript.script, "text/plain;charset=utf-8")} className="inline-flex items-center gap-1 rounded-lg bg-ok px-2.5 py-1 font-semibold text-on-accent">
              <Download className="h-3 w-3" aria-hidden="true" />
              {t("switchcraft.download")}
            </button>
          </div>
          <pre className="max-h-40 overflow-auto rounded-lg bg-bg/70 p-2 font-mono text-[11px] text-text">{deployedScript.script}</pre>
        </div>
      )}

      <section className="space-y-2">
        <h3 className="text-xs font-semibold text-text">{t("switchcraft.stacks_list")} ({stacks.length})</h3>
        {stacks.length === 0 ? (
          <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
        ) : (
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {stacks.map((s) => {
              const appIds = Array.isArray(s.app_ids) ? s.app_ids : [];
              return (
                <div key={s.id} className="flex items-start justify-between gap-2 rounded-xl border border-border bg-surface/50 p-3">
                  <div className="min-w-0">
                    <div className="truncate text-xs font-semibold text-text">{s.name}</div>
                    {s.description && <p className="text-[11px] text-text-muted">{s.description}</p>}
                    <div className="mt-1.5 flex flex-wrap gap-1">
                      {appIds.map((id) => (
                        <span key={id} className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">{id}</span>
                      ))}
                    </div>
                  </div>
                  <div className="flex shrink-0 gap-1">
                    <button type="button" disabled={disabled || busy} onClick={() => void handleDeployStack(s.id)} aria-label={`${t("switchcraft.deploy_stack")} ${s.name}`} className="inline-flex items-center gap-1 rounded-lg bg-accent px-2 py-1 text-[10px] font-semibold text-on-accent disabled:opacity-50">
                      <Play className="h-3 w-3" aria-hidden="true" />
                      {t("switchcraft.deploy_btn")}
                    </button>
                    <button type="button" disabled={disabled || busy} onClick={() => void handleDeleteStack(s.id)} aria-label={t("handoff.delete")} className="rounded-lg border border-err/25 bg-err-soft p-1 text-err hover:bg-err/25">
                      <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </section>

      <section className="space-y-2 border-t border-border pt-3">
        <h3 className="text-xs font-semibold text-text">{t("switchcraft.library_title")} ({library.length})</h3>
        <form onSubmit={(e) => void handleSaveLib(e)} className="grid grid-cols-1 gap-2 sm:grid-cols-4">
          <input value={libName} onChange={(e) => setLibName(e.target.value)} disabled={disabled} placeholder={t("switchcraft.library_name")} className={inputCls} />
          <input value={libType} onChange={(e) => setLibType(e.target.value)} disabled={disabled} placeholder="MSI/EXE" className={inputCls} />
          <input value={libSwitch} onChange={(e) => setLibSwitch(e.target.value)} disabled={disabled} placeholder="/qn /norestart" className={`${inputCls} font-mono`} />
          <button type="submit" disabled={disabled || busy || !libName.trim()} className="inline-flex items-center justify-center gap-1 rounded-xl bg-accent px-3 py-2 text-xs font-semibold text-on-accent disabled:opacity-50">
            <Plus className="h-3.5 w-3.5" aria-hidden="true" />
            {t("switchcraft.save")}
          </button>
        </form>
        {library.length > 0 && (
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {library.map((item) => (
              <div key={item.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                <div className="min-w-0">
                  <div className="truncate font-medium text-text">{item.name}</div>
                  <div className="font-mono text-[10px] text-text-muted">{item.installer_type ?? ""} {item.silent_install ?? ""}</div>
                </div>
                <div className="flex items-center gap-1.5">
                  <button type="button" onClick={() => void handleContribute(item)} aria-label={t("switchcraft.contribute_btn")} className="text-accent-text">
                    <Share2 className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                  <button type="button" onClick={() => void deleteLibraryItem(item.id).then(() => setLibrary((prev) => prev.filter((l) => l.id !== item.id))).catch(() => setNotice(t("common.error")))} aria-label={t("common.delete")} className="text-err">
                    <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      <section className="space-y-2 border-t border-border pt-3">
        <h3 className="text-xs font-semibold text-text">{t("switchcraft.community_db_title")}</h3>
        <form onSubmit={(e) => void handleSearchSwitches(e)} className="flex gap-2">
          <input value={switchQuery} onChange={(e) => setSwitchQuery(e.target.value)} disabled={disabled} placeholder={t("switchcraft.community_search_placeholder")} className={`flex-1 ${inputCls}`} />
          <button type="submit" disabled={disabled || busy} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-2 text-xs font-semibold text-on-accent disabled:opacity-50">
            <Search className="h-3.5 w-3.5" aria-hidden="true" />
            {t("switchcraft.search")}
          </button>
        </form>
        {switches.length > 0 && (
          <div className="overflow-x-auto rounded-xl border border-border">
            <table className="w-full text-left text-xs">
              <thead className="bg-surface/70 text-[10px] uppercase text-text-subtle">
                <tr>
                  <th className="px-3 py-2">{t("switchcraft.app_name")}</th>
                  <th className="px-3 py-2">{t("switchcraft.col_type")}</th>
                  <th className="px-3 py-2">{t("switchcraft.silent_install")}</th>
                  <th className="px-3 py-2">{t("switchcraft.silent_uninstall")}</th>
                </tr>
              </thead>
              <tbody>
                {switches.map((sw, idx) => (
                  <tr key={sw.id ?? `${sw.name}-${idx}`} className="border-t border-border bg-bg/50">
                    <td className="px-3 py-2 font-medium text-text">{sw.name}</td>
                    <td className="px-3 py-2 font-mono text-[10px] text-text-muted">{sw.installer_type ?? "-"}</td>
                    <td className="px-3 py-2 font-mono text-[11px] text-accent-text">{sw.silent_install}</td>
                    <td className="px-3 py-2 font-mono text-[11px] text-text-muted">{sw.silent_uninstall ?? "-"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <section className="space-y-2 border-t border-border pt-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.history_list")} ({history.length})</h3>
          <div className="flex gap-2">
            <button
              type="button"
              disabled={disabled}
              onClick={() => void downloadSwitchCraftFile("/api/v1/switchcraft/history/export.csv", "switchcraft-history.csv").catch(() => setNotice(t("common.error")))}
              className="rounded-lg border border-border px-2.5 py-1 text-[11px] text-text hover:bg-surface-2 disabled:opacity-40"
            >
              {t("switchcraft.export_csv")}
            </button>
            <button
              type="button"
              disabled={disabled || history.length === 0}
              onClick={() => void clearSwitchCraftHistory().then(() => setHistory([])).catch(() => setNotice(t("common.error")))}
              className="rounded-lg border border-border px-2.5 py-1 text-[11px] text-danger disabled:opacity-40"
            >
              {t("switchcraft.clear_history")}
            </button>
          </div>
        </div>
        {history.length === 0 ? (
          <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
        ) : (
          <ul className="space-y-1.5">
            {history.map((h) => (
              <li key={h.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                <span className="font-medium text-text">{h.filename}</span>
                <div className="flex items-center gap-2">
                  <span className="rounded bg-accent-soft px-1.5 py-0.5 font-mono text-[10px] text-accent-text">{h.engine}</span>
                  <span className="font-mono text-[10px] text-text-subtle">{formatSwitchCraftTime(h.created_at)}</span>
                  <button type="button" onClick={() => void deleteHistoryItem(h.id).then(() => setHistory((prev) => prev.filter((x) => x.id !== h.id))).catch(() => setNotice(t("common.error")))} aria-label={t("common.delete")} className="text-err">
                    <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      <GistSyncPanel disabled={disabled} />
    </div>
  );
}
