// SPDX-License-Identifier: GPL-3.0-only
export type ScrumStatus =
  | "idea"
  | "triage"
  | "backlog"
  | "planned"
  | "queued"
  | "running"
  | "paused_quota"
  | "in_review"
  | "awaiting_release"
  | "done"
  | "failed";

export interface ScrumCommitRef {
  sha: string;
  message: string;
  branch?: string;
  version?: string;
  url?: string;
  author?: string;
  action?: string;
}

export interface ScrumComment {
  comment_id: string;
  author: string;
  visibility: "internal" | "external";
  kind: string;
  body: string;
  created_at?: number;
}

export interface ScrumSubtask {
  subtask_id: string;
  prompt: string;
  status: string;
}

export interface ScrumJumpLinks {
  cevlon?: string;
  agy?: string;
  sentinel?: string;
  github_issue?: string;
  github_pr?: string;
  github_release?: string;
}

export interface ScrumTask {
  task_id: string;
  issue_key: string;
  title: string;
  prompt: string;
  priority: "P0" | "P1" | "P2" | "P3" | string;
  status: ScrumStatus;
  repo_full_name?: string;
  repo_path?: string;
  source?: string;
  kind?: string;
  severity?: string;
  complexity_tier?: string;
  sanity_score?: number | null;
  design_spec_md?: string;
  autopilot_session_id?: string;
  internal_only?: boolean;
  labels?: string[];
  reported_version?: string;
  reported_channel?: string;
  affected_versions?: string[];
  occurrence_count?: number;
  source_app?: string;
  fixed_in_commit?: string;
  commits?: ScrumCommitRef[];
  fixed_in_version?: string;
  fixed_channel?: string;
  fixed_in_dev_version?: string;
  fixed_in_beta_version?: string;
  fixed_in_rc_version?: string;
  fixed_in_stable_version?: string;
  release_url?: string;
  branch_name?: string;
  pr_url?: string;
  pr_number?: number | null;
  issue_url?: string;
  issue_number?: number | null;
  executor?: string;
  resolved_executor?: string;
  paseo_provider?: string;
  paseo_mode?: string;
  paseo_session_id?: string;
  worktree_path?: string;
  sandbox_status?: string;
  sandbox_url?: string;
  sandbox_evidence?: { target?: string; status?: string; duration_s?: number; url?: string; log_tail?: string };
  idea_tags?: string[];
  comments?: ScrumComment[];
  comment_count?: number;
  subtasks?: ScrumSubtask[];
  jump_links?: ScrumJumpLinks;
  updated_at?: number;
}

export interface ScrumLabelMeta {
  color: string;
  axis: string;
  description: string;
}

export interface ScrumPeerLinks {
  cevlon_board_url?: string;
  agy_headless_url?: string;
  ha_sentinel_url?: string;
}

export interface ScrumStateResponse {
  ok: boolean;
  tasks: ScrumTask[];
  columns: ScrumStatus[];
  repoPrefixes?: Record<string, string>;
  labelTaxonomy?: Record<string, ScrumLabelMeta>;
  links?: ScrumPeerLinks;
  dbBackend?: { backend?: string; db_mode?: string; pending_outbox?: number; database?: string };
}

export const SCRUM_COLUMNS: Array<{ id: ScrumStatus; label: string }> = [
  { id: "backlog", label: "Backlog" },
  { id: "planned", label: "Planned" },
  { id: "queued", label: "Queued" },
  { id: "running", label: "Running" },
  { id: "paused_quota", label: "Blocked / Quota" },
  { id: "in_review", label: "In Review" },
  { id: "awaiting_release", label: "Awaiting Release" },
  { id: "done", label: "Done" },
];
