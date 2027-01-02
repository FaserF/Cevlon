import { useCallback, useEffect, useState } from "react";
import { Activity, ExternalLink, Plug, RefreshCw } from "lucide-react";
import { apiJson, type HubHealth } from "../../lib/api";

interface SystemInfoPayload {
  ok?: boolean;
  features?: Record<string, boolean>;
  enabled_subapps?: string[];
  capabilities?: {
    cdp_connected?: boolean;
    novnc_enabled?: boolean;
  };
}

type ConnectorStatus = "connected" | "disabled" | "standalone";

interface ConnectorDef {
  id: string;
  title: string;
  detail: string;
  upstreamKeys?: string[];
  featureKeys?: string[];
  capabilityKey?: "cdp_connected" | "novnc_enabled";
  routeHash?: string;
}

const CONNECTORS: ConnectorDef[] = [
  { id: "tailscale", title: "Tailscale", detail: "Mesh VPN peers & exit nodes", upstreamKeys: ["tailscale", "vpn"], featureKeys: ["vpn", "tailscale"], routeHash: "#hermes" },
  { id: "dbf", title: "DBF Transit", detail: "Live departures & Commute Buffer", upstreamKeys: ["dbf", "transit"], featureKeys: ["transit", "dbf"], routeHash: "#smarthome" },
  { id: "finance_hub", title: "FinanceHub", detail: "Accounts, cashflow & Beleg-OCR", upstreamKeys: ["finance"], featureKeys: ["finance"], routeHash: "#hermes" },
  { id: "mail_hub", title: "MailHub", detail: "Unified mail digest & keepalive", upstreamKeys: ["mail", "mail_hub"], featureKeys: ["mail", "mail_hub"], routeHash: "#comms" },
  { id: "openwrt", title: "OpenWrt & WoL", detail: "Router health, guest Wi-Fi & wake", upstreamKeys: ["openwrt"], featureKeys: ["openwrt"], routeHash: "#smarthome" },
  { id: "shield_dns", title: "ShieldDNS", detail: "Ad-blocking status & timed pause", upstreamKeys: ["shield_dns", "dns"], featureKeys: ["dns", "shield_dns"], routeHash: "#smarthome" },
  { id: "aegis_bot", title: "AegisBot", detail: "Moderation & automation health", upstreamKeys: ["aegis_bot", "aegis"], featureKeys: ["aegis_bot", "hermes"], routeHash: "#routines" },
  { id: "paperless_ngx", title: "Paperless-ngx", detail: "OCR archive & receipt ingest", upstreamKeys: ["paperless", "paperless_ngx"], featureKeys: ["paperless"], routeHash: "#apps" },
  { id: "virtual_android", title: "Cloud Phone", detail: "Remote virtual Android bridge", upstreamKeys: ["virtual_android", "adb"], capabilityKey: "cdp_connected", routeHash: "#comms" },
  { id: "seerr", title: "Seerr", detail: "Movie & series discovery requests", upstreamKeys: ["jellyseerr", "seerr"], featureKeys: ["media", "seerr"], routeHash: "#media" },
  { id: "jellyfin", title: "Jellyfin / Emby", detail: "Library vault & playback status", upstreamKeys: ["jellyfin", "emby"], featureKeys: ["media"], routeHash: "#media" },
  { id: "private_dns", title: "Private DNS", detail: "Automated DoT network rules", upstreamKeys: ["private_dns", "dns"], featureKeys: ["dns", "private_dns"], routeHash: "#settings" },
  { id: "gemini", title: "Gemini / OmniRoute", detail: "AI cascade & fallback gateway", upstreamKeys: ["omniroute", "gemini", "hermes"], featureKeys: ["hermes", "ai"], routeHash: "#hermes" },
];

const STATUS_META: Record<ConnectorStatus, { label: string; badgeClass: string }> = {
  connected: {
    label: "Connected",
    badgeClass: "border border-emerald-500/35 bg-emerald-500/15 text-[var(--faserf-ok,var(--faserf-text))]",
  },
  disabled: {
    label: "Disabled",
    badgeClass: "border border-rose-500/35 bg-rose-500/15 text-[var(--faserf-err,var(--faserf-text))]",
  },
  standalone: {
    label: "Standalone",
    badgeClass: "border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] text-[var(--faserf-text-muted)]",
  },
};

function resolveConnectorStatus(
  connector: ConnectorDef,
  health: HubHealth | null,
  sysInfo: SystemInfoPayload | null,
): { status: ConnectorStatus; note?: string } {
  const upstreams = health?.upstreams ?? {};
  for (const key of connector.upstreamKeys ?? []) {
    const probe = upstreams[key];
    if (probe) {
      return {
        status: probe.ok ? "connected" : "disabled",
        note: probe.ok
          ? probe.status ? `HTTP ${probe.status}` : "Upstream healthy"
          : probe.error || (probe.status ? `HTTP ${probe.status}` : "Upstream unreachable"),
      };
    }
  }
  if (connector.capabilityKey && sysInfo?.capabilities) {
    if (sysInfo.capabilities[connector.capabilityKey]) {
      return { status: "connected", note: "Capability active" };
    }
    if (sysInfo.capabilities[connector.capabilityKey] === false) {
      return { status: "standalone", note: "Not currently attached" };
    }
  }
  const features = { ...(health?.features ?? {}), ...(sysInfo?.features ?? {}) };
  for (const key of connector.featureKeys ?? []) {
    if (typeof features[key] === "boolean") {
      return {
        status: features[key] ? "connected" : "disabled",
        note: features[key] ? "Feature enabled" : "Disabled in config",
      };
    }
  }
  return { status: "standalone", note: "Standalone / not probed" };
}

export function IntegrationsHubPanel() {
  const [health, setHealth] = useState<HubHealth | null>(null);
  const [sysInfo, setSysInfo] = useState<SystemInfoPayload | null>(null);
  const [loading, setLoading] = useState(true);
  const [notice, setNotice] = useState<string>("");

  const probeAll = useCallback(async (connectorTitle?: string) => {
    setLoading(true);
    setNotice("");
    const [healthRes, infoRes] = await Promise.allSettled([
      apiJson<HubHealth>("/api/health"),
      apiJson<SystemInfoPayload>("/api/v1/system/info"),
    ]);
    if (healthRes.status === "fulfilled") setHealth(healthRes.value);
    else setHealth(null);
    if (infoRes.status === "fulfilled") setSysInfo(infoRes.value);
    else setSysInfo(null);

    if (healthRes.status === "rejected" && infoRes.status === "rejected") {
      setNotice("Live status unavailable — showing standalone fallback.");
    } else if (connectorTitle) {
      setNotice(`Checked status for ${connectorTitle}.`);
    } else if (healthRes.status === "rejected" || infoRes.status === "rejected") {
      setNotice("Partial status loaded from available endpoint.");
    }
    setLoading(false);
  }, []);

  useEffect(() => {
    void probeAll();
  }, [probeAll]);

  const resolved = CONNECTORS.map((c) => ({ connector: c, ...resolveConnectorStatus(c, health, sysInfo) }));
  const connectedCount = resolved.filter((r) => r.status === "connected").length;
  const disabledCount = resolved.filter((r) => r.status === "disabled").length;

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Plug className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-base font-semibold text-text">
            Integrations ({CONNECTORS.length})
          </h2>
          <span className="rounded-full bg-surface-2 px-2 py-0.5 text-[11px] font-medium text-text-muted tabular-nums">
            {connectedCount} Connected · {disabledCount} Disabled
          </span>
        </div>
        <button
          type="button"
          disabled={loading}
          onClick={() => void probeAll()}
          className="inline-flex min-h-[34px] items-center gap-1.5 rounded-full border border-border bg-surface px-3 text-xs font-medium text-text hover:border-accent/40 disabled:opacity-50"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          Test all
        </button>
      </div>

      {notice && (
        <div role="status" className="rounded-xl border border-border bg-surface/70 px-3 py-2 text-xs text-text-muted">
          {notice}
        </div>
      )}

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {resolved.map(({ connector: c, status, note }) => {
          const meta = STATUS_META[status];
          return (
            <div key={c.id} className="flex flex-col justify-between rounded-2xl border border-border bg-surface/60 p-4">
              <div>
                <div className="flex items-center justify-between gap-2">
                  <span className="text-sm font-semibold text-text">{c.title}</span>
                  <span className={`rounded-full px-2 py-0.5 text-[11px] font-medium ${meta.badgeClass}`}>
                    {meta.label}
                  </span>
                </div>
                <p className="mt-1 text-xs text-text-muted">{c.detail}</p>
                {note && <p className="mt-1 text-[11px] text-text-subtle">{note}</p>}
              </div>
              <div className="mt-3 flex items-center gap-2 pt-1">
                <button
                  type="button"
                  disabled={loading}
                  onClick={() => void probeAll(c.title)}
                  aria-label={`Test ${c.title}`}
                  className="inline-flex min-h-[40px] items-center gap-1 rounded-lg border border-border bg-surface px-3 text-xs font-medium text-text hover:border-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] disabled:opacity-50"
                >
                  <Activity className="h-3 w-3" aria-hidden="true" /> Test
                </button>
                {c.routeHash && (
                  <a
                    href={c.routeHash}
                    aria-label={`Open ${c.title}`}
                    className="inline-flex min-h-[40px] items-center gap-1 rounded-lg border border-border bg-surface px-3 text-xs font-medium text-text-muted hover:border-accent/40 hover:text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
                  >
                    <ExternalLink className="h-3 w-3" aria-hidden="true" /> Open
                  </a>
                )}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
}
