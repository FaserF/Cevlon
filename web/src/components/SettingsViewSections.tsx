// SPDX-License-Identifier: GPL-3.0-only
import { ArrowUpCircle, BookOpen, ExternalLink, Info } from "lucide-react";
import { APP_IDENTITY } from "../config/appIdentity";
import type { PluginSettingsContribution, UnifiedSettingsGroupId } from "../lib/uiCoreContracts";
import { DndSettingsSection } from "./dnd/DndSettingsSection";
import { PluginSettingsRenderer } from "./PluginSettingsRenderer";

export function SettingsDynamicPluginGroup({
  groupId,
  contributions,
  onSaved,
}: {
  groupId: UnifiedSettingsGroupId;
  contributions: readonly PluginSettingsContribution[];
  onSaved?: (slug: string, options: Record<string, unknown>) => void;
}) {
  const matching = contributions.filter((c) => c.placement.targetGroup === groupId);
  if (matching.length === 0) return null;
  return (
    <div className="space-y-4">
      {matching.map((contrib) => (
        <PluginSettingsRenderer key={`${groupId}:${contrib.slug}`} contribution={contrib} onSaved={onSaved} />
      ))}
    </div>
  );
}

export function SettingsRuntimeFlagsCard({
  features,
  onToggleFeature,
  t,
}: {
  features: Record<string, boolean>;
  onToggleFeature: (featureId: string) => void;
  t: (key: string, params?: Record<string, string | number>) => string;
}) {
  const entries = Object.entries(features);
  if (entries.length === 0) {
    return <DndSettingsSection />;
  }

  const labelFor = (id: string) => {
    const key = `settings.plugin_${id}`;
    const translated = t(key);
    if (translated !== key) return translated;
    return id.replace(/[_-]+/g, " ").replace(/\b\w/g, (c) => c.toUpperCase());
  };

  return (
    <>
      <section className="space-y-3 rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
        <div>
          <h3 className="text-base font-normal text-text">{t("settings.plugins")}</h3>
          <p className="text-[0.8125rem] text-text-muted">{t("settings.plugins_note")}</p>
        </div>
        <div className="flex flex-col gap-[2px] overflow-hidden rounded-[24px]">
          {entries.map(([id, enabled]) => {
            const on = Boolean(enabled);
            const label = labelFor(id);
            return (
              <div
                key={id}
                className="flex items-center justify-between rounded-[4px] bg-[var(--faserf-surface-3)] px-4 py-3 text-base font-normal first:rounded-t-[24px] last:rounded-b-[24px]"
              >
                <span className="text-text">{label}</span>
                <button
                  type="button"
                  role="switch"
                  aria-checked={on}
                  aria-label={label}
                  onClick={() => onToggleFeature(id)}
                  className={`rounded-lg px-3 py-1 text-xs font-semibold transition ${
                    on
                      ? "bg-ok-soft text-ok ring-1 ring-ok/30"
                      : "bg-surface-2 text-text-muted hover:text-text"
                  }`}
                >
                  {on ? t("common.enabled") : t("common.disabled")}
                </button>
              </div>
            );
          })}
        </div>
      </section>
      <DndSettingsSection />
    </>
  );
}

export function SettingsUpdatesAboutSections({
  appVersion,
  releaseDate,
  releasesUrl,
  repoUrl,
  docsUrl,
}: {
  appVersion: string;
  releaseDate: string;
  releasesUrl: string;
  repoUrl: string;
  docsUrl: string;
}) {
  return (
    <>
      <section
        id="settings-pillar-about"
        className="space-y-3 rounded-[24px] bg-[var(--faserf-surface-2)] p-5 scroll-mt-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
            <Info className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            About
          </h3>
          <span className="inline-flex items-center gap-1 rounded-full bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 text-xs font-medium text-[var(--faserf-text-muted)]">
            <ArrowUpCircle className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
            v{appVersion} · Stable
          </span>
        </div>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-3">
            <div className="text-[11px] font-medium text-[var(--faserf-text-muted)]">App</div>
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">{APP_IDENTITY.displayName}</div>
          </div>
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-3">
            <div className="text-[11px] font-medium text-[var(--faserf-text-muted)]">Version</div>
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">v{appVersion}</div>
          </div>
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-3">
            <div className="text-[11px] font-medium text-[var(--faserf-text-muted)]">Release Date</div>
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">{releaseDate}</div>
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          <a
            href={releasesUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            GitHub Releases
          </a>
          <a
            href={repoUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            Repository
          </a>
          <a
            href={docsUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <BookOpen className="h-3.5 w-3.5" aria-hidden="true" />
            Documentation
          </a>
        </div>
      </section>
    </>
  );
}
