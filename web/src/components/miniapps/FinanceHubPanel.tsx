// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { Download, ExternalLink, RefreshCw, TrendingUp, Wallet } from "lucide-react";
import { apiJson, apiUrl } from "../../lib/api";
import { ExternalPanelEmbed } from "./ExternalPanelEmbed";

interface FinanceEntity {
  entity_id: string;
  label: string;
  state: string | null;
  enabled: boolean;
  attributes?: Record<string, unknown>;
}

interface FinanceSnapshot {
  snapshot_date: string;
  net_worth: number;
  total_cash: number;
  total_depot: number;
  etfs_total: number;
  stocks_total: number;
  crypto_total: number;
}

interface FinancePosition {
  position_id?: string;
  name: string;
  isin?: string;
  broker?: string;
  asset_class?: string;
  quantity?: number;
  current_price?: number;
  market_value?: number;
  profit_loss?: number;
  profit_loss_percent?: number;
}

interface FinanceTx {
  tx_date?: string;
  applicant_name?: string;
  purpose?: string;
  category?: string;
  amount?: number;
  currency?: string;
}

interface FinanceAccount {
  account_id: string;
  name: string;
  broker?: string;
  account_type?: string;
  balance?: number;
  interest_rate?: number;
}

interface FinanceBudget {
  category: string;
  monthly_limit: number;
}

interface FinanceOverviewResponse {
  ok?: boolean;
  ha_connected?: boolean;
  pg_connected?: boolean;
  entities?: Record<string, FinanceEntity>;
  fints_connections?: Array<{ entity_id: string; state: string }>;
  snapshots?: FinanceSnapshot[];
  positions?: FinancePosition[];
  transactions?: FinanceTx[];
  accounts?: FinanceAccount[];
  budgets?: FinanceBudget[];
}

interface BenchmarkSeries {
  label: string;
  symbol: string;
  points: Array<{ ts: number; price: number; pct: number }>;
}

type FinanceTab = "overview" | "positions" | "transactions" | "accounts" | "embed";

function num(v: unknown): number {
  const n = Number(v);
  return Number.isFinite(n) ? n : 0;
}

function fmtEur(v: unknown): string {
  return new Intl.NumberFormat("de-DE", { style: "currency", currency: "EUR", maximumFractionDigits: 0 }).format(num(v));
}

function NetWorthSparkline({ snapshots }: { snapshots: FinanceSnapshot[] }) {
  if (snapshots.length < 2) {
    return <p className="py-8 text-center text-xs text-text-muted">Not enough snapshots yet to render net worth trend.</p>;
  }
  const vals = snapshots.map((s) => num(s.net_worth));
  const min = Math.min(...vals);
  const max = Math.max(...vals);
  const span = Math.max(max - min, 1);
  const pts = vals.map((v, i) => `${(i / (vals.length - 1)) * 600},${120 - ((v - min) / span) * 100 - 10}`).join(" ");
  return (
    <svg viewBox="0 0 600 130" className="h-32 w-full" role="img" aria-label="Net worth history sparkline">
      <polyline fill="none" stroke="var(--faserf-accent)" strokeWidth="2.5" points={pts} />
    </svg>
  );
}

export function FinanceHubPanel() {
  const [data, setData] = useState<FinanceOverviewResponse | null>(null);
  const [benchmarks, setBenchmarks] = useState<Record<string, BenchmarkSeries>>({});
  const [tab, setTab] = useState<FinanceTab>("overview");
  const [txFilter, setTxFilter] = useState("");
  const [loading, setLoading] = useState(false);
  const [syncing, setSyncing] = useState(false);
  const [notice, setNotice] = useState("");

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [ov, bm] = await Promise.allSettled([
        apiJson<FinanceOverviewResponse>("/api/finance/overview"),
        apiJson<{ benchmarks?: Record<string, BenchmarkSeries> }>("/api/finance/benchmarks?range=1y"),
      ]);
      if (ov.status === "fulfilled") {
        setData(ov.value);
        setNotice("");
      } else {
        setNotice("Finance Hub endpoint unavailable.");
      }
      if (bm.status === "fulfilled" && bm.value.benchmarks) {
        setBenchmarks(bm.value.benchmarks);
      }
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const handleSync = async () => {
    setSyncing(true);
    try {
      const res = await apiJson<FinanceOverviewResponse>("/api/finance/sync", { method: "POST" });
      setData(res);
      setNotice("Synced Finance Hub from Home Assistant.");
    } catch {
      setNotice("Sync failed (check HA connectivity).");
    } finally {
      setSyncing(false);
    }
  };

  const entities = data?.entities ?? {};
  const snapshots = data?.snapshots ?? [];
  const positions = data?.positions ?? [];
  const transactions = data?.transactions ?? [];
  const accounts = data?.accounts ?? [];
  const budgets = data?.budgets ?? [];

  const filteredTx = useMemo(() => {
    const q = txFilter.trim().toLowerCase();
    if (!q) return transactions;
    return transactions.filter((t) =>
      `${t.applicant_name ?? ""} ${t.purpose ?? ""} ${t.category ?? ""}`.toLowerCase().includes(q),
    );
  }, [transactions, txFilter]);

  const allocation = useMemo(() => {
    const cash = num(entities.total_cash?.state);
    const etfs = num(entities.etfs_total?.state);
    const stocks = num(entities.stocks_total?.state);
    const crypto = num(entities.crypto_total?.state);
    const total = Math.max(cash + etfs + stocks + crypto, 1);
    return [
      { label: "ETFs", value: etfs, pct: (etfs / total) * 100, color: "var(--faserf-info)" },
      { label: "Stocks", value: stocks, pct: (stocks / total) * 100, color: "var(--faserf-ok)" },
      { label: "Cash", value: cash, pct: (cash / total) * 100, color: "var(--faserf-warn)" },
      { label: "Crypto", value: crypto, pct: (crypto / total) * 100, color: "var(--faserf-accent-2)" },
    ];
  }, [entities]);

  if (tab === "embed") {
    return (
      <div className="space-y-3">
        <div className="flex justify-end">
          <button type="button" onClick={() => setTab("overview")} className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text">
            Back to Native Finance Hub
          </button>
        </div>
        <ExternalPanelEmbed kind="finance" />
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <Wallet className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-sm font-semibold text-text">Finance Hub</h2>
          <span className={`rounded-full px-2 py-0.5 text-[10px] font-medium ${data?.ha_connected ? "bg-ok-soft text-ok" : "bg-surface text-text-muted"}`}>
            HA {data?.ha_connected ? "Live" : "Offline"}
          </span>
          <span className={`rounded-full px-2 py-0.5 text-[10px] font-medium ${data?.pg_connected ? "bg-ok-soft text-ok" : "bg-surface text-text-muted"}`}>
            PG {data?.pg_connected ? "Ready" : "Offline"}
          </span>
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          <a href={apiUrl("/api/finance/export.csv?kind=positions")} className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-2.5 py-1 text-xs text-text">
            <Download className="h-3.5 w-3.5" aria-hidden="true" /> CSV
          </a>
          <button type="button" onClick={() => setTab("embed")} className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-2.5 py-1 text-xs text-text">
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" /> HA Embed
          </button>
          <button type="button" disabled={syncing || loading} onClick={() => void handleSync()} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1 text-xs font-medium text-on-accent disabled:opacity-50">
            <RefreshCw className={`h-3.5 w-3.5 ${syncing || loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Sync
          </button>
        </div>
      </div>

      {notice && <p className="text-xs text-text-muted" role="status">{notice}</p>}

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        {[
          { label: "Net Worth", value: entities.aggregated_net_worth?.enabled ? fmtEur(entities.aggregated_net_worth.state) : "—" },
          { label: "Depot Value", value: entities.aggregated_depot?.enabled ? fmtEur(entities.aggregated_depot.state) : "—" },
          { label: "Cash & Savings", value: entities.total_cash?.enabled ? fmtEur(entities.total_cash.state) : "—" },
          { label: "Savings Rate (30d)", value: entities.savings_rate_30d?.enabled ? `${num(entities.savings_rate_30d.state).toFixed(1)}%` : "—" },
        ].map((kpi) => (
          <div key={kpi.label} className="rounded-2xl border border-border bg-surface/60 p-3.5">
            <div className="text-[11px] text-text-muted">{kpi.label}</div>
            <div className="mt-1 text-lg font-semibold tabular-nums text-text">{kpi.value}</div>
          </div>
        ))}
      </div>

      <div className="flex flex-wrap gap-1.5" role="tablist" aria-label="Finance Hub views">
        {(["overview", "positions", "transactions", "accounts"] as const).map((t) => (
          <button
            key={t}
            type="button"
            role="tab"
            aria-selected={tab === t}
            onClick={() => setTab(t)}
            className={`rounded-full px-3 py-1 text-xs font-medium capitalize ${tab === t ? "bg-accent text-on-accent" : "border border-border bg-surface text-text-muted"}`}
          >
            {t}
          </button>
        ))}
      </div>

      {tab === "overview" && (
        <div className="grid gap-4 lg:grid-cols-[1.6fr_1fr]">
          <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
            <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
              <TrendingUp className="h-3.5 w-3.5 text-accent" aria-hidden="true" /> Net Worth History
            </h3>
            <NetWorthSparkline snapshots={snapshots} />
            <div className="space-y-1.5 pt-2">
              <div className="flex h-2.5 overflow-hidden rounded-full bg-surface">
                {allocation.map((a) => (
                  <div key={a.label} style={{ width: `${a.pct}%`, backgroundColor: a.color }} title={`${a.label}: ${fmtEur(a.value)}`} />
                ))}
              </div>
              <div className="flex flex-wrap gap-3 text-[11px] text-text-muted">
                {allocation.map((a) => (
                  <span key={a.label} className="inline-flex items-center gap-1">
                    <span className="h-2 w-2 rounded-full" style={{ backgroundColor: a.color }} />
                    {a.label} {fmtEur(a.value)} ({a.pct.toFixed(0)}%)
                  </span>
                ))}
              </div>
            </div>
          </div>
          <div className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4">
            <h3 className="text-xs font-semibold text-text">Benchmarks (1Y)</h3>
            {Object.keys(benchmarks).length === 0 ? (
              <p className="text-xs text-text-muted">Benchmark data unavailable.</p>
            ) : (
              Object.entries(benchmarks).map(([k, s]) => {
                const last = s.points[s.points.length - 1];
                const pct = last ? last.pct : 0;
                return (
                  <div key={k} className="flex items-center justify-between rounded-xl bg-surface/60 px-3 py-2 text-xs">
                    <span className="text-text">{s.label}</span>
                    <span className={`font-semibold tabular-nums ${pct >= 0 ? "text-ok" : "text-err"}`}>
                      {pct >= 0 ? "+" : ""}{pct.toFixed(1)}%
                    </span>
                  </div>
                );
              })
            )}
          </div>
        </div>
      )}

      {tab === "positions" && (
        <div className="overflow-x-auto rounded-2xl border border-border bg-surface/50">
          {positions.length === 0 ? (
            <p className="p-4 text-xs text-text-muted">No positions synced yet.</p>
          ) : (
            <table className="w-full text-left text-xs">
              <thead className="border-b border-border text-text-muted">
                <tr>
                  <th className="px-3 py-2">Asset</th>
                  <th className="px-3 py-2">Class</th>
                  <th className="px-3 py-2 text-right">Value</th>
                  <th className="px-3 py-2 text-right">P/L</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border/50">
                {positions.map((p, i) => (
                  <tr key={p.position_id || `${p.name}-${i}`}>
                    <td className="px-3 py-2 font-medium text-text">{p.name}<div className="text-[10px] text-text-muted">{p.isin || p.broker || ""}</div></td>
                    <td className="px-3 py-2 uppercase text-text-muted">{p.asset_class || "—"}</td>
                    <td className="px-3 py-2 text-right tabular-nums text-text">{fmtEur(p.market_value)}</td>
                    <td className={`px-3 py-2 text-right tabular-nums ${num(p.profit_loss_percent) >= 0 ? "text-ok" : "text-err"}`}>
                      {num(p.profit_loss_percent) >= 0 ? "+" : ""}{num(p.profit_loss_percent).toFixed(1)}%
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {tab === "transactions" && (
        <div className="space-y-2">
          <input value={txFilter} onChange={(e) => setTxFilter(e.target.value)} placeholder="Filter transactions…" className="w-full rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text" />
          <div className="space-y-1.5">
            {filteredTx.length === 0 ? (
              <p className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">No matching transactions.</p>
            ) : (
              filteredTx.slice(0, 60).map((t, i) => (
                <div key={i} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-surface/60 px-3 py-2 text-xs">
                  <div className="min-w-0 flex-1">
                    <div className="truncate font-medium text-text">{t.applicant_name || t.purpose || "Transaction"}</div>
                    <div className="text-[11px] text-text-muted">{t.tx_date || ""} · {t.category || "Uncategorized"}</div>
                  </div>
                  <div className={`font-semibold tabular-nums ${num(t.amount) >= 0 ? "text-ok" : "text-text"}`}>
                    {fmtEur(t.amount)}
                  </div>
                </div>
              ))
            )}
          </div>
        </div>
      )}

      {tab === "accounts" && (
        <div className="grid gap-4 lg:grid-cols-2">
          <section className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4">
            <h3 className="text-xs font-semibold text-text">Accounts</h3>
            {accounts.length === 0 ? (
              <p className="text-xs text-text-muted">No accounts synced.</p>
            ) : (
              accounts.map((a) => (
                <div key={a.account_id} className="flex items-center justify-between rounded-xl bg-surface/60 px-3 py-2 text-xs">
                  <div>
                    <div className="font-medium text-text">{a.name}</div>
                    <div className="text-[10px] text-text-muted">{a.broker || a.account_type || ""}</div>
                  </div>
                  <div className="font-semibold tabular-nums text-text">{fmtEur(a.balance)}</div>
                </div>
              ))
            )}
          </section>
          <section className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4">
            <h3 className="text-xs font-semibold text-text">Monthly Budgets</h3>
            {budgets.length === 0 ? (
              <p className="text-xs text-text-muted">No budgets configured.</p>
            ) : (
              budgets.map((b) => (
                <div key={b.category} className="flex items-center justify-between rounded-xl bg-surface/60 px-3 py-2 text-xs">
                  <span className="text-text">{b.category}</span>
                  <span className="font-semibold tabular-nums text-text">{fmtEur(b.monthly_limit)}</span>
                </div>
              ))
            )}
          </section>
        </div>
      )}
    </div>
  );
}
