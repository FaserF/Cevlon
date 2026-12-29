// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";
import type { PluginCatalogMeta, PluginChangelogEntry, PluginSchemaField } from "./pluginsTypes";

export async function fetchPluginSettings(slug: string): Promise<{
  options: Record<string, unknown>;
  secrets?: Record<string, unknown>;
  schema?: Record<string, string> | PluginSchemaField[];
}> {
  const res = await apiJson<{
    options?: Record<string, unknown>;
    settings?: Record<string, unknown>;
    secrets?: Record<string, unknown>;
    schema?: Record<string, string> | PluginSchemaField[];
  }>(`/api/v1/plugins/${encodeURIComponent(slug)}/settings`);
  return {
    options: res.options ?? res.settings ?? {},
    secrets: res.secrets,
    schema: res.schema,
  };
}

export async function saveExtensionOptions(
  extId: string,
  settings: Record<string, unknown>,
  secrets?: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const res = await apiJson<{ settings?: Record<string, unknown>; options?: Record<string, unknown> }>(
    `/api/v1/plugins/${encodeURIComponent(extId)}/settings`,
    { method: "PUT", body: JSON.stringify({ options: settings, settings, ...(secrets ? { secrets } : {}) }) },
  );
  return res.options ?? res.settings ?? settings;
}

export async function fetchPluginState(slug: string): Promise<Record<string, unknown> | null> {
  try {
    const res = await apiJson<{ state?: Record<string, unknown> }>(
      `/api/v1/plugins/${encodeURIComponent(slug)}/state`,
    );
    return res.state ?? null;
  } catch {
    return null;
  }
}

export async function runPluginAction(
  slug: string,
  action: string,
  payload: Record<string, unknown> = {},
): Promise<Record<string, unknown>> {
  return apiJson<Record<string, unknown>>(
    `/api/v1/plugins/${encodeURIComponent(slug)}/actions/${encodeURIComponent(action)}`,
    { method: "POST", body: JSON.stringify(payload) },
  );
}

export async function addPluginRepo(url: string): Promise<Record<string, unknown>> {
  return apiJson<Record<string, unknown>>("/api/v1/plugins/repos", {
    method: "POST",
    body: JSON.stringify({ url: url.trim() }),
  });
}

export async function removePluginRepo(url: string): Promise<Record<string, unknown>> {
  return apiJson<Record<string, unknown>>(`/api/v1/plugins/repos?url=${encodeURIComponent(url.trim())}`, {
    method: "DELETE",
  });
}

export async function fetchPluginCatalog(): Promise<Record<string, PluginCatalogMeta>> {
  try {
    const res = await apiJson<{ plugins?: Array<Record<string, unknown>> }>("/api/v1/plugins/catalog");
    const map: Record<string, PluginCatalogMeta> = {};
    for (const item of res.plugins ?? []) {
      const slug = String(item.slug ?? "").trim();
      if (!slug) continue;
      map[slug] = {
        updated_at: typeof item.updated_at === "string" ? item.updated_at : undefined,
        created_at: typeof item.created_at === "string" ? item.created_at : undefined,
        commit_count: typeof item.commit_count === "number" ? item.commit_count : undefined,
        changelog: Array.isArray(item.changelog) ? (item.changelog as PluginChangelogEntry[]) : undefined,
        docs_markdown: typeof item.docs_markdown === "string" ? item.docs_markdown : undefined,
        store_url: typeof item.store_url === "string" ? item.store_url : undefined,
        docs_url: typeof item.docs_url === "string" ? item.docs_url : undefined,
        source_url: typeof item.source_url === "string" ? item.source_url : undefined,
        issues_url: typeof item.issues_url === "string" ? item.issues_url : undefined,
        my_url: typeof item.my_url === "string" ? item.my_url : undefined,
        app_link: typeof item.app_link === "string" ? item.app_link : undefined,
      };
    }
    return map;
  } catch {
    return {};
  }
}
