// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { KeyRound, RefreshCw, ShieldCheck, Users } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  fetchDirectoryUsers,
  fetchEntraGroups,
  fetchEntraLicenses,
  fetchEntraUsers,
  runEntraUserAction,
  type EntraGroupItem,
  type EntraLicenseItem,
  type EntraUserItem,
} from "../../lib/switchcraftApi";

export function DirectoryEntraTab({ disabled = false }: { disabled?: boolean }) {
  const { t } = useI18n();
  const [search, setSearch] = useState("");
  const [entraUsers, setEntraUsers] = useState<EntraUserItem[]>([]);
  const [entraGroups, setEntraGroups] = useState<EntraGroupItem[]>([]);
  const [licenses, setLicenses] = useState<EntraLicenseItem[]>([]);
  const [dirUsers, setDirUsers] = useState<Array<{ dn?: string; attrs?: Record<string, unknown> }>>([]);
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  const loadEntra = async () => {
    if (disabled) return;
    setBusy(true);
    setStatus("");
    try {
      const [uRes, gRes, lRes] = await Promise.all([
        fetchEntraUsers(search),
        fetchEntraGroups(),
        fetchEntraLicenses().catch(() => ({ ok: false, licenses: [] })),
      ]);
      setEntraUsers(uRes.users ?? []);
      setEntraGroups(gRes.groups ?? []);
      setLicenses(lRes.licenses ?? []);
      setStatus(`${uRes.users?.length ?? 0} ${t("switchcraft.entra_users_label")} · ${gRes.groups?.length ?? 0} ${t("switchcraft.groups_label")}`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const loadDirectory = async () => {
    if (disabled) return;
    setBusy(true);
    setStatus("");
    try {
      const res = await fetchDirectoryUsers(search);
      setDirUsers(res.users ?? []);
      setStatus(`${res.users?.length ?? 0} ${t("switchcraft.ad_users_label")} (${res.mode ?? "directory"})`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const toggleUser = async (userId: string, enable: boolean) => {
    if (disabled) return;
    try {
      await runEntraUserAction(userId, enable ? "enable" : "disable");
      setEntraUsers((prev) => prev.map((u) => (u.id === userId ? { ...u, accountEnabled: enable } : u)));
      setStatus(`${enable ? t("switchcraft.enable_user") : t("switchcraft.disable_user")}: ${userId}`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    }
  };

  const revokeSessions = async (userId: string) => {
    if (disabled) return;
    try {
      await runEntraUserAction(userId, "revoke_sessions");
      setStatus(`${t("switchcraft.sessions_revoked")}: ${userId}`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-2">
        <input
          type="text"
          value={search}
          disabled={disabled}
          onChange={(e) => setSearch(e.target.value)}
          placeholder={t("switchcraft.directory_search_placeholder")}
          className="min-h-[40px] flex-1 rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 text-xs text-[var(--faserf-text)] disabled:opacity-50"
        />
        <button
          type="button"
          onClick={() => void loadEntra()}
          disabled={disabled || busy}
          className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
        >
          <ShieldCheck className="h-3.5 w-3.5" aria-hidden="true" /> {t("switchcraft.query_entra")}
        </button>
        <button
          type="button"
          onClick={() => void loadDirectory()}
          disabled={disabled || busy}
          className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-4 text-xs font-medium text-[var(--faserf-text)] disabled:opacity-50"
        >
          <Users className="h-3.5 w-3.5" aria-hidden="true" /> {t("switchcraft.query_ad")}
        </button>
        {busy && <RefreshCw className="h-4 w-4 text-[var(--faserf-accent)] faserf-nonlinear-spin" aria-hidden="true" />}
      </div>

      {status && (
        <div className="rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 py-2 text-xs text-[var(--faserf-text)]" role="status">
          {status}
        </div>
      )}

      <div className="grid gap-3 md:grid-cols-2">
        <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
          <div className="text-xs font-semibold text-[var(--faserf-text)]">
            {t("switchcraft.entra_users_label")} ({entraUsers.length})
          </div>
          {entraUsers.length === 0 ? (
            <p className="text-xs text-[var(--faserf-text-muted)]">{t("switchcraft.none_loaded")}</p>
          ) : (
            entraUsers.map((u) => (
              <div key={u.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--faserf-border)] px-3 py-2 text-xs">
                <div className="min-w-0">
                  <div className="truncate font-medium text-[var(--faserf-text)]">{u.displayName || u.id}</div>
                  <div className="truncate text-[var(--faserf-text-muted)]">{u.userPrincipalName}</div>
                </div>
                <div className="flex shrink-0 items-center gap-1.5">
                  <button
                    type="button"
                    disabled={disabled}
                    onClick={() => void revokeSessions(u.id)}
                    aria-label={t("switchcraft.revoke_sessions")}
                    className="rounded-full border border-[var(--faserf-border)] px-2 py-1 text-[11px] text-[var(--faserf-text)] disabled:opacity-50"
                  >
                    <KeyRound className="h-3 w-3" aria-hidden="true" />
                  </button>
                  <button
                    type="button"
                    disabled={disabled}
                    onClick={() => void toggleUser(u.id, !u.accountEnabled)}
                    className="rounded-full border border-[var(--faserf-border)] px-2.5 py-1 text-[11px] font-medium text-[var(--faserf-text)] disabled:opacity-50"
                  >
                    {u.accountEnabled ? t("switchcraft.disable_user") : t("switchcraft.enable_user")}
                  </button>
                </div>
              </div>
            ))
          )}
        </div>

        <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
          <div className="text-xs font-semibold text-[var(--faserf-text)]">
            {t("switchcraft.groups_label")} ({entraGroups.length}) · {t("switchcraft.licenses_label")} ({licenses.length}) · {t("switchcraft.ad_users_label")} ({dirUsers.length})
          </div>
          {entraGroups.map((g) => (
            <div key={g.id} className="rounded-lg border border-[var(--faserf-border)] px-3 py-1.5 text-xs text-[var(--faserf-text)]">
              {g.displayName || g.id}
            </div>
          ))}
          {licenses.map((lic) => (
            <div key={lic.skuId} className="flex justify-between rounded-lg bg-bg/50 px-3 py-1.5 font-mono text-[11px] text-[var(--faserf-text)]">
              <span>{lic.skuPartNumber || lic.skuId}</span>
              <span className="text-[var(--faserf-text-muted)]">{lic.consumedUnits ?? 0}/{lic.prepaidUnits?.enabled ?? 0}</span>
            </div>
          ))}
          {dirUsers.map((u, idx) => (
            <div key={`${u.dn ?? idx}`} className="truncate rounded-lg border border-[var(--faserf-border)] px-3 py-1.5 text-xs text-[var(--faserf-text-muted)]">
              {u.dn || JSON.stringify(u.attrs ?? {})}
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
