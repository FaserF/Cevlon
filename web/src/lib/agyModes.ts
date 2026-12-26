// SPDX-License-Identifier: GPL-3.0-only

export type AgyExecutionMode =
  | "standard"
  | "plan"
  | "suite-plan"
  | "grill-me"
  | "fswarm"
  | "swarm-review"
  | "ui-review"
  | "deep-sharded"
  | "bug-fix"
  | "investigate"
  | "boost"
  | "teamwork"
  | "goal"
  | "relay-omniroute"
  | "relay-agx"
  | "relay-paseo";

export type AgyRelayFallback = "off" | "omniroute" | "agx" | "paseo";

export interface AgyExecutionModeSpec {
  id: AgyExecutionMode;
  prefix: string;
  labelEn: string;
  labelDe: string;
  category: "core" | "planning" | "orchestration" | "review" | "execution" | "relay";
}

export const AGY_EXECUTION_MODES: ReadonlyArray<AgyExecutionModeSpec> = [
  { id: "standard", prefix: "", labelEn: "Standard", labelDe: "Standard", category: "core" },
  { id: "plan", prefix: "/plan", labelEn: "Plan", labelDe: "Plan", category: "planning" },
  { id: "suite-plan", prefix: "/suite-plan", labelEn: "Suite Plan", labelDe: "Suite-Plan", category: "planning" },
  { id: "grill-me", prefix: "/grill-me", labelEn: "Grill Me", labelDe: "Interview", category: "planning" },
  { id: "fswarm", prefix: "/fswarm", labelEn: "FSwarm", labelDe: "FSwarm", category: "orchestration" },
  { id: "swarm-review", prefix: "/swarm-review", labelEn: "Swarm Review", labelDe: "Swarm-Review", category: "review" },
  { id: "ui-review", prefix: "/swarm-review ui", labelEn: "UI/UX Review", labelDe: "UI/UX-Review", category: "review" },
  { id: "deep-sharded", prefix: "/deep-review", labelEn: "Deep Sharded", labelDe: "Tief-Sharded", category: "review" },
  { id: "bug-fix", prefix: "/bug-fix", labelEn: "Bug Fix", labelDe: "Fehlerbehebung", category: "execution" },
  { id: "investigate", prefix: "/investigate", labelEn: "Investigate", labelDe: "Analyse", category: "execution" },
  { id: "boost", prefix: "/boost", labelEn: "Boost", labelDe: "Boost", category: "orchestration" },
  { id: "teamwork", prefix: "/teamwork", labelEn: "Teamwork", labelDe: "Teamwork", category: "orchestration" },
  { id: "goal", prefix: "/goal", labelEn: "Goal", labelDe: "Ziel", category: "orchestration" },
  { id: "relay-omniroute", prefix: "/relay-omniroute", labelEn: "Relay: OmniRoute", labelDe: "Relay: OmniRoute", category: "relay" },
  { id: "relay-agx", prefix: "/relay-agx", labelEn: "Relay: AGX", labelDe: "Relay: AGX", category: "relay" },
  { id: "relay-paseo", prefix: "/relay-paseo", labelEn: "Relay: Paseo", labelDe: "Relay: Paseo", category: "relay" },
];

export const AGY_RELAY_FALLBACKS: ReadonlyArray<{ id: AgyRelayFallback; labelEn: string; labelDe: string }> = [
  { id: "off", labelEn: "Off", labelDe: "Aus" },
  { id: "omniroute", labelEn: "OmniRoute", labelDe: "OmniRoute" },
  { id: "agx", labelEn: "AGX", labelDe: "AGX" },
  { id: "paseo", labelEn: "Paseo", labelDe: "Paseo" },
];

const MODE_SET = new Set<string>(AGY_EXECUTION_MODES.map((m) => m.id));
const RELAY_SET = new Set<string>(AGY_RELAY_FALLBACKS.map((r) => r.id));

const MODE_ALIASES: Record<string, AgyExecutionMode> = {
  "deep-review": "deep-sharded",
  "ui-ux-review": "ui-review",
};

const RELAY_ALIASES: Record<string, AgyRelayFallback> = {
  auto: "off",
  none: "off",
};

export function normalizeAgyMode(raw: string | null | undefined): AgyExecutionMode {
  const slug = String(raw ?? "").trim().toLowerCase().replace(/_/g, "-");
  if (slug in MODE_ALIASES) return MODE_ALIASES[slug];
  if (MODE_SET.has(slug)) return slug as AgyExecutionMode;
  return "standard";
}

export function normalizeAgyRelayFallback(raw: string | null | undefined): AgyRelayFallback {
  const slug = String(raw ?? "").trim().toLowerCase().replace(/_/g, "-");
  if (slug in RELAY_ALIASES) return RELAY_ALIASES[slug];
  if (RELAY_SET.has(slug)) return slug as AgyRelayFallback;
  return "off";
}

export function applyExecutionModePrefix(rawPrompt: string, mode: AgyExecutionMode): string {
  const trimmed = rawPrompt.trim();
  if (!trimmed) return "";
  if (trimmed.startsWith("/")) return trimmed;
  const spec = AGY_EXECUTION_MODES.find((m) => m.id === mode);
  if (!spec || !spec.prefix) return trimmed;
  return `${spec.prefix} ${trimmed}`;
}
