// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";
import { hasSessionAuth } from "./sessionAuth";
import type {
  RemoteDeviceDescriptor,
  RemoteSettingsEntry,
  RemoteSettingsGroup,
  RemoteSettingsMutationRequest,
  RemoteSettingsMutationResponse,
  RemoteSettingsSchema,
} from "./remoteSettingsTypes";

/** Sorts local device first, then online devices alphabetically, then offline dimmed at bottom. */
export function sortDevicesForSwitcher(devices: RemoteDeviceDescriptor[]): RemoteDeviceDescriptor[] {
  return [...devices].sort((a, b) => {
    const localDiff = Number(Boolean(b.isLocal)) - Number(Boolean(a.isLocal));
    if (localDiff !== 0) return localDiff;
    const onlineDiff = Number(Boolean(b.online)) - Number(Boolean(a.online));
    if (onlineDiff !== 0) return onlineDiff;
    return a.name.toLowerCase().localeCompare(b.name.toLowerCase());
  });
}

export function applyOptimisticEntryMutation(
  schema: RemoteSettingsSchema,
  req: RemoteSettingsMutationRequest,
): RemoteSettingsSchema {
  const mapGroups = (groups: RemoteSettingsGroup[]): RemoteSettingsGroup[] =>
    groups.map((g) => ({
      ...g,
      entries: g.entries.map((entry): RemoteSettingsEntry => {
        let next = entry;
        if (entry.id === req.entryId) {
          if (req.kind === "toggle" && typeof req.boolValue === "boolean") {
            next = { ...entry, checked: req.boolValue };
          } else if (req.kind === "single_choice" && typeof req.stringValue === "string") {
            next = { ...entry, selectedId: req.stringValue };
          } else if (req.kind === "slider" && typeof req.floatValue === "number") {
            next = { ...entry, value: req.floatValue };
          } else if (req.kind === "text_input" && typeof req.stringValue === "string") {
            next = { ...entry, textValue: req.stringValue };
          }
        }
        return next.groups ? { ...next, groups: mapGroups(next.groups) } : next;
      }),
    }));
  return {
    ...schema,
    sections: schema.sections.map((sec) => ({ ...sec, groups: mapGroups(sec.groups) })),
  };
}

export async function fetchFleetDevices(): Promise<RemoteDeviceDescriptor[]> {
  try {
    if (!(await hasSessionAuth())) return [];
    const res = await apiJson<{ devices?: Array<Record<string, unknown>> }>("/api/v1/devices");
    return (res.devices ?? []).map((d) => ({
      deviceId: String(d.deviceId ?? d.device_id ?? ""),
      name: String(d.name ?? d.device_name ?? d.device_id ?? "Device"),
      platform: (String(d.platform ?? "web_pwa") as RemoteDeviceDescriptor["platform"]),
      online: Boolean(d.online),
      isLocal: Boolean(d.isLocal ?? d.is_local),
      lastSeenIso:
        typeof d.last_active_ts === "number" && d.last_active_ts > 0
          ? new Date(d.last_active_ts * 1000).toISOString()
          : undefined,
    }));
  } catch {
    return [];
  }
}

interface RawShadowField {
  key: string;
  type: string;
  options?: string[];
  default?: unknown;
  title?: string;
}

interface RawShadowGroup {
  id: string;
  title?: string;
  fields?: RawShadowField[];
}

function normalizeShadowToSchema(
  deviceId: string,
  res: {
    schema?: Partial<RemoteSettingsSchema> & { groups?: RawShadowGroup[] };
    reported?: Record<string, unknown>;
    desired?: Record<string, unknown>;
  },
): RemoteSettingsSchema {
  if (res.schema && Array.isArray(res.schema.sections)) {
    return res.schema as RemoteSettingsSchema;
  }
  const values: Record<string, unknown> = { ...(res.reported ?? {}), ...(res.desired ?? {}) };
  const rawGroups = Array.isArray(res.schema?.groups) ? res.schema.groups : [];
  const groups: RemoteSettingsGroup[] = rawGroups.map((g) => ({
    id: g.id,
    title: g.title ?? g.id,
    entries: (g.fields ?? []).map((f): RemoteSettingsEntry => {
      const val = values[f.key] ?? f.default;
      const title = f.title ?? f.key.replace(/_/g, " ");
      if (f.type === "bool" || f.type === "boolean" || f.type === "toggle") {
        return { id: f.key, kind: "toggle", title, checked: Boolean(val) };
      }
      if (f.type === "select" || Array.isArray(f.options)) {
        return {
          id: f.key,
          kind: "single_choice",
          title,
          selectedId: String(val ?? f.default ?? ""),
          options: (f.options ?? []).map((opt) => ({ id: opt, label: opt })),
        };
      }
      if (f.type === "number" || f.type === "slider") {
        return { id: f.key, kind: "slider", title, value: Number(val ?? 0), min: 0, max: 100 };
      }
      return { id: f.key, kind: "text_input", title, textValue: String(val ?? "") };
    }),
  }));
  return {
    deviceId,
    deviceName: deviceId,
    platform: "web_pwa",
    revision: 1,
    updatedAtEpochMs: Date.now(),
    schemaVersion: 1,
    sections: groups.length > 0 ? [{ id: "settings", title: "Device Settings", pillar: "launcher_settings", groups }] : [],
  };
}

export async function fetchRemoteSettingsSchema(deviceId: string): Promise<RemoteSettingsSchema> {
  const res = await apiJson<{
    ok?: boolean;
    schema?: Partial<RemoteSettingsSchema> & { groups?: RawShadowGroup[] };
    reported?: Record<string, unknown>;
    desired?: Record<string, unknown>;
    error?: string;
  }>(`/api/v1/devices/${encodeURIComponent(deviceId)}/settings`);
  if (!res.schema) {
    throw new Error(res.error ?? "Remote settings schema unavailable");
  }
  return normalizeShadowToSchema(deviceId, res);
}

export async function mutateRemoteSetting(
  req: RemoteSettingsMutationRequest,
): Promise<RemoteSettingsMutationResponse> {
  const value =
    req.kind === "toggle"
      ? req.boolValue
      : req.kind === "slider"
        ? req.floatValue
        : req.stringValue;
  const res = await apiJson<{ ok?: boolean; error?: string }>(
    `/api/v1/devices/${encodeURIComponent(req.targetDeviceId)}/settings`,
    {
      method: "PATCH",
      body: JSON.stringify({ desired: { [req.entryId]: value } }),
    },
  );
  return {
    ok: Boolean(res.ok),
    requestId: req.requestId,
    targetDeviceId: req.targetDeviceId,
    entryId: req.entryId,
    revision: 1,
    error: res.error,
  };
}

export function findRemoteEntry(
  schema: RemoteSettingsSchema,
  entryId: string,
): RemoteSettingsEntry | undefined {
  const walkGroups = (groups: RemoteSettingsGroup[]): RemoteSettingsEntry | undefined => {
    for (const g of groups) {
      for (const e of g.entries) {
        if (e.id === entryId) return e;
        if (e.groups) {
          const nested = walkGroups(e.groups);
          if (nested) return nested;
        }
      }
    }
    return undefined;
  };
  for (const sec of schema.sections) {
    const hit = walkGroups(sec.groups);
    if (hit) return hit;
  }
  return undefined;
}
