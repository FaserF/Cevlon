---
title: "MCPHub Domain Gateway"
description: "OIDC RS256 and read/write domain-scoped MCP gateway configuration."
group: "Plugins & Integrations"
order: 62
---

# MCPHub Domain-Scoped Gateway (Claude & Gemini Support)

Public AI web connectors (Claude.ai, Gemini Enterprise / CLI, future Gemini DE web) connect through a hardened domain-scoped MCP gateway that exposes **12 compact annotated tools** instead of hundreds of raw tool definitions — preserving context quota and providing per-area **Read-only** vs. **Write/delete** permission toggles.

## Exposed Tools (Native MCP Tool Annotations)

| UI Category | Tool Name | Title | Mode |
| --- | --- | --- | --- |
| Read-only tools | `search_tools` | Search Tools | Discovery across MCPHub `$smart` |
| Read-only tools | `describe_tool` | Describe Tool | Inspect tool schema before calling |
| Read-only tools | `smart_home_read` | Smart Home (Read) | Read-only (`home-assistant`, `aegisbot`, `cevlon`) |
| Read-only tools | `infra_read` | Infra (Read) | Read-only (`komodo`, `shielddns`, `cloudflare`, `mcphub`) |
| Read-only tools | `productivity_read` | Productivity & Docs (Read) | Read-only (`m365`, `google`, `paperless`, `omniroute`) |
| Read-only tools | `dev_read` | Dev & GitHub (Read) | Read-only (`github`, `paseo`, `gitguardian`) |
| Read-only tools | `media_web_read` | Media & Web (Read) | Read-only (`jellyfin`, `media-arr`, `playwright`, `tavily`) |
| Write/delete tools | `smart_home_write` | Smart Home (Write) | Read/write (default: `Ask`) |
| Write/delete tools | `infra_write` | Infra (Write) | Read/write (default: `Ask`) |
| Write/delete tools | `productivity_write` | Productivity & Docs (Write) | Read/write (default: `Ask`) |
| Write/delete tools | `dev_write` | Dev & GitHub (Write) | Read/write (default: `Ask`) |
| Write/delete tools | `media_web_write` | Media & Web (Write) | Read/write (default: `Ask`) |

## Enforcement Model

1. **Raw `call_tool` is hidden and blocked** so every execution goes through a domain gateway.
2. **Domain allowlist check** verifies `toolName` matches the selected domain's prefix list.
3. **Read-only verb check** on `*_read` rejects mutating actions (`create`, `update`, `delete`, `set`, `toggle`, `turn_on`, `turn_off`, `restart`, `send`, `write`, `push`, etc.) with JSON-RPC `-32003`.
4. **Global denylist** blocks secret/env/token access, destructive infra/DB actions, and direct shell/SSH/code-exec even on `*_write`.
5. **OIDC authentication** requires valid `RS256` Bearer JWTs from the configured issuer with fail-closed owner allowlisting (`OIDC_ALLOWED_SUBS` / `OIDC_ALLOWED_EMAILS`).

## Client Compatibility

- **Claude (Free & Paid):** Native **Read-only tools** / **Write/delete tools** groups with independent `Always` / `Ask` / `Blocked` controls per domain.
- **Gemini:** Uses `serverInfo.title` (`MCPHub Smart Gateway`), `instructions`, and MCP Tool Annotations cleanly in Gemini CLI and Gemini Enterprise (EU); ready for consumer Gemini Web once Custom Connected Apps unlock in DE/EU.
