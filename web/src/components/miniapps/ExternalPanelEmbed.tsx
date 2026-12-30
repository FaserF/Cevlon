import { useEffect, useState } from "react";
import { ExternalLink, RefreshCw } from "lucide-react";
import { fetchSetupStatus, type SetupConfig } from "../../lib/api";
import { loadPwaApps, visiblePwaApps, type PwaAppEntry } from "../../lib/pwaAppsApi";

export type ExternalPanelKind = "finance" | "monitor" | "knowledge" | "ha_automations";

interface PanelMeta {
  title: string;
  setupHint: string;
}

const PANEL_META: Record<ExternalPanelKind, PanelMeta> = {
  finance: {
    title: "Finance Hub (Home Assistant)",
    setupHint: "Configure Home Assistant URL in Setup to open /finance-hub.",
  },
  monitor: {
    title: "Komodo Monitor",
    setupHint: "Add a Komodo PWA entry or configure komodo_url in Hub integrations.",
  },
  knowledge: {
    title: "Knowledge (Wiki.js / Paperless)",
    setupHint: "Add a Wiki.js or Paperless PWA entry in Hub settings.",
  },
  ha_automations: {
    title: "Home Assistant Automations",
    setupHint: "Configure Home Assistant URL in Setup to open /config/automation.",
  },
};

function findPwaUrl(apps: PwaAppEntry[], keywords: string[]): string | null {
  const match = apps.find((app) => {
    const hay = `${app.id} ${app.name} ${app.url}`.toLowerCase();
    return keywords.some((kw) => hay.includes(kw));
  });
  return match?.url?.trim() || null;
}

function resolveTargetUrl(
  kind: ExternalPanelKind,
  config: SetupConfig | null,
  pwas: PwaAppEntry[],
): string | null {
  const ints = config?.integrations ?? {};
  const haBase = (ints.home_assistant_url ?? "").trim().replace(/\/+$/, "");

  switch (kind) {
    case "finance":
      return haBase ? `${haBase}/finance-hub` : findPwaUrl(pwas, ["finance-hub", "finance"]);
    case "ha_automations":
      return haBase ? `${haBase}/config/automation` : null;
    case "monitor":
      return (ints.komodo_url ?? "").trim() || findPwaUrl(pwas, ["komodo"]);
    case "knowledge":
      return (
        (ints.wikijs_url ?? "").trim() ||
        findPwaUrl(pwas, ["wikijs", "wiki.js", "wiki"]) ||
        (ints.paperless_url ?? "").trim() ||
        findPwaUrl(pwas, ["paperless", "paperless-ngx"])
      );
  }
}

export function ExternalPanelEmbed({ kind }: { kind: ExternalPanelKind }) {
  const [config, setConfig] = useState<SetupConfig | null>(null);
  const [pwas, setPwas] = useState<PwaAppEntry[]>([]);
  const [reloadKey, setReloadKey] = useState(0);
  const [loaded, setLoaded] = useState(false);

  useEffect(() => {
    let active = true;
    setPwas(visiblePwaApps(loadPwaApps()));
    fetchSetupStatus()
      .then((res) => {
        if (active) setConfig(res);
      })
      .catch(() => {
        // Fallback cleanly to local PWA entries when hub setup endpoint is unavailable.
      })
      .finally(() => {
        if (active) setLoaded(true);
      });
    return () => {
      active = false;
    };
  }, []);

  const meta = PANEL_META[kind];
  const targetUrl = resolveTargetUrl(kind, config, pwas);

  if (!targetUrl) {
    return (
      <div className="rounded-2xl border border-border bg-surface/50 p-6 text-center">
        <div className="text-sm font-semibold text-text">{meta.title}</div>
        <p className="mt-1.5 text-xs text-text-muted">
          {loaded ? meta.setupHint : "Loading configured endpoint..."}
        </p>
      </div>
    );
  }

  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-surface/60 px-3 py-2">
        <div className="min-w-0 truncate text-xs font-medium text-text">{meta.title}</div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setReloadKey((k) => k + 1)}
            className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface px-2.5 py-1 text-xs text-text hover:border-accent/40 focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" /> Reload
          </button>
          <a
            href={targetUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1 rounded-lg bg-accent px-2.5 py-1 text-xs font-medium text-on-accent hover:bg-accent-hover focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" /> Open in new tab
          </a>
        </div>
      </div>
      <iframe
        key={`${targetUrl}-${reloadKey}`}
        src={targetUrl}
        title={meta.title}
        className="h-[72vh] w-full rounded-2xl border border-border bg-surface"
        sandbox="allow-same-origin allow-scripts allow-forms allow-popups allow-downloads"
        referrerPolicy="no-referrer-when-downgrade"
      />
      <p className="text-[11px] text-text-muted">
        If the embedded view is blocked by X-Frame-Options or CSP, use &ldquo;Open in new tab&rdquo;.
      </p>
    </div>
  );
}
