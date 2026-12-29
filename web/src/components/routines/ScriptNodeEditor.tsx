// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Play, Terminal } from "lucide-react";
import { apiJson } from "../../lib/api";

export type ScriptKind = "script_js" | "script_python" | "script_powershell";

const SAMPLES: Record<ScriptKind, string> = {
  script_js: "return { message: 'Hello from JS sandbox', ok: true };",
  script_python: "result = {'message': 'Hello from Python AST sandbox', 'ok': True}",
  script_powershell: "(Get-CimInstance Win32_OperatingSystem).Caption",
};

export function ScriptNodeEditor() {
  const [kind, setKind] = useState<ScriptKind>("script_python");
  const [code, setCode] = useState(SAMPLES.script_python);
  const [triggerType, setTriggerType] = useState("manual");
  const [cronExpr, setCronExpr] = useState("0 8 * * *");
  const [output, setOutput] = useState("");
  const [running, setRunning] = useState(false);

  const handleDryRun = async () => {
    setRunning(true);
    setOutput("");
    try {
      const save = await apiJson<{ ok?: boolean; flow?: { flow_id: string } }>("/api/v1/automations/flows", {
        method: "POST",
        body: JSON.stringify({
          flow_id: "flow_dry_run_preview",
          name: "Script Dry Run",
          enabled: false,
          trigger: triggerType === "cron" ? { type: "cron", cron: cronExpr } : { type: triggerType },
          nodes: [{ id: "n1", kind, label: "Dry Run Step", code }],
          edges: [],
        }),
      });
      const fid = save.flow?.flow_id ?? "flow_dry_run_preview";
      const run = await apiJson<{ ok?: boolean; run?: unknown }>(`/api/v1/automations/flows/${fid}/run`, {
        method: "POST",
      });
      setOutput(JSON.stringify(run.run ?? run, null, 2));
    } catch (err) {
      setOutput(err instanceof Error ? err.message : "Dry run failed");
    } finally {
      setRunning(false);
    }
  };

  return (
    <div className="space-y-3 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-xs font-semibold text-[var(--faserf-text)]">
          <Terminal className="h-4 w-4 text-[var(--faserf-accent)]" />
          v2 Script &amp; Trigger Sandbox Tester
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <select
            aria-label="Trigger type"
            value={triggerType}
            onChange={(e) => setTriggerType(e.target.value)}
            className="min-h-[36px] rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-2 text-xs text-[var(--faserf-text)]"
          >
            <option value="manual">Manual</option>
            <option value="cron">Cron</option>
            <option value="interval">Interval</option>
            <option value="webhook">Webhook</option>
            <option value="event">Event</option>
          </select>
          {triggerType === "cron" && (
            <input
              type="text"
              value={cronExpr}
              onChange={(e) => setCronExpr(e.target.value)}
              aria-label="Cron expression"
              className="min-h-[36px] w-32 rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-2 font-mono text-xs text-[var(--faserf-text)]"
            />
          )}
          <select
            aria-label="Script runtime"
            value={kind}
            onChange={(e) => {
              const next = e.target.value as ScriptKind;
              setKind(next);
              setCode(SAMPLES[next]);
            }}
            className="min-h-[36px] rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-2 text-xs text-[var(--faserf-text)]"
          >
            <option value="script_python">Python (AST Sandbox)</option>
            <option value="script_js">JavaScript (node:vm)</option>
            <option value="script_powershell">PowerShell (Windows Relay)</option>
          </select>
        </div>
      </div>

      <textarea
        rows={5}
        value={code}
        onChange={(e) => setCode(e.target.value)}
        aria-label="Script code"
        className="w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-bg)] p-3 font-mono text-xs text-[var(--faserf-text)]"
      />
      <div className="flex justify-end">
        <button
          type="button"
          onClick={() => void handleDryRun()}
          disabled={running}
          className="inline-flex min-h-[38px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
        >
          <Play className="h-3.5 w-3.5" /> {running ? "Running..." : "Dry Run"}
        </button>
      </div>
      {output && (
        <pre className="max-h-56 overflow-auto rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-bg)] p-3 font-mono text-[11px] text-[var(--faserf-text)]">
          {output}
        </pre>
      )}
    </div>
  );
}
