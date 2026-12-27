import { useCallback, useEffect, useState } from "react";
import { Receipt, RefreshCw, TrendingUp, Wallet } from "lucide-react";
import { apiJson } from "../../lib/api";

interface FinanceSummary {
  net_worth_eur: number;
  monthly_cashflow_eur: number;
  savings_rate_percent: number;
  monthly_delta_percent: number;
}

interface TradingAlert {
  id: string;
  symbol: string;
  signal: string;
  message?: string;
}

interface TaxCategory {
  category: string;
  total_eur: number;
  document_count: number;
}

export function FinanceTaxPanel() {
  const [summary, setSummary] = useState<FinanceSummary | null>(null);
  const [alerts, setAlerts] = useState<TradingAlert[]>([]);
  const [taxCategories, setTaxCategories] = useState<TaxCategory[]>([]);
  const [docId, setDocId] = useState("");
  const [notice, setNotice] = useState("");
  const [loading, setLoading] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [sum, al, tx] = await Promise.all([
        apiJson<FinanceSummary>("/api/v1/finance/summary"),
        apiJson<{ alerts?: TradingAlert[] }>("/api/v1/finance/trading-alerts").catch(() => ({ alerts: [] })),
        apiJson<{ categories?: TaxCategory[] }>("/api/v1/finance/tax-summary").catch(() => ({ categories: [] })),
      ]);
      setSummary(sum);
      setAlerts(Array.isArray(al.alerts) ? al.alerts : []);
      setTaxCategories(Array.isArray(tx.categories) ? tx.categories : []);
      setNotice("");
    } catch {
      setNotice("Finance overview unavailable.");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const syncBanks = async () => {
    try {
      await apiJson("/api/v1/finance/sync", { method: "POST" });
      setNotice("Finance sync triggered.");
      void load();
    } catch {
      setNotice("Finance sync failed.");
    }
  };

  const runOcr = async () => {
    const clean = docId.trim();
    if (!clean) return;
    try {
      const res = await apiJson<{ tax_category?: string; doc_type?: string }>("/api/v1/finance/ocr-ingest", {
        method: "POST",
        body: JSON.stringify({ document_id: clean }),
      });
      setNotice(`Processed #${clean}: ${res.doc_type || "receipt"} (${res.tax_category || "general"}).`);
      setDocId("");
    } catch {
      setNotice("Receipt OCR ingest failed.");
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Wallet className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-base font-semibold text-text">Finance, Beleg-OCR &amp; Trading</h2>
        </div>
        <div className="flex gap-2">
          <button
            type="button"
            onClick={() => void syncBanks()}
            className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
          >
            Sync
          </button>
          <button
            type="button"
            onClick={() => void load()}
            disabled={loading}
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
          </button>
        </div>
      </div>

      {notice && <p className="text-xs text-text-muted">{notice}</p>}

      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        {[
          ["Net Worth", `${(summary?.net_worth_eur ?? 0).toFixed(0)} €`],
          ["Cashflow", `${(summary?.monthly_cashflow_eur ?? 0).toFixed(0)} €`],
          ["Savings Rate", `${(summary?.savings_rate_percent ?? 0).toFixed(1)}%`],
          ["Monthly Delta", `${(summary?.monthly_delta_percent ?? 0).toFixed(1)}%`],
        ].map(([label, val]) => (
          <div key={label} className="rounded-2xl border border-border bg-surface/60 p-3">
            <div className="text-[11px] text-text-muted">{label}</div>
            <div className="mt-1 text-base font-semibold text-text">{val}</div>
          </div>
        ))}
      </div>

      <div className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
        <div className="flex items-center gap-2 text-sm font-semibold text-text">
          <Receipt className="h-4 w-4 text-accent" aria-hidden="true" /> Paperless Beleg-OCR Ingest
        </div>
        <div className="flex gap-2">
          <input
            value={docId}
            onChange={(e) => setDocId(e.target.value)}
            placeholder="Paperless Document ID"
            className="flex-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
          />
          <button
            type="button"
            onClick={() => void runOcr()}
            className="rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-white"
          >
            Classify
          </button>
        </div>
      </div>

      {taxCategories.length > 0 && (
        <div className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
          <h3 className="text-sm font-semibold text-text">Tax Categories</h3>
          <div className="space-y-1 text-xs">
            {taxCategories.map((c) => (
              <div key={c.category} className="flex justify-between text-text-muted">
                <span>{c.category} ({c.document_count})</span>
                <span className="font-medium text-text">{c.total_eur.toFixed(2)} €</span>
              </div>
            ))}
          </div>
        </div>
      )}

      <div className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
        <div className="flex items-center gap-2 text-sm font-semibold text-text">
          <TrendingUp className="h-4 w-4 text-accent" aria-hidden="true" /> Trading &amp; Market Alerts
        </div>
        {alerts.length === 0 ? (
          <p className="text-xs text-text-muted">No active trading alerts.</p>
        ) : (
          <div className="space-y-1.5">
            {alerts.map((a) => (
              <div key={a.id} className="flex items-center justify-between text-xs">
                <span className="font-semibold text-text">{a.symbol} · {a.signal.toUpperCase()}</span>
                <span className="text-text-muted">{a.message || ""}</span>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
