// SPDX-License-Identifier: GPL-3.0-only
import { Clapperboard, RefreshCw, Search, Server } from "lucide-react";
import type { CinemaServer } from "../../media/cinemaApi";

export interface CinemaHubHeaderProps {
  servers: CinemaServer[];
  activeServerId: string;
  loading: boolean;
  configured: boolean | null;
  notice: string | null;
  searchQuery: string;
  searching: boolean;
  onSelectServer: (id: string) => void;
  onRefresh: () => void;
  onSearchQueryChange: (q: string) => void;
  onSearch: (e: React.FormEvent) => void;
}

export function CinemaHubHeader({
  servers,
  activeServerId,
  loading,
  configured,
  notice,
  searchQuery,
  searching,
  onSelectServer,
  onRefresh,
  onSearchQueryChange,
  onSearch,
}: CinemaHubHeaderProps) {
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex min-w-0 flex-1 items-center gap-2">
          <span className="inline-flex shrink-0 items-center gap-1.5 text-sm font-bold text-[var(--faserf-text)]">
            <Clapperboard className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            Cinema Hub
          </span>
          {servers.length > 0 && (
            <div className="flex min-w-0 gap-1.5 overflow-x-auto pb-0.5">
              {servers.map((srv) => {
                const selected = activeServerId ? activeServerId === srv.id : srv.is_primary;
                return (
                  <button
                    key={srv.id}
                    type="button"
                    onClick={() => onSelectServer(srv.id)}
                    className={`inline-flex min-h-[40px] shrink-0 whitespace-nowrap items-center gap-1.5 rounded-full px-3 text-xs font-medium transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${
                      selected
                        ? "bg-[var(--faserf-accent)] text-on-accent"
                        : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                    }`}
                  >
                    <Server className="h-3 w-3" aria-hidden="true" />
                    {srv.name}
                  </button>
                );
              })}
            </div>
          )}
        </div>
        <button
          type="button"
          onClick={onRefresh}
          aria-label="Refresh Cinema Hub"
          className="inline-flex min-h-[40px] shrink-0 whitespace-nowrap items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 text-xs text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          Refresh
        </button>
      </div>

      {notice && (
        <div
          role="status"
          className="rounded-2xl border border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_12%,transparent)] px-3.5 py-2 text-xs text-[var(--faserf-text)]"
        >
          {notice}
        </div>
      )}

      {!loading && configured === false && (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-dashed border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-4 text-xs text-[var(--faserf-text-muted)]"
        >
          <span>
            Jellyfin / Emby is not configured yet. Connect your media server in{" "}
            <strong className="text-[var(--faserf-text)]">Provider Vault</strong> or hub settings to stream movies, series, and DVR.
          </span>
        </div>
      )}

      <form onSubmit={onSearch} className="flex gap-2">
        <div className="relative flex-1 min-w-0">
          <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[var(--faserf-text-muted)]" />
          <input
            type="search"
            value={searchQuery}
            onChange={(e) => onSearchQueryChange(e.target.value)}
            placeholder="Search movies, series, episodes across Jellyfin / Emby…"
            className="min-h-[42px] w-full rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] pl-10 pr-4 text-xs text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] backdrop-blur-xl focus:border-[var(--faserf-accent)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
          />
        </div>
        <button
          type="submit"
          disabled={searching}
          className="min-h-[42px] shrink-0 whitespace-nowrap rounded-full bg-[var(--faserf-accent)] px-5 text-xs font-semibold text-on-accent transition hover:brightness-110 disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
        >
          {searching ? "Searching…" : "Search"}
        </button>
      </form>
    </>
  );
}
