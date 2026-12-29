// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import {
  CloudCog,
  Layers,
  LayoutDashboard,
  Mail,
  Monitor,
  MonitorOff,
  Package,
  RefreshCw,
  SearchCode,
  ShieldCheck,
  Sparkles,
  Terminal,
  Wand2,
  Wrench,
  type LucideIcon,
} from "lucide-react";
import { useI18n } from "../../i18n";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import {
  fetchSwitchCraftAgentStatus,
  toggleLauncherPlugin,
  type SwitchCraftAgentStatus,
  type SwitchCraftAnalyzeResult,
} from "../../lib/switchcraftApi";
import { AiHelperDrawer } from "./AiHelperDrawer";
import { AnalyzerTab } from "./AnalyzerTab";
import { DashboardTab } from "./DashboardTab";
import { DirectoryEntraTab } from "./DirectoryEntraTab";
import { ExchangeTicketsTab } from "./ExchangeTicketsTab";
import { IntunePackagingTab } from "./IntunePackagingTab";
import { PackagingWizardTab } from "./PackagingWizardTab";
import { StacksHistoryTab } from "./StacksHistoryTab";
import { WindowsLocalToolsTab } from "./WindowsLocalToolsTab";
import { WingetTab } from "./WingetTab";

export type SwitchCraftTabId = "dashboard" | "analyzer" | "wizard" | "intune" | "winget" | "stacks" | "windows" | "directory" | "exchange_tickets";

export interface SwitchCraftViewProps {
  optInDisabled?: boolean;
  onEnablePlugin?: () => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}

const TABS: Array<{ id: SwitchCraftTabId; labelKey: string; icon: LucideIcon }> = [
  { id: "dashboard", labelKey: "switchcraft.tab_dashboard", icon: LayoutDashboard },
  { id: "analyzer", labelKey: "switchcraft.tab_analyzer", icon: SearchCode },
  { id: "wizard", labelKey: "switchcraft.tab_wizard", icon: Wand2 },
  { id: "intune", labelKey: "switchcraft.tab_intune", icon: CloudCog },
  { id: "winget", labelKey: "switchcraft.tab_winget", icon: Package },
  { id: "stacks", labelKey: "switchcraft.tab_stacks", icon: Layers },
  { id: "windows", labelKey: "switchcraft.tab_windows", icon: Terminal },
  { id: "directory", labelKey: "switchcraft.tab_directory", icon: ShieldCheck },
  { id: "exchange_tickets", labelKey: "switchcraft.tab_exchange_tickets", icon: Mail },
];

function shortTabLabel(label: string): string {
  return label.split(" & ")[0].split(" ")[0];
}

export function SwitchCraftView({
  optInDisabled = false,
  onEnablePlugin,
  onHandoff,
}: SwitchCraftViewProps) {
  const { t } = useI18n();
  const [tab, setTab] = useState<SwitchCraftTabId>("analyzer");
  const [agent, setAgent] = useState<SwitchCraftAgentStatus>({
    online: false,
    windows_agent_online: false,
    agents: [],
  });
  const [analysis, setAnalysis] = useState<SwitchCraftAnalyzeResult | null>(null);
  const [enabling, setEnabling] = useState(false);
  const [enableError, setEnableError] = useState<string | null>(null);
  const [aiOpen, setAiOpen] = useState(false);

  const refreshAgent = useCallback(async () => {
    setAgent(await fetchSwitchCraftAgentStatus());
  }, []);

  useEffect(() => {
    if (optInDisabled) return;
    void refreshAgent();
  }, [optInDisabled, refreshAgent]);

  const handleEnable = async () => {
    setEnabling(true);
    setEnableError(null);
    try {
      await toggleLauncherPlugin("switchcraft", true);
      onEnablePlugin?.();
      await refreshAgent();
    } catch (err) {
      setEnableError(err instanceof Error ? err.message : t("common.error"));
    } finally {
      setEnabling(false);
    }
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-text">
            <Wrench className="h-5 w-5 text-accent-text" aria-hidden="true" />
            {t("switchcraft.title")}
          </h1>
          <p className="text-sm text-text-muted">{t("switchcraft.subtitle")}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <span
            data-agent-online={agent.online ? "true" : "false"}
            className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-medium ${
              agent.online ? "bg-ok-soft text-ok ring-1 ring-ok/30" : "bg-surface-2 text-text-muted ring-1 ring-border"
            }`}
          >
            {agent.online ? <Monitor className="h-3.5 w-3.5" aria-hidden="true" /> : <MonitorOff className="h-3.5 w-3.5" aria-hidden="true" />}
            {agent.online
              ? t("switchcraft.agent_online", { name: agent.agent_name ?? agent.hostname ?? "Windows" })
              : t("switchcraft.agent_offline")}
          </span>
          <button
            type="button"
            disabled={optInDisabled}
            onClick={() => setAiOpen(true)}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:border-accent/40 disabled:opacity-50"
          >
            <Sparkles className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            {t("switchcraft.ai_helper_title")}
          </button>
          <button
            type="button"
            disabled={optInDisabled}
            onClick={() => void refreshAgent()}
            aria-label={t("smarthome.refresh")}
            className="rounded-xl border border-border bg-bg/70 p-2 text-text-muted hover:text-text disabled:opacity-50"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "virtual_app",
              title: t("switchcraft.title"),
              virtual_app_id: "switchcraft",
              virtual_app_route: "switchcraft",
              virtual_app_state_json: JSON.stringify({ tab }),
            }}
          />
        </div>
      </div>

      {optInDisabled && (
        <div
          data-opt-in-banner="true"
          className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-dashed border-info/40 bg-info-soft p-4"
        >
          <div className="space-y-0.5">
            <div className="flex items-center gap-2">
              <span className="rounded bg-info-soft px-1.5 py-0.5 text-[10px] font-semibold uppercase text-info">
                {t("plugins.opt_in_badge")}
              </span>
              <span className="text-sm font-semibold text-text">{t("switchcraft.opt_in_title")}</span>
            </div>
            <p className="text-xs text-text-muted">{t("switchcraft.opt_in_hint")}</p>
            {enableError && (
              <div role="alert" className="mt-1 rounded-lg bg-danger-soft px-2.5 py-1 text-xs text-danger">
                {enableError}
              </div>
            )}
          </div>
          <button
            type="button"
            disabled={enabling}
            onClick={() => void handleEnable()}
            className="rounded-xl bg-accent px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-accent-hover disabled:opacity-50"
          >
            {enabling ? t("common.loading") : t("switchcraft.enable_button")}
          </button>
        </div>
      )}

      <div className="flex flex-col gap-4 md:flex-row md:items-start">
        <div
          role="tablist"
          aria-label={t("switchcraft.title")}
          data-sidebar="switchcraft-labeled"
          className="flex flex-wrap gap-2 md:w-24 md:shrink-0 md:flex-col md:items-center md:rounded-2xl md:border md:border-border md:bg-surface/60 md:px-1.5 md:py-3"
        >
          {TABS.map((item) => {
            const Icon = item.icon;
            const fullLabel = t(item.labelKey);
            const selected = tab === item.id;
            return (
              <button
                key={item.id}
                role="tab"
                type="button"
                aria-selected={selected}
                aria-label={fullLabel}
                title={fullLabel}
                onClick={() => setTab(item.id)}
                className={`inline-flex items-center gap-1.5 rounded-xl px-2.5 py-2 text-[11px] leading-tight transition md:w-[84px] md:flex-col md:justify-center md:gap-1 md:px-1 md:text-center ${
                  selected
                    ? "bg-accent-soft font-semibold text-accent-text ring-1 ring-accent/40"
                    : "border border-border bg-surface/60 font-normal text-text-muted hover:text-text md:border-transparent md:bg-transparent md:hover:bg-surface-2"
                }`}
              >
                <Icon className="h-[18px] w-[18px] shrink-0" aria-hidden="true" />
                <span className="max-w-full truncate">{shortTabLabel(fullLabel)}</span>
              </button>
            );
          })}
        </div>

        <div className="min-w-0 flex-1 space-y-5">
          {tab === "dashboard" && <DashboardTab disabled={optInDisabled} />}
          {tab === "analyzer" && <AnalyzerTab disabled={optInDisabled} result={analysis} onAnalyzed={(res) => setAnalysis(res)} />}
          {tab === "wizard" && <PackagingWizardTab disabled={optInDisabled} analysis={analysis} />}
          {tab === "intune" && <IntunePackagingTab disabled={optInDisabled} />}
          {tab === "winget" && <WingetTab disabled={optInDisabled} />}
          {tab === "stacks" && <StacksHistoryTab disabled={optInDisabled} />}
          {tab === "windows" && <WindowsLocalToolsTab agent={agent} disabled={optInDisabled} />}
          {tab === "directory" && <DirectoryEntraTab disabled={optInDisabled} />}
          {tab === "exchange_tickets" && <ExchangeTicketsTab disabled={optInDisabled} />}
        </div>
      </div>

      <AiHelperDrawer open={aiOpen} onClose={() => setAiOpen(false)} analysis={analysis} />
    </div>
  );
}
