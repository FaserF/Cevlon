// SPDX-License-Identifier: GPL-3.0-only
import { apiFetch, apiJson } from "./api";

export interface WindowsAgentInfo {
  agent_id?: string; agent_name?: string; hostname?: string; platform?: string;
  version?: string; capabilities?: string[]; last_seen?: number | string;
}

export interface SwitchCraftAgentStatus {
  online: boolean; windows_agent_online: boolean; agents: WindowsAgentInfo[];
  agent_name?: string; hostname?: string; version?: string; capabilities?: string[]; last_seen_at?: string;
}

export interface SwitchCraftAnalyzeResult {
  filename: string; sha256: string; size_bytes?: number; engine: string;
  product_name?: string; version?: string; silent_install?: string; silent_uninstall?: string;
  msi_product_code?: string; msix_package_family?: string; macos_bundle_id?: string; macos_pkg_id?: string;
  osv_status?: string; osv_vulns?: number; vt_status?: string; vt_detections?: number; notes?: string[];
}

export type PackagingFormat = "powershell" | "psadt_v4" | "macos_sh" | "mobileconfig" | "wsb";

export interface MappedFolderEntry { host_folder: string; sandbox_folder?: string; read_only: boolean; }

export interface PackagingScriptRequest {
  app_name: string; version: string; installer_filename: string; silent_install: string;
  silent_uninstall?: string; detection_key?: string; format: PackagingFormat;
  app_vendor?: string; app_arch?: string; bundle_id?: string; min_os_version?: string;
  payload_type?: string; mapped_folders?: MappedFolderEntry[]; read_only?: boolean; networking?: boolean;
}

export interface PackagingScriptResult {
  ok?: boolean; format: PackagingFormat; filename: string; content: string; files?: Record<string, string>;
}

export interface IntunewinBuildResult {
  ok?: boolean; artifact_id?: string; filename: string; download_url?: string;
  detection_xml?: string; size_bytes?: number; sha256?: string; intunewin_b64?: string;
}

export interface AiSuggestResult {
  ok?: boolean; silent_install?: string; silent_uninstall?: string; detection_key?: string;
  rationale?: string; suggestion?: string; model?: string;
}

export interface IntuneAppItem { id: string; display_name: string; version?: string; platform?: string; assignment_count?: number; }
export interface IntuneScriptItem { id: string; display_name: string; platform?: string; last_run_status?: string; }
export interface IntuneAssignmentItem { id: string; intent?: string; target?: Record<string, unknown>; }
export interface IntunePermissionCheck { valid_jwt: boolean; roles: string[]; scopes: string[]; missing_recommended: string[]; }
export interface SwitchCraftArtifactItem { artifact_id: string; filename: string; size_bytes: number; created_at: number; download_url: string; }
export interface SwitchCraftDashboardData {
  ok: boolean;
  totals: { history: number; library: number; stacks: number; artifacts: number; artifact_bytes: number; windows_agents_online: number };
  installer_breakdown: Record<string, number>;
  daily_activity: Array<{ date: string; count: number }>;
  recent_history: Array<Record<string, unknown>>;
  artifacts: SwitchCraftArtifactItem[];
}
export interface AiChatMessage { role: "user" | "assistant"; content: string; source?: string; }
export interface GistSyncResult { ok: boolean; gist_id?: string; html_url?: string; updated_at?: string; action?: string; error?: string; }

export interface WingetPackage {
  id: string; package_identifier?: string; name: string; version: string; latest_version?: string;
  publisher?: string; description?: string; homepage?: string; license?: string; tags?: string[]; source?: string;
}

export interface WingetPackageDetail extends WingetPackage {
  installers?: Array<{ architecture?: string; installer_type?: string; installer_url?: string; installer_sha256?: string; scope?: string }>;
  silent_switches?: string; notes?: string[];
}

export interface WingetManifestBundle {
  ok?: boolean; package_id: string; version: string; files: Record<string, string>;
  installer_yaml: string; locale_yaml: string; version_yaml: string;
}

export interface CommunitySwitchEntry {
  id?: string; name: string; installer_type?: string; silent_install: string;
  silent_uninstall?: string; publisher?: string; notes?: string;
}

export interface SwitchCraftStack {
  id: string; name: string; description?: string; app_ids: string[];
  created_at?: string | number; updated_at?: string | number;
}

export interface SwitchCraftLibraryItem {
  id: string; name: string; version?: string; installer_type?: string;
  silent_install?: string; silent_uninstall?: string; notes?: string; created_at?: string | number;
}

export interface SwitchCraftHistoryItem {
  id: string; filename: string; engine: string; sha256?: string; product_name?: string; created_at: string | number;
}

export type WindowsRelayAction =
  | "detect" | "sign" | "winget_install" | "winget_list" | "winget_validate" | "brute_force_help" | "launch_sandbox" | "sap_admin";

export interface WindowsRelayResult {
  ok: boolean; action: WindowsRelayAction; output?: string; error?: string;
  message?: string; status?: string; task_id?: string; result?: unknown;
}

export function formatSwitchCraftTime(value?: string | number): string {
  if (value === undefined || value === null || value === "") return "";
  if (typeof value === "number") {
    return Number.isFinite(value) ? new Date(value).toISOString().slice(0, 16).replace("T", " ") : "";
  }
  return String(value).slice(0, 16).replace("T", " ");
}

const asArray = <T>(val: unknown): T[] => (Array.isArray(val) ? (val as T[]) : []);
const unwrapItems = <T>(res: unknown): T[] =>
  Array.isArray(res) ? (res as T[]) : res && typeof res === "object" ? asArray<T>((res as Record<string, unknown>).items) : [];
const unwrapSingle = <T>(res: unknown): T =>
  res && typeof res === "object" && "item" in res ? (res as { item: T }).item : (res as T);

export const normalizeStack = (raw: Record<string, unknown>): SwitchCraftStack => ({
  id: String(raw.id ?? ""),
  name: String(raw.name ?? ""),
  description: typeof raw.description === "string" ? raw.description : undefined,
  app_ids: Array.isArray(raw.app_ids) ? raw.app_ids.map(String) : [],
  created_at: raw.created_at as string | number | undefined,
  updated_at: raw.updated_at as string | number | undefined,
});

export const normalizeHistory = (raw: Record<string, unknown>): SwitchCraftHistoryItem => ({
  id: String(raw.id ?? ""),
  filename: String(raw.filename ?? raw.file_name ?? "unknown"),
  engine: String(raw.engine ?? raw.installer_type ?? "unknown"),
  sha256: typeof raw.sha256 === "string" ? raw.sha256 : undefined,
  product_name: typeof raw.product_name === "string" ? raw.product_name : undefined,
  created_at: (raw.created_at as string | number | undefined) ?? "",
});

export function normalizeWingetPackage(raw: Record<string, unknown>): WingetPackage {
  const id = String(raw.id ?? raw.package_identifier ?? "");
  const version = String(raw.version ?? raw.latest_version ?? "");
  return {
    id, package_identifier: id, name: String(raw.name ?? id), version, latest_version: version,
    publisher: typeof raw.publisher === "string" ? raw.publisher : undefined,
    description: typeof raw.description === "string" ? raw.description : undefined,
    homepage: typeof raw.homepage === "string" ? raw.homepage : undefined,
    license: typeof raw.license === "string" ? raw.license : undefined,
    tags: Array.isArray(raw.tags) ? raw.tags.map(String) : undefined,
    source: typeof raw.source === "string" ? raw.source : undefined,
  };
}

export async function fetchSwitchCraftAgentStatus(): Promise<SwitchCraftAgentStatus> {
  try {
    const res = await apiJson<{ windows_agent_online?: boolean; agents?: WindowsAgentInfo[]; online?: boolean }>(
      "/api/v1/switchcraft/windows-agent/status",
    );
    const agents = asArray<WindowsAgentInfo>(res.agents);
    const online = Boolean(res.windows_agent_online ?? res.online ?? agents.length > 0);
    const first = agents[0];
    return {
      online, windows_agent_online: online, agents,
      agent_name: first?.agent_name ?? first?.hostname ?? first?.agent_id,
      hostname: first?.hostname, version: first?.version, capabilities: first?.capabilities,
      last_seen_at: first?.last_seen !== undefined ? formatSwitchCraftTime(first.last_seen) : undefined,
    };
  } catch {
    return { online: false, windows_agent_online: false, agents: [] };
  }
}

export async function analyzeInstaller(
  file: File,
  opts?: { check_vt?: boolean; osv_packages?: Array<{ name: string; version: string }> | string },
): Promise<SwitchCraftAnalyzeResult> {
  const form = new FormData();
  form.append("file", file);
  if (opts?.check_vt) form.append("check_vt", "true");
  if (opts?.osv_packages) {
    form.append("osv_packages", typeof opts.osv_packages === "string" ? opts.osv_packages : JSON.stringify(opts.osv_packages));
  }
  const resp = await apiFetch("/api/v1/switchcraft/analyze", { method: "POST", body: form });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  const raw = (await resp.json()) as Record<string, unknown>;
  const nested = (raw.analysis && typeof raw.analysis === "object" ? raw.analysis : {}) as Record<string, unknown>;
  const pick = <T>(key: string, alt?: string): T | undefined =>
    (raw[key] ?? nested[key] ?? (alt ? raw[alt] ?? nested[alt] : undefined)) as T | undefined;
  return {
    filename: String(pick<string>("filename", "file_name") ?? file.name),
    sha256: String(pick<string>("sha256") ?? ""),
    size_bytes: pick<number>("size_bytes"),
    engine: String(pick<string>("engine", "installer_type") ?? "unknown"),
    product_name: pick<string>("product_name"), version: pick<string>("version", "product_version"),
    silent_install: pick<string>("silent_install", "silent_args"), silent_uninstall: pick<string>("silent_uninstall"),
    msi_product_code: pick<string>("msi_product_code", "product_code"), msix_package_family: pick<string>("msix_package_family"),
    macos_bundle_id: pick<string>("macos_bundle_id", "bundle_id"), macos_pkg_id: pick<string>("macos_pkg_id"),
    osv_status: pick<string>("osv_status"), osv_vulns: pick<number>("osv_vulns"),
    vt_status: pick<string>("vt_status"), vt_detections: pick<number>("vt_detections"),
    notes: Array.isArray(pick("notes")) ? (pick<string[]>("notes") as string[]) : undefined,
  };
}

export async function generatePackagingScript(req: PackagingScriptRequest): Promise<PackagingScriptResult> {
  let path = "/api/v1/switchcraft/generate/ps";
  let payload: Record<string, unknown>;
  if (req.format === "psadt_v4") {
    path = "/api/v1/switchcraft/generate/psadt";
    payload = {
      app_name: req.app_name, app_vendor: req.app_vendor || "Unknown Vendor", app_arch: req.app_arch || "x64",
      version: req.version, app_version: req.version, installer_file: req.installer_filename,
      install_args: req.silent_install, uninstall_args: req.silent_uninstall,
    };
  } else if (req.format === "macos_sh" || req.format === "mobileconfig") {
    path = "/api/v1/switchcraft/generate/macos";
    payload = {
      app_name: req.app_name, product_name: req.app_name, version: req.version, product_version: req.version,
      installer_file: req.installer_filename, bundle_id: req.bundle_id || undefined,
      min_os_version: req.min_os_version || undefined, payload_type: req.payload_type || undefined,
      include_mobileconfig: req.format === "mobileconfig",
    };
  } else if (req.format === "wsb") {
    path = "/api/v1/switchcraft/generate/wsb";
    payload = {
      mapped_folders: req.mapped_folders?.length
        ? req.mapped_folders
        : [{ host_folder: "C:\\Packages", read_only: req.read_only ?? true }],
      default_read_only: req.read_only ?? true, networking: req.networking ?? false,
      logon_command: req.silent_install || undefined,
    };
  } else {
    payload = {
      app_name: req.app_name, version: req.version, installer_file: req.installer_filename,
      install_args: req.silent_install, uninstall_args: req.silent_uninstall, product_code: req.detection_key || undefined,
    };
  }
  const res = await apiJson<Record<string, unknown>>(path, { method: "POST", body: JSON.stringify(payload) });
  const files = res.files && typeof res.files === "object" ? (res.files as Record<string, string>) : undefined;
  const content = String(
    res.content ?? (req.format === "mobileconfig" ? res.mobileconfig : undefined) ?? res.script ?? res.wsb ?? "",
  );
  return {
    ok: res.ok !== false, format: req.format,
    filename: String(res.filename ?? (req.format === "wsb" ? "sandbox.wsb" : "script.txt")),
    content, files,
  };
}

export async function buildIntunewinPackage(
  file: File,
  opts?: { setup_file?: string; package_name?: string; output_filename?: string; return_base64?: boolean },
): Promise<IntunewinBuildResult> {
  const form = new FormData();
  form.append("file", file);
  if (opts?.setup_file) form.append("setup_file", opts.setup_file);
  if (opts?.package_name) form.append("package_name", opts.package_name);
  if (opts?.output_filename) form.append("output_filename", opts.output_filename);
  if (opts?.return_base64 !== undefined) form.append("return_base64", String(opts.return_base64));
  const resp = await apiFetch("/api/v1/switchcraft/intunewin", { method: "POST", body: form });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  const raw = (await resp.json()) as Record<string, unknown>;
  return {
    ok: raw.ok !== false,
    artifact_id: typeof raw.artifact_id === "string" ? raw.artifact_id : undefined,
    filename: String(raw.filename ?? raw.output_filename ?? `${file.name}.intunewin`),
    download_url: typeof raw.download_url === "string" ? raw.download_url : undefined,
    detection_xml: typeof raw.detection_xml === "string" ? raw.detection_xml : undefined,
    size_bytes: typeof raw.size_bytes === "number" ? raw.size_bytes : (raw.encrypted_size as number | undefined),
    sha256: typeof raw.sha256 === "string" ? raw.sha256 : undefined,
    intunewin_b64: typeof raw.intunewin_b64 === "string" ? raw.intunewin_b64 : undefined,
  };
}

export const suggestWithOmniRoute = (req: { app_name: string; installer_filename: string; engine?: string }): Promise<AiSuggestResult> =>
  apiJson<AiSuggestResult>("/api/v1/switchcraft/ai/suggest", {
    method: "POST",
    body: JSON.stringify({ prompt: `Suggest silent install/uninstall switches and detection key for ${req.app_name} (${req.installer_filename})`, context: req, ...req }),
  });

export const fetchIntuneApps = async (): Promise<IntuneAppItem[]> =>
  asArray<IntuneAppItem>((await apiJson<{ apps?: IntuneAppItem[] }>("/api/v1/switchcraft/intune/apps")).apps);

export async function uploadIntuneApp(form: FormData): Promise<Record<string, unknown>> {
  const resp = await apiFetch("/api/v1/switchcraft/intune/apps/upload", { method: "POST", body: form });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  return (await resp.json()) as Record<string, unknown>;
}

export const fetchIntuneScripts = async (kind = "powershell"): Promise<IntuneScriptItem[]> =>
  asArray<IntuneScriptItem>((await apiJson<{ scripts?: IntuneScriptItem[] }>(`/api/v1/switchcraft/intune/scripts?kind=${encodeURIComponent(kind)}`)).scripts);

export const createIntuneScript = (payload: Record<string, unknown>): Promise<Record<string, unknown>> =>
  apiJson("/api/v1/switchcraft/intune/scripts", { method: "POST", body: JSON.stringify(payload) });

export const deleteIntuneScript = (scriptId: string, kind = "powershell"): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/intune/scripts/${encodeURIComponent(scriptId)}?kind=${encodeURIComponent(kind)}`, { method: "DELETE" });

export const deleteIntuneApp = (appId: string): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/intune/apps/${encodeURIComponent(appId)}`, { method: "DELETE" });

export const fetchIntuneAppAssignments = async (appId: string): Promise<IntuneAssignmentItem[]> =>
  asArray<IntuneAssignmentItem>((await apiJson<{ assignments?: IntuneAssignmentItem[] }>(`/api/v1/switchcraft/intune/apps/${encodeURIComponent(appId)}/assignments`)).assignments);

export const assignIntuneApp = (appId: string, groupId: string, intent = "required"): Promise<Record<string, unknown>> =>
  apiJson("/api/v1/switchcraft/intune/apps", { method: "POST", body: JSON.stringify({ action: "assign", app_id: appId, group_id: groupId, intent }) });

export const deleteIntuneAppAssignment = (appId: string, assignmentId: string): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/intune/apps/${encodeURIComponent(appId)}/assignments/${encodeURIComponent(assignmentId)}`, { method: "DELETE" });

export const addIntuneSupersedence = (childAppId: string, parentAppId: string, uninstallPrevious = true): Promise<Record<string, unknown>> =>
  apiJson(`/api/v1/switchcraft/intune/apps/${encodeURIComponent(childAppId)}/supersedence`, {
    method: "POST", body: JSON.stringify({ parent_app_id: parentAppId, uninstall_previous: uninstallPrevious }),
  });

export const fetchIntunePermissions = (): Promise<IntunePermissionCheck> =>
  apiJson<IntunePermissionCheck>("/api/v1/switchcraft/intune/permissions");

export const fetchGithubScripts = async (repo = "FaserF/SwitchCraft", path = "scripts"): Promise<Array<Record<string, unknown>>> =>
  asArray((await apiJson<{ scripts?: Array<Record<string, unknown>> }>(`/api/v1/switchcraft/intune/github-scripts?repo=${encodeURIComponent(repo)}&path=${encodeURIComponent(path)}`)).scripts);

export const fetchIntuneNews = async (limit = 6): Promise<Array<{ title: string; link: string; published: string }>> =>
  asArray((await apiJson<{ items?: Array<{ title: string; link: string; published: string }> }>(`/api/v1/switchcraft/intune/news?limit=${limit}`)).items);

export const toggleLauncherPlugin = (slug: string, enabled: boolean): Promise<{ ok: boolean; slug: string; enabled: boolean }> =>
  apiJson(`/api/v1/launcher/plugins/${encodeURIComponent(slug)}/toggle`, { method: "POST", body: JSON.stringify({ enabled }) });

export const fetchSwitchCraftDashboard = (): Promise<SwitchCraftDashboardData> =>
  apiJson<SwitchCraftDashboardData>("/api/v1/switchcraft/dashboard");

export const analyzeInstallerUrl = (url: string, checkVt = false): Promise<SwitchCraftAnalyzeResult> =>
  apiJson<SwitchCraftAnalyzeResult>("/api/v1/switchcraft/analyze-url", { method: "POST", body: JSON.stringify({ url, check_vt: checkVt }) });

export const fetchArtifacts = async (): Promise<SwitchCraftArtifactItem[]> =>
  asArray<SwitchCraftArtifactItem>((await apiJson<{ artifacts?: SwitchCraftArtifactItem[] }>("/api/v1/switchcraft/artifacts")).artifacts);

export const deleteArtifact = (artifactId: string): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/artifacts/${encodeURIComponent(artifactId)}`, { method: "DELETE" });

export const hashWingetUrl = (url: string): Promise<{ ok: boolean; sha256: string; size_bytes: number; url: string }> =>
  apiJson("/api/v1/switchcraft/winget/hash-url", { method: "POST", body: JSON.stringify({ url }) });

export const exportWingetJson = (packageIds: string[]): Promise<{ ok: boolean; export: Record<string, unknown> }> =>
  apiJson("/api/v1/switchcraft/winget/export", { method: "POST", body: JSON.stringify({ package_ids: packageIds }) });

export const deploySwitchCraftStack = (stackId: string, mode: "script" | "windows_relay" = "script", agentId?: string): Promise<Record<string, unknown>> =>
  apiJson(`/api/v1/switchcraft/stacks/${encodeURIComponent(stackId)}/deploy`, { method: "POST", body: JSON.stringify({ mode, agent_id: agentId }) });

export const clearSwitchCraftHistory = (): Promise<{ ok: boolean; removed: number }> =>
  apiJson("/api/v1/switchcraft/history", { method: "DELETE" });

export const sendAiChat = (messages: AiChatMessage[], context?: Record<string, unknown>): Promise<{ ok: boolean; reply: string; source?: string }> =>
  apiJson("/api/v1/switchcraft/ai/chat", { method: "POST", body: JSON.stringify({ messages, context }) });

export const fetchGistSyncStatus = (): Promise<{ ok: boolean; configured: boolean }> =>
  apiJson("/api/v1/switchcraft/gist-sync/status");

export const pushGistSync = (token?: string, gistId?: string): Promise<GistSyncResult> =>
  apiJson("/api/v1/switchcraft/gist-sync/push", { method: "POST", body: JSON.stringify({ token, gist_id: gistId }) });

export const pullGistSync = (token?: string, gistId?: string): Promise<GistSyncResult> =>
  apiJson("/api/v1/switchcraft/gist-sync/pull", { method: "POST", body: JSON.stringify({ token, gist_id: gistId }) });

export const startGistDeviceFlow = (clientId: string): Promise<Record<string, unknown>> =>
  apiJson("/api/v1/switchcraft/gist-sync/device-start", { method: "POST", body: JSON.stringify({ client_id: clientId }) });

export const pollGistDeviceFlow = (clientId: string, deviceCode: string): Promise<Record<string, unknown>> =>
  apiJson("/api/v1/switchcraft/gist-sync/device-poll", { method: "POST", body: JSON.stringify({ client_id: clientId, device_code: deviceCode }) });

export const buildCommunityContribution = (entry: Record<string, unknown>): Promise<{ ok: boolean; title: string; body: string; issue_url: string }> =>
  apiJson("/api/v1/switchcraft/community-switches/contribute", { method: "POST", body: JSON.stringify(entry) });

export async function searchWingetPackages(query: string): Promise<WingetPackage[]> {
  const res = await apiJson<{ packages?: Array<Record<string, unknown>> }>(`/api/v1/switchcraft/winget/search?q=${encodeURIComponent(query.trim())}`);
  return asArray<Record<string, unknown>>(res.packages).map(normalizeWingetPackage);
}

export async function fetchWingetPackageDetail(pkgId: string): Promise<WingetPackageDetail> {
  const res = await apiJson<Record<string, unknown>>(`/api/v1/switchcraft/winget/package/${encodeURIComponent(pkgId)}`);
  const inner = (res.package && typeof res.package === "object" ? res.package : res) as Record<string, unknown>;
  return {
    ...normalizeWingetPackage(inner),
    installers: asArray(inner.installers),
    silent_switches: typeof inner.silent_switches === "string" ? inner.silent_switches : undefined,
    notes: Array.isArray(inner.notes) ? inner.notes.map(String) : undefined,
  };
}

export async function generateWingetManifest(req: {
  package_identifier: string; package_name: string; package_version: string; publisher?: string;
  installer_url?: string; installer_sha256?: string; installer_type?: string; architecture?: string;
  short_description?: string; license_name?: string;
}): Promise<WingetManifestBundle> {
  const res = await apiJson<Record<string, unknown>>("/api/v1/switchcraft/generate/winget-manifest", {
    method: "POST",
    body: JSON.stringify({
      package_identifier: req.package_identifier, package_name: req.package_name, package_version: req.package_version,
      publisher: req.publisher ?? "Unknown", short_description: req.short_description ?? req.package_name,
      license_name: req.license_name ?? "Proprietary",
      installers: req.installer_url
        ? [{ architecture: req.architecture ?? "x64", installer_url: req.installer_url, installer_sha256: req.installer_sha256 ?? "", installer_type: req.installer_type ?? "exe" }]
        : [],
    }),
  });
  const files = (res.files && typeof res.files === "object" ? res.files : {}) as Record<string, string>;
  const fileKeys = Object.keys(files);
  const installerYaml = String(files[fileKeys.find((k) => k.includes(".installer.")) ?? ""] ?? res.installer_yaml ?? res.content ?? "");
  const localeYaml = String(files[fileKeys.find((k) => k.includes(".locale.")) ?? ""] ?? res.locale_yaml ?? "");
  const versionYaml = String(files[fileKeys.find((k) => !k.includes(".installer.") && !k.includes(".locale.")) ?? ""] ?? res.version_yaml ?? "");
  const pkgId = String(res.package_identifier ?? req.package_identifier);
  return {
    ok: res.ok !== false, package_id: pkgId, version: String(res.package_version ?? req.package_version),
    files: fileKeys.length > 0 ? files : { [`${pkgId}.installer.yaml`]: installerYaml, [`${pkgId}.locale.en-US.yaml`]: localeYaml, [`${pkgId}.yaml`]: versionYaml },
    installer_yaml: installerYaml, locale_yaml: localeYaml, version_yaml: versionYaml,
  };
}

export async function searchCommunitySwitches(query: string): Promise<CommunitySwitchEntry[]> {
  const res = await apiJson<Record<string, unknown>>(`/api/v1/switchcraft/community-switches?q=${encodeURIComponent(query.trim())}`);
  return asArray<CommunitySwitchEntry>(res.items ?? res.switches ?? res.entries ?? res);
}

export const fetchHistory = async (): Promise<SwitchCraftHistoryItem[]> =>
  unwrapItems<Record<string, unknown>>(await apiJson("/api/v1/switchcraft/history")).map(normalizeHistory);
export const deleteHistoryItem = async (id: string): Promise<void> => {
  await apiJson(`/api/v1/switchcraft/history/${encodeURIComponent(id)}`, { method: "DELETE" });
};
export const fetchLibrary = async (): Promise<SwitchCraftLibraryItem[]> =>
  unwrapItems<SwitchCraftLibraryItem>(await apiJson("/api/v1/switchcraft/library"));
export const saveLibraryItem = async (item: Omit<SwitchCraftLibraryItem, "id">): Promise<SwitchCraftLibraryItem> =>
  unwrapSingle<SwitchCraftLibraryItem>(await apiJson("/api/v1/switchcraft/library", { method: "POST", body: JSON.stringify(item) }));
export const deleteLibraryItem = async (id: string): Promise<void> => {
  await apiJson(`/api/v1/switchcraft/library/${encodeURIComponent(id)}`, { method: "DELETE" });
};
export const fetchStacks = async (): Promise<SwitchCraftStack[]> =>
  unwrapItems<Record<string, unknown>>(await apiJson("/api/v1/switchcraft/stacks")).map(normalizeStack);
export const saveSwitchCraftStack = async (stack: { name: string; description?: string; app_ids: string[] }): Promise<SwitchCraftStack> =>
  normalizeStack(unwrapSingle<Record<string, unknown>>(await apiJson("/api/v1/switchcraft/stacks", { method: "POST", body: JSON.stringify(stack) })));
export const deleteSwitchCraftStack = async (id: string): Promise<void> => {
  await apiJson(`/api/v1/switchcraft/stacks/${encodeURIComponent(id)}`, { method: "DELETE" });
};
export const runWindowsRelayAction = (action: WindowsRelayAction, payload: Record<string, unknown>): Promise<WindowsRelayResult> =>
  apiJson<WindowsRelayResult>(`/api/v1/switchcraft/windows-relay/${encodeURIComponent(action)}`, { method: "POST", body: JSON.stringify(payload) });

export const fetchEntraUsers = (search = ""): Promise<{ ok: boolean; users?: Array<{ id: string; displayName?: string; userPrincipalName?: string; accountEnabled?: boolean }> }> =>
  apiJson(`/api/v1/switchcraft/entra/users?search=${encodeURIComponent(search.trim())}`);
export const fetchEntraGroups = (): Promise<{ ok: boolean; groups?: Array<{ id: string; displayName?: string }> }> =>
  apiJson("/api/v1/switchcraft/entra/groups");
export const runEntraUserAction = (userId: string, action: string, extra: Record<string, unknown> = {}): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/entra/users/${encodeURIComponent(userId)}/actions`, {
    method: "POST",
    body: JSON.stringify({ action, ...extra }),
  });
export const fetchDirectoryUsers = (search = ""): Promise<{ ok: boolean; mode?: string; users?: Array<{ dn?: string; attrs?: Record<string, unknown> }> }> =>
  apiJson(`/api/v1/switchcraft/directory/users?search=${encodeURIComponent(search.trim())}`);
export const fetchExchangeMailboxes = (): Promise<{ ok: boolean; mailboxes?: Array<{ id: string; displayName?: string; mail?: string }> }> =>
  apiJson("/api/v1/switchcraft/exchange/mailboxes");
export const fetchSwitchCraftTickets = (provider = ""): Promise<{ ok: boolean; provider?: string; tickets?: Array<Record<string, unknown>> }> =>
  apiJson(`/api/v1/switchcraft/tickets?provider=${encodeURIComponent(provider)}`);
export const createSwitchCraftTicket = (payload: { provider: string; title: string; description: string; project_key?: string }): Promise<{ ok: boolean; ticket_id?: string }> =>
  apiJson("/api/v1/switchcraft/tickets", { method: "POST", body: JSON.stringify(payload) });

export function downloadTextFile(filename: string, content: string, mime = "text/plain;charset=utf-8"): void {
  const blob = new Blob([content], { type: mime });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  URL.revokeObjectURL(url);
}
