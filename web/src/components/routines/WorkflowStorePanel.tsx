// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Download, FileCode2, RefreshCw, Upload } from "lucide-react";
import { apiJson } from "../../lib/api";

export interface WorkflowStoreEntry {
  id: string;
  name: string;
  category?: string;
  description?: string;
  version?: string;
}

export interface WorkflowStorePanelProps {
  onInstalled?: (flowName: string) => void;
}

export function WorkflowStorePanel({ onInstalled }: WorkflowStorePanelProps) {
  const [items, setItems] = useState<WorkflowStoreEntry[]>([]);
  const [yamlText, setYamlText] = useState("");
  const [remoteUrl, setRemoteUrl] = useState("");
  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState("");

  const loadCatalog = useCallback(async () => {
    setBusy(true);
    try {
      const res = await apiJson<{ ok?: boolean; workflows?: WorkflowStoreEntry[] }>("/api/v1/automations/store");
      if (Array.isArray(res.workflows)) {
        setItems(res.workflows);
      }
    } catch {
      setStatus("Workflow store unavailable (offline)");
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    void loadCatalog();
  }, [loadCatalog]);

  const installTemplate = async (id: string) => {
    setBusy(true);
    try {
      const res = await apiJson<{ ok?: boolean; flow?: { name?: string } }>("/api/v1/automations/store/install", {
        method: "POST",
        body: JSON.stringify({ id }),
      });
      const label = res.flow?.name ?? id;
      setStatus(`Installed workflow: ${label}`);
      onInstalled?.(label);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : "Install failed");
    } finally {
      setBusy(false);
    }
  };

  const installRemote = async () => {
    const clean = remoteUrl.trim();
    if (!clean) return;
    setBusy(true);
    try {
      const res = await apiJson<{ ok?: boolean; flow?: { name?: string } }>("/api/v1/automations/store/install", {
        method: "POST",
        body: JSON.stringify({ url: clean }),
      });
      setStatus(`Installed from URL: ${res.flow?.name ?? clean}`);
      setRemoteUrl("");
    } catch (err) {
      setStatus(err instanceof Error ? err.message : "Remote install failed");
    } finally {
      setBusy(false);
    }
  };

  const importYaml = async () => {
    const clean = yamlText.trim();
    if (!clean) return;
    setBusy(true);
    try {
      const res = await apiJson<{ ok?: boolean; flow?: { name?: string } }>("/api/v1/automations/yaml/import", {
        method: "POST",
        body: JSON.stringify({ yaml: clean }),
      });
      setStatus(`Imported YAML workflow: ${res.flow?.name ?? "flow"}`);
      setYamlText("");
    } catch (err) {
      setStatus(err instanceof Error ? err.message : "YAML import failed");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
          <FileCode2 className="h-4 w-4 text-[var(--faserf-accent)]" />
          YAML Workflow Store
        </div>
        <button
          type="button"
          onClick={() => void loadCatalog()}
          disabled={busy}
          className="inline-flex min-h-[38px] items-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 text-xs font-medium text-[var(--faserf-text)]"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${busy ? "faserf-nonlinear-spin" : ""}`} /> Refresh
        </button>
      </div>

      {status && (
        <div className="rounded-xl border border-[var(--faserf-accent)]/40 bg-[var(--faserf-accent)]/10 px-3 py-2 text-xs text-[var(--faserf-text)]" role="status">
          {status}
        </div>
      )}

      <div className="grid gap-3 md:grid-cols-2">
        {items.map((item) => (
          <div
            key={item.id}
            className="flex flex-col justify-between gap-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4"
          >
            <div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-sm font-semibold text-[var(--faserf-text)]">{item.name}</span>
                {item.category && (
                  <span className="rounded-full bg-[var(--faserf-accent)]/15 px-2 py-0.5 text-[10px] font-medium uppercase text-[var(--faserf-accent)]">
                    {item.category}
                  </span>
                )}
              </div>
              <p className="mt-1 text-xs text-[var(--faserf-text-muted)]">{item.description}</p>
            </div>
            <button
              type="button"
              onClick={() => void installTemplate(item.id)}
              disabled={busy}
              className="inline-flex min-h-[38px] w-fit items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-3.5 text-xs font-semibold text-[var(--faserf-on-accent)]"
            >
              <Download className="h-3.5 w-3.5" /> Install
            </button>
          </div>
        ))}
      </div>

      <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
        <div className="text-xs font-semibold text-[var(--faserf-text)]">Install from GitHub Raw URL</div>
        <div className="flex flex-wrap gap-2">
          <input
            type="url"
            value={remoteUrl}
            onChange={(e) => setRemoteUrl(e.target.value)}
            placeholder="https://raw.githubusercontent.com/org/repo/main/workflow.yaml"
            className="min-h-[40px] flex-1 rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-3 text-xs text-[var(--faserf-text)]"
          />
          <button
            type="button"
            onClick={() => void installRemote()}
            disabled={busy || !remoteUrl.trim()}
            className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-4 text-xs font-medium text-[var(--faserf-text)] disabled:opacity-50"
          >
            <Download className="h-3.5 w-3.5" /> Fetch
          </button>
        </div>
      </div>

      <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
        <div className="text-xs font-semibold text-[var(--faserf-text)]">Import Workflow YAML</div>
        <textarea
          rows={5}
          value={yamlText}
          onChange={(e) => setYamlText(e.target.value)}
          placeholder={"id: my_flow\nname: My Flow\ntrigger:\n  type: cron\n  cron: '0 8 * * *'\nsteps: []"}
          className="w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-bg)] p-3 font-mono text-xs text-[var(--faserf-text)]"
        />
        <button
          type="button"
          onClick={() => void importYaml()}
          disabled={busy || !yamlText.trim()}
          className="inline-flex min-h-[38px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
        >
          <Upload className="h-3.5 w-3.5" /> Import YAML
        </button>
      </div>
    </div>
  );
}
