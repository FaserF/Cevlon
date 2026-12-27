// SPDX-License-Identifier: GPL-3.0-only
/**
 * Frozen Wave 0 fleet session contract types & normalizers for Web PWA.
 */

export type FleetTriageState =
  | "needs_input"
  | "waiting_approval"
  | "blocked_quota"
  | "error"
  | "running"
  | "done"
  | "idle"
  | "archived";

export type FleetSessionSource = "agy" | "swarm" | "paseo" | "hermes";
export type TriageFilter = "all" | "needs_attention" | "running" | "swarms" | "done" | "archived";

export interface FleetQuestionOption {
  index: number;
  label: string;
  recommended?: boolean;
}

export interface FleetPendingQuestion {
  question_id?: string;
  kind: "ask_question" | "plan_approval" | "permission" | "free_text";
  prompt: string;
  multi_select?: boolean;
  options: FleetQuestionOption[];
}

export interface FleetStepItem {
  title: string;
  status: "pending" | "in_progress" | "done" | "skipped" | "failed";
}

export interface FleetSessionItem {
  session_id: string;
  source: FleetSessionSource;
  node_entry_id: string;
  node_name: string;
  project: string;
  title: string;
  triage_state: FleetTriageState;
  summary_1l: string;
  summary_source: "omniroute_cached" | "local_heuristic";
  pending_question?: FleetPendingQuestion | null;
  steps: FleetStepItem[];
  parent_session_id?: string | null;
  child_session_ids: string[];
  swarm_role?: string | null;
  context_pct?: number | null;
  model?: string;
  mode?: string;
  pinned?: boolean;
  archived?: boolean;
  muted?: boolean;
  updated_at?: string;
}

export interface FleetCounts {
  needs_input: number;
  waiting_approval: number;
  blocked_quota: number;
  error: number;
  running: number;
  done: number;
  idle: number;
  archived: number;
  total: number;
}

export function isAttentionState(state: FleetTriageState): boolean {
  return (
    state === "needs_input" ||
    state === "waiting_approval" ||
    state === "blocked_quota" ||
    state === "error"
  );
}

function normalizeSource(raw: unknown): FleetSessionSource {
  const s = String(raw ?? "agy").toLowerCase();
  if (s.includes("swarm") || s.includes("subagent")) return "swarm";
  if (s.includes("paseo") || s.includes("opencode")) return "paseo";
  if (s.includes("hermes")) return "hermes";
  return "agy";
}

function normalizeTriage(raw: Record<string, unknown>): FleetTriageState {
  const s = String(raw.triage_state ?? raw.status ?? "idle").toLowerCase();
  if (raw.archived === true || s === "archived") return "archived";
  if (s === "needs_input" || s.includes("wait")) return "needs_input";
  if (s === "waiting_approval" || s.includes("approv") || s.includes("permission")) return "waiting_approval";
  if (s === "blocked_quota" || s.includes("quota")) return "blocked_quota";
  if (s === "error" || s.includes("fail")) return "error";
  if (s === "running" || s.includes("busy")) return "running";
  if (s === "done" || s.includes("complete")) return "done";
  return "idle";
}

export function normalizeFleetSessions(raw: unknown, defaultSource: FleetSessionSource = "agy"): FleetSessionItem[] {
  const arr = Array.isArray(raw)
    ? raw
    : ((raw as { sessions?: unknown[]; agents?: unknown[]; workers?: unknown[] } | null)?.sessions ??
      (raw as { agents?: unknown[] } | null)?.agents ??
      (raw as { workers?: unknown[] } | null)?.workers ??
      []);
  return (arr as Array<Record<string, unknown>>)
    .filter((s) => s && (s.session_id || s.id || s.agent_id))
    .map((s) => {
      const id = String(s.session_id ?? s.id ?? s.agent_id);
      const pq = s.pending_question;
      const pendingQuestion: FleetPendingQuestion | null =
        pq && typeof pq === "object"
          ? {
              question_id: String((pq as Record<string, unknown>).question_id ?? ""),
              kind: ((pq as Record<string, unknown>).kind as FleetPendingQuestion["kind"]) ?? "free_text",
              prompt: String((pq as Record<string, unknown>).prompt ?? ""),
              multi_select: Boolean((pq as Record<string, unknown>).multi_select),
              options: Array.isArray((pq as Record<string, unknown>).options)
                ? ((pq as Record<string, unknown>).options as Array<Record<string, unknown>>).map((o, i) => ({
                    index: typeof o.index === "number" ? o.index : i,
                    label: String(o.label ?? ""),
                    recommended: Boolean(o.recommended),
                  }))
                : [],
            }
          : typeof pq === "string" && pq.trim()
            ? { kind: "free_text", prompt: pq.trim(), options: [] }
            : null;
      return {
        session_id: id,
        source: s.source ? normalizeSource(s.source) : defaultSource,
        node_entry_id: String(s.node_entry_id ?? s.entry_id ?? ""),
        node_name: String(s.node_name ?? s.node ?? ""),
        project: String(s.project ?? s.repo ?? ""),
        title: String(s.title ?? s.task ?? s.name ?? id),
        triage_state: normalizeTriage(s),
        summary_1l: String(s.summary_1l ?? s.subtitle ?? s.task ?? "").slice(0, 140),
        summary_source: s.summary_source === "omniroute_cached" ? "omniroute_cached" : "local_heuristic",
        pending_question: pendingQuestion,
        steps: Array.isArray(s.steps) ? (s.steps as FleetStepItem[]) : [],
        parent_session_id: typeof s.parent_session_id === "string" ? s.parent_session_id : null,
        child_session_ids: Array.isArray(s.child_session_ids) ? s.child_session_ids.map(String) : [],
        swarm_role: typeof s.swarm_role === "string" ? s.swarm_role : null,
        context_pct: typeof s.context_pct === "number" ? s.context_pct : null,
        model: typeof s.model === "string" ? s.model : undefined,
        mode: typeof s.mode === "string" ? s.mode : undefined,
        pinned: Boolean(s.pinned),
        archived: Boolean(s.archived),
        muted: Boolean(s.muted),
        updated_at: typeof s.updated_at === "string" ? s.updated_at : undefined,
      };
    });
}

export interface AgyNode {
  id: string;
  name: string;
  state: string;
  online: boolean;
  gemini5hPct?: number;
  activeAccount?: string;
  cliVersion?: string;
}

export interface AgyAccount {
  email: string;
  tierLabel: string;
  effectivePct?: number;
  isActive?: boolean;
}

export function normalizeQuotas(raw: unknown): { nodes: AgyNode[]; accounts: AgyAccount[] } {
  const root = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const activeGlobal = typeof root.active_account === "string" ? root.active_account : "";
  const nodes: AgyNode[] = [];
  if (root.nodes && typeof root.nodes === "object" && !Array.isArray(root.nodes)) {
    for (const [key, val] of Object.entries(root.nodes as Record<string, Record<string, unknown>>)) {
      const online = Boolean(val.online ?? val.state !== "offline");
      nodes.push({
        id: key,
        name: String(val.remote_name ?? val.name ?? key),
        state: String(val.state ?? (online ? "idle" : "offline")),
        online,
        gemini5hPct: typeof val.gemini_5h_pct === "number" ? val.gemini_5h_pct : undefined,
        activeAccount: String(val.active_account ?? activeGlobal),
        cliVersion: typeof val.cli_version === "string" ? val.cli_version : undefined,
      });
    }
  }
  const rawAcc = Array.isArray(root.accounts) ? (root.accounts as Array<Record<string, unknown>>) : [];
  const accounts: AgyAccount[] = rawAcc
    .filter((a) => typeof a.email === "string" && a.email)
    .map((a) => ({
      email: String(a.email),
      tierLabel: String(a.tier_label ?? a.plan_tier ?? "Unknown"),
      effectivePct: typeof a.effective_pct === "number" ? a.effective_pct : typeof a.gemini_5h_pct === "number" ? a.gemini_5h_pct : undefined,
      isActive: Boolean(a.is_active ?? (activeGlobal && a.email === activeGlobal)),
    }));
  return { nodes, accounts };
}

export function filterFleetRoots(
  sessions: ReadonlyArray<FleetSessionItem>,
  triageFilter: TriageFilter,
  sourceFilter: "all" | FleetSessionSource,
  search: string,
): FleetSessionItem[] {
  const byId = new Set(sessions.map((s) => s.session_id));
  const q = search.trim().toLowerCase();
  return sessions.filter((s) => {
    if (s.parent_session_id && byId.has(s.parent_session_id)) return false;
    if (triageFilter === "archived") {
      if (!s.archived && s.triage_state !== "archived") return false;
    } else if (s.archived || s.triage_state === "archived") {
      return false;
    }
    if (triageFilter === "needs_attention" && !isAttentionState(s.triage_state)) return false;
    if (triageFilter === "running" && s.triage_state !== "running") return false;
    if (triageFilter === "swarms" && s.source !== "swarm" && !s.swarm_role && s.child_session_ids.length === 0) return false;
    if (triageFilter === "done" && s.triage_state !== "done") return false;
    if (sourceFilter !== "all" && s.source !== sourceFilter) return false;
    if (q && !`${s.title} ${s.summary_1l} ${s.node_name} ${s.project} ${s.source}`.toLowerCase().includes(q)) return false;
    return true;
  });
}

export function computeFleetCounts(sessions: ReadonlyArray<FleetSessionItem>): FleetCounts {
  const c: FleetCounts = {
    needs_input: 0,
    waiting_approval: 0,
    blocked_quota: 0,
    error: 0,
    running: 0,
    done: 0,
    idle: 0,
    archived: 0,
    total: 0,
  };
  for (const s of sessions) {
    if (s.archived || s.triage_state === "archived") c.archived += 1;
    else c.total += 1;
    if (s.triage_state !== "archived") c[s.triage_state] += 1;
  }
  return c;
}
