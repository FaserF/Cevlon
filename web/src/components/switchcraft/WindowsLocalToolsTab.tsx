// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { MonitorOff, Play, Terminal } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  runWindowsRelayAction,
  type SwitchCraftAgentStatus,
  type WindowsRelayAction,
  type WindowsRelayResult,
} from "../../lib/switchcraftApi";

interface LocalToolDef {
  id: WindowsRelayAction;
  titleKey: string;
  descKey: string;
  placeholder: string;
  paramKey: string;
  extraPayload?: Record<string, unknown>;
}

const LOCAL_TOOLS: LocalToolDef[] = [
  { id: "detect", titleKey: "switchcraft.tool_detect", descKey: "switchcraft.tool_detect_desc", placeholder: "C:\\Program Files\\App\\app.exe or HKCU\\Software\\App", paramKey: "target" },
  { id: "sign", titleKey: "switchcraft.tool_sign", descKey: "switchcraft.tool_sign_desc", placeholder: "C:\\Packages\\install.ps1", paramKey: "script_path" },
  { id: "winget_install", titleKey: "switchcraft.tool_winget_install", descKey: "switchcraft.tool_winget_install_desc", placeholder: "7zip.7zip", paramKey: "id", extraPayload: { silent: true } },
  { id: "winget_list", titleKey: "switchcraft.tool_winget_list", descKey: "switchcraft.tool_winget_list_desc", placeholder: "Optional query", paramKey: "query" },
  { id: "winget_validate", titleKey: "switchcraft.tool_winget_validate", descKey: "switchcraft.tool_winget_validate_desc", placeholder: "C:\\Manifests\\Publisher.App", paramKey: "manifest_dir" },
  { id: "brute_force_help", titleKey: "switchcraft.tool_brute_force", descKey: "switchcraft.tool_brute_force_desc", placeholder: "C:\\Temp\\setup.exe", paramKey: "executable_path" },
  { id: "launch_sandbox", titleKey: "switchcraft.tool_sandbox", descKey: "switchcraft.tool_sandbox_desc", placeholder: "C:\\Packages\\test.wsb", paramKey: "wsb_path" },
  { id: "sap_admin", titleKey: "switchcraft.tool_sap", descKey: "switchcraft.tool_sap_desc", placeholder: "C:\\SAP\\Server", paramKey: "server_dir", extraPayload: { command: "list" } },
];

function isRelayReallyOk(res: WindowsRelayResult): boolean {
  if (!res.ok) return false;
  if (res.result && typeof res.result === "object" && "ok" in res.result) {
    return Boolean((res.result as { ok?: unknown }).ok);
  }
  return true;
}

export interface WindowsLocalToolsTabProps {
  agent: SwitchCraftAgentStatus;
  disabled?: boolean;
}

export function WindowsLocalToolsTab({ agent, disabled = false }: WindowsLocalToolsTabProps) {
  const { t } = useI18n();
  const [params, setParams] = useState<Record<string, string>>({});
  const [thumbprint, setThumbprint] = useState("");
  const [running, setRunning] = useState<WindowsRelayAction | null>(null);
  const [results, setResults] = useState<Partial<Record<WindowsRelayAction, WindowsRelayResult>>>({});

  const offline = !agent.online;
  const blocked = disabled || offline;

  const handleRun = async (tool: LocalToolDef) => {
    if (blocked) return;
    setRunning(tool.id);
    try {
      const value = (params[tool.id] ?? "").trim();
      const payload: Record<string, unknown> = { ...(tool.extraPayload ?? {}) };
      if (value) payload[tool.paramKey] = value;
      if (tool.id === "sign" && thumbprint.trim()) payload.cert_thumbprint = thumbprint.trim();
      const res = await runWindowsRelayAction(tool.id, payload);
      setResults((prev) => ({ ...prev, [tool.id]: res }));
    } catch {
      setResults((prev) => ({ ...prev, [tool.id]: { ok: false, action: tool.id, error: t("common.error") } }));
    } finally {
      setRunning(null);
    }
  };

  return (
    <div className="space-y-4">
      {offline && (
        <div role="status" className="flex flex-wrap items-center gap-2 rounded-2xl border border-warn/30 bg-warn-soft px-4 py-3 text-xs text-warn">
          <MonitorOff className="h-4 w-4 shrink-0" aria-hidden="true" />
          <span className="font-semibold">{t("switchcraft.requires_windows_app")}</span>
          <span className="text-text-muted">{t("switchcraft.windows_offline_hint")}</span>
        </div>
      )}
      <div className="grid gap-3 md:grid-cols-2">
        {LOCAL_TOOLS.map((tool) => {
          const res = results[tool.id];
          const succeeded = res ? isRelayReallyOk(res) : false;
          return (
            <div key={tool.id} className="space-y-2 rounded-2xl border border-border bg-surface/70 p-4">
              <div className="flex items-start gap-2">
                <Terminal className="mt-0.5 h-4 w-4 text-accent-text" aria-hidden="true" />
                <div>
                  <div className="text-xs font-semibold text-text">{t(tool.titleKey)}</div>
                  <div className="text-[11px] text-text-muted">{t(tool.descKey)}</div>
                </div>
              </div>
              <input
                type="text"
                disabled={blocked}
                value={params[tool.id] ?? ""}
                onChange={(e) => setParams((p) => ({ ...p, [tool.id]: e.target.value }))}
                placeholder={tool.placeholder}
                className="w-full rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text disabled:opacity-50"
              />
              {tool.id === "sign" && (
                <input
                  type="text"
                  disabled={blocked}
                  value={thumbprint}
                  onChange={(e) => setThumbprint(e.target.value)}
                  placeholder="Cert Thumbprint"
                  className="w-full rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text disabled:opacity-50"
                />
              )}
              <button
                type="button"
                disabled={blocked || running === tool.id}
                onClick={() => void handleRun(tool)}
                className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50"
              >
                <Play className="h-3 w-3" aria-hidden="true" />
                {running === tool.id ? t("common.loading") : t("common.run")}
              </button>
              {res && (
                <pre
                  data-relay-ok={succeeded ? "true" : "false"}
                  className={`max-h-32 overflow-auto rounded-xl p-2 text-[11px] ${
                    succeeded ? "bg-ok-soft text-ok" : "bg-danger-soft text-danger"
                  }`}
                >
                  {JSON.stringify(res.result ?? res, null, 2)}
                </pre>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}
