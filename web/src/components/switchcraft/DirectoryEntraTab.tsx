// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { RefreshCw, ShieldCheck, Users } from "lucide-react";
import {
  fetchDirectoryUsers,
  fetchEntraGroups,
  fetchEntraUsers,
  runEntraUserAction,
} from "../../lib/switchcraftApi";

export function DirectoryEntraTab() {
  const [search, setSearch] = useState("");
  const [entraUsers, setEntraUsers] = useState<Array<{ id: string; displayName?: string; userPrincipalName?: string; accountEnabled?: boolean }>>([]);
  const [entraGroups, setEntraGroups] = useState<Array<{ id: string; displayName?: string }>>([]);
  const [dirUsers, setDirUsers] = useState<Array<{ dn?: string; attrs?: Record<string, unknown> }>>([]);
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  const loadEntra = async () => {
    setBusy(true);
    setStatus("");
    try {
      const [uRes, gRes] = await Promise.all([fetchEntraUsers(search), fetchEntraGroups()]);
      setEntraUsers(uRes.users ?? []);
      setEntraGroups(gRes.groups ?? []);
      setStatus(`Loaded ${uRes.users?.length ?? 0} Entra users and ${gRes.groups?.length ?? 0} groups.`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : "Entra ID request failed");
    } finally {
      setBusy(false);
    }
  };

  const loadDirectory = async () => {
    setBusy(true);
    setStatus("");
    try {
      const res = await fetchDirectoryUsers(search);
      setDirUsers(res.users ?? []);
      setStatus(`Loaded ${res.users?.length ?? 0} AD/LDAP users (${res.mode ?? "directory"}).`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : "Directory request failed");
    } finally {
      setBusy(false);
    }
  };

  const toggleUser = async (userId: string, enable: boolean) => {
    try {
      await runEntraUserAction(userId, enable ? "enable" : "disable");
      setStatus(`${enable ? "Enabled" : "Disabled"} Entra user ${userId}.`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : "Action failed");
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-2">
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search user or group..."
          className="min-h-[40px] flex-1 rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 text-xs text-[var(--faserf-text)]"
        />
        <button
          type="button"
          onClick={() => void loadEntra()}
          disabled={busy}
          className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
        >
          <ShieldCheck className="h-3.5 w-3.5" /> Query Entra ID
        </button>
        <button
          type="button"
          onClick={() => void loadDirectory()}
          disabled={busy}
          className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-4 text-xs font-medium text-[var(--faserf-text)] disabled:opacity-50"
        >
          <Users className="h-3.5 w-3.5" /> Query AD / LDAP
        </button>
        {busy && <RefreshCw className="h-4 w-4 text-[var(--faserf-accent)] faserf-nonlinear-spin" />}
      </div>

      {status && (
        <div className="rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 py-2 text-xs text-[var(--faserf-text)]" role="status">
          {status}
        </div>
      )}

      <div className="grid gap-3 md:grid-cols-2">
        <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
          <div className="text-xs font-semibold text-[var(--faserf-text)]">Entra ID Users ({entraUsers.length})</div>
          {entraUsers.length === 0 ? (
            <p className="text-xs text-[var(--faserf-text-muted)]">No users loaded yet.</p>
          ) : (
            entraUsers.map((u) => (
              <div key={u.id} className="flex items-center justify-between gap-2 rounded-lg border border-[var(--faserf-border)] px-3 py-2 text-xs">
                <div className="min-w-0">
                  <div className="truncate font-medium text-[var(--faserf-text)]">{u.displayName || u.id}</div>
                  <div className="truncate text-[var(--faserf-text-muted)]">{u.userPrincipalName}</div>
                </div>
                <button
                  type="button"
                  onClick={() => void toggleUser(u.id, !u.accountEnabled)}
                  className="shrink-0 rounded-full border border-[var(--faserf-border)] px-2.5 py-1 text-[11px] font-medium text-[var(--faserf-text)]"
                >
                  {u.accountEnabled ? "Disable" : "Enable"}
                </button>
              </div>
            ))
          )}
        </div>

        <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
          <div className="text-xs font-semibold text-[var(--faserf-text)]">
            Groups ({entraGroups.length}) · AD Users ({dirUsers.length})
          </div>
          {entraGroups.map((g) => (
            <div key={g.id} className="rounded-lg border border-[var(--faserf-border)] px-3 py-1.5 text-xs text-[var(--faserf-text)]">
              {g.displayName || g.id}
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
