// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Download, HardDrive, Layers, Monitor, RefreshCw, Trash2 } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  deleteArtifact,
  downloadSwitchCraftFile,
  fetchIntuneNews,
  fetchSwitchCraftDashboard,
  type SwitchCraftDashboardData,
} from "../../lib/switchcraftApi";

export interface DashboardTabProps {
  disabled?: boolean;
}

export function DashboardTab({ disabled = false }: DashboardTabProps) {
  const { t } = useI18n();
  const [data, setData] = useState<SwitchCraftDashboardData | null>(null);
  const [news, setNews] = useState<Array<{ title: string; link: string; published: string }>>([]);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (disabled) return;
    setError(null);
    try {
      const [dash, items] = await Promise.all([
        fetchSwitchCraftDashboard(),
        fetchIntuneNews(5).catch(() => []),
      ]);
      setData(dash);
      setNews(items);
    } catch {
      setError(t("common.error"));
    }
  }, [disabled, t]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleDeleteArtifact = async (artifactId: string) => {
    try {
      await deleteArtifact(artifactId);
      await load();
    } catch {
      setError(t("common.error"));
    }
  };

  const totals = data?.totals ?? { history: 0, library: 0, stacks: 0, artifacts: 0, artifact_bytes: 0, windows_agents_online: 0 };
  const maxDay = Math.max(1, ...(data?.daily_activity ?? []).map((d) => d.count));

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <h2 className="text-sm font-semibold text-text">{t("switchcraft.dashboard_title")}</h2>
        <button
          type="button"
          disabled={disabled}
          onClick={() => void load()}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text-muted hover:text-text disabled:opacity-50"
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.refresh")}
        </button>
      </div>
      {error && <div className="rounded-xl bg-danger-soft px-3 py-2 text-xs text-danger">{error}</div>}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        {[
          { label: t("switchcraft.kpi_analyses"), val: totals.history, icon: HardDrive },
          { label: t("switchcraft.kpi_stacks"), val: totals.stacks, icon: Layers },
          { label: t("switchcraft.kpi_artifacts"), val: totals.artifacts, icon: Download },
          { label: t("switchcraft.kpi_agents"), val: totals.windows_agents_online, icon: Monitor },
        ].map((card) => (
          <div key={card.label} className="rounded-2xl border border-border bg-surface/70 p-3">
            <div className="flex items-center justify-between text-xs text-text-muted">
              <span>{card.label}</span>
              <card.icon className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            </div>
            <div className="mt-1 text-2xl font-semibold text-text">{card.val}</div>
          </div>
        ))}
      </div>

      {(data?.daily_activity?.length ?? 0) > 0 && (
        <div className="rounded-2xl border border-border bg-surface/70 p-4">
          <div className="mb-3 text-xs font-semibold text-text">{t("switchcraft.activity_30d")}</div>
          <div className="flex h-24 items-end gap-1">
            {data!.daily_activity.map((entry) => (
              <div
                key={entry.date}
                title={`${entry.date}: ${entry.count}`}
                style={{ height: `${Math.max(8, Math.round((entry.count / maxDay) * 100))}%` }}
                className="flex-1 rounded-t bg-accent/70"
              />
            ))}
          </div>
        </div>
      )}

      <div className="grid gap-4 md:grid-cols-2">
        <div className="rounded-2xl border border-border bg-surface/70 p-4 space-y-2">
          <div className="text-xs font-semibold text-text">
            {t("switchcraft.artifacts_title")} ({(totals.artifact_bytes / (1024 * 1024)).toFixed(1)} MB)
          </div>
          {(data?.artifacts?.length ?? 0) === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.artifacts_empty")}</p>
          ) : (
            data!.artifacts.map((art) => (
              <div key={art.artifact_id} className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                <span className="truncate font-mono text-text">{art.filename}</span>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => void downloadSwitchCraftFile(art.download_url, art.filename).catch(() => setError(t("common.error")))}
                    className="text-accent-text hover:underline"
                  >
                    {t("common.download")}
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleDeleteArtifact(art.artifact_id)}
                    aria-label={t("common.delete")}
                    className="text-text-muted hover:text-danger"
                  >
                    <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                </div>
              </div>
            ))
          )}
        </div>

        <div className="rounded-2xl border border-border bg-surface/70 p-4 space-y-2">
          <div className="text-xs font-semibold text-text">{t("switchcraft.intune_news_title")}</div>
          {news.length === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.intune_news_empty")}</p>
          ) : (
            news.map((item) => (
              <a
                key={item.link}
                href={item.link}
                target="_blank"
                rel="noreferrer"
                className="block rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs text-text hover:border-accent/40"
              >
                <div className="font-medium">{item.title}</div>
                <div className="text-[10px] text-text-muted">{item.published}</div>
              </a>
            ))
          )}
        </div>
      </div>
    </div>
  );
}
