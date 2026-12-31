import { useState } from "react";
import { ArrowLeft } from "lucide-react";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import type { RouteId } from "../../App";
import { NewsReaderPanel } from "./NewsReaderPanel";
import { ExternalPanelEmbed } from "./ExternalPanelEmbed";
import { FinanceHubPanel } from "./FinanceHubPanel";
import { MemoryGraphPanel } from "./MemoryGraphPanel";
import { OmniDeskPanel } from "./OmniDeskPanel";
import { IntegrationsHubPanel } from "./IntegrationsHubPanel";

interface MiniAppDef {
  id: string;
  title: string;
  subtitle: string;
  route?: RouteId;
}

export const ALL_JARVIS_MINI_APPS: MiniAppDef[] = [
  { id: "chats", title: "Chats", subtitle: "Telegram-synced main & specialist threads", route: "hermes" },
  { id: "monitor", title: "Monitor (Komodo)", subtitle: "Opens Komodo stacks, servers & alerts" },
  { id: "remote_devices", title: "Remote & Phone Link", subtitle: "Notifications, SMS, calls, photos, files & screen", route: "comms" },
  { id: "agy_headless", title: "Agents", subtitle: "Unified fleet, Paseo/Jules Coding & Agora Kanban", route: "antigravity" },
  { id: "automations", title: "Automations", subtitle: "Cross-device flows, scenes & schedules", route: "routines" },
  { id: "briefings_news", title: "News & Briefings", subtitle: "Personalized reader, bookmarks & Memory save" },
  { id: "central_settings", title: "Settings & Pairing", subtitle: "Devices, pairing, themes & updates", route: "settings" },
  { id: "smart_home_media", title: "Home & Media", subtitle: "Rooms, TV, music & media requests", route: "smarthome" },
  { id: "coding_fleet", title: "Code Agents", subtitle: "Opens unified Agents app (Paseo & Jules)", route: "antigravity" },
  { id: "team_agora", title: "Team Agora", subtitle: "Specialists, Kanban board & motions", route: "antigravity" },
  { id: "knowledge_memory", title: "Knowledge", subtitle: "Memory Graph, FalkorDB facts & MEMORY.md" },
  { id: "openwiki", title: "OpenWiki", subtitle: "Opens Wiki.js (fallback: Paperless)" },
  { id: "finance", title: "Finance Hub", subtitle: "Portfolio, cashflow, positions, budgets & HA sync" },
  { id: "integrations", title: "Integrations (13)", subtitle: "Tailscale, DBF, Paperless, OpenWrt & more" },
  { id: "nexscore", title: "NexScore", subtitle: "Games, couch boards, party decks, discovery & career", route: "nexscore" },
  { id: "omnidesk", title: "OmniDesk", subtitle: "Keyboard, GPU Ambilight & Desk Glow" },
];

function renderMiniAppPanel(id: string) {
  switch (id) {
    case "monitor":
      return <ExternalPanelEmbed kind="monitor" />;
    case "briefings_news":
      return <NewsReaderPanel />;
    case "knowledge_memory":
      return <MemoryGraphPanel />;
    case "openwiki":
      return <ExternalPanelEmbed kind="knowledge" />;
    case "finance":
      return <FinanceHubPanel />;
    case "integrations":
      return <IntegrationsHubPanel />;
    case "omnidesk":
      return <OmniDeskPanel />;
    default:
      return null;
  }
}

export function SuiteAppsView({
  onNavigate,
  onHandoff,
  initialTab,
}: {
  onNavigate?: (route: RouteId) => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
  initialTab?: string | null;
}) {
  const [activeId, setActiveId] = useState<string | null>(initialTab ?? null);
  const active = ALL_JARVIS_MINI_APPS.find((a) => a.id === activeId);

  if (active) {
    const panel = renderMiniAppPanel(active.id);
    return (
      <div className="space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h1 className="text-xl font-semibold text-text">{active.title}</h1>
            <p className="text-sm text-text-muted">{active.subtitle}</p>
          </div>
          <div className="flex gap-2">
            <HandoffActionButton
              onOpen={onHandoff}
              payload={{
                kind: "virtual_app",
                title: active.title,
                subtitle: active.subtitle,
                virtual_app_id: active.id,
                virtual_app_route: active.route ?? "apps",
              }}
            />
            <button
              type="button"
              onClick={() => setActiveId(null)}
              className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
            >
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" /> Back to Apps
            </button>
          </div>
        </div>
        {panel ?? (
          <div className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">
            Select this module from the main navigation bar.
          </div>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h1 className="text-xl font-semibold text-text">Built-In Mini-Apps &amp; Integrations</h1>
          <p className="text-sm text-text-muted">
            All unified Super-App modules available natively in Web &amp; Telegram Mini App.
          </p>
        </div>
        <HandoffActionButton
          onOpen={onHandoff}
          payload={{ kind: "virtual_app", title: "Mini-Apps", virtual_app_id: "apps", virtual_app_route: "apps" }}
        />
      </div>
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {ALL_JARVIS_MINI_APPS.map((app) => (
          <button
            key={app.id}
            type="button"
            onClick={() => {
              if (app.route && onNavigate) onNavigate(app.route);
              else setActiveId(app.id);
            }}
            className="rounded-2xl border border-border bg-surface/50 p-5 text-left transition hover:border-accent/40 focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
          >
            <div className="text-sm font-semibold text-text">{app.title}</div>
            <div className="mt-1 text-xs text-text-muted">{app.subtitle}</div>
          </button>
        ))}
      </div>
    </div>
  );
}
