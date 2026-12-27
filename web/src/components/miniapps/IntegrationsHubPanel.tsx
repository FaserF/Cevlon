import { Plug } from "lucide-react";

const CONNECTORS: Array<{ id: string; title: string; detail: string }> = [
  { id: "tailscale", title: "Tailscale", detail: "Mesh VPN peers & exit nodes" },
  { id: "dbf", title: "DBF Transit", detail: "Live departures & Commute Buffer" },
  { id: "finance_hub", title: "FinanceHub", detail: "Accounts, cashflow & Beleg-OCR" },
  { id: "mail_hub", title: "MailHub", detail: "Unified mail digest & keepalive" },
  { id: "openwrt", title: "OpenWrt & WoL", detail: "Router health, guest Wi-Fi & wake" },
  { id: "shield_dns", title: "ShieldDNS", detail: "Ad-blocking status & timed pause" },
  { id: "aegis_bot", title: "AegisBot", detail: "Moderation & automation health" },
  { id: "paperless_ngx", title: "Paperless-ngx", detail: "OCR archive & receipt ingest" },
  { id: "virtual_android", title: "Cloud Phone", detail: "Remote virtual Android bridge" },
  { id: "seerr", title: "Seerr", detail: "Movie & series discovery requests" },
  { id: "jellyfin", title: "Jellyfin / Emby", detail: "Library vault & playback status" },
  { id: "private_dns", title: "Private DNS", detail: "Automated DoT network rules" },
  { id: "gemini", title: "Gemini / OmniRoute", detail: "AI cascade & fallback gateway" },
];

export function IntegrationsHubPanel() {
  return (
    <div className="space-y-4">
      <div className="flex items-center gap-2">
        <Plug className="h-4 w-4 text-accent" aria-hidden="true" />
        <h2 className="text-base font-semibold text-text">Connected Integrations (13)</h2>
      </div>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {CONNECTORS.map((c) => (
          <div key={c.id} className="rounded-2xl border border-border bg-surface/60 p-4">
            <div className="flex items-center justify-between gap-2">
              <span className="text-sm font-semibold text-text">{c.title}</span>
              <span className="rounded-full bg-surface px-2 py-0.5 text-[11px] text-text-muted">Built-in</span>
            </div>
            <p className="mt-1 text-xs text-text-muted">{c.detail}</p>
          </div>
        ))}
      </div>
    </div>
  );
}
