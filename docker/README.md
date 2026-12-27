# Cevlon Docker & Infrastructure Stacks

Sanitized, public-safe Docker Compose stacks and image definitions migrated from `wiki-docs`.
All private hostnames, Tailscale/LAN IPs, and host paths are parameterized via environment variables.

| Directory | Contents |
| --- | --- |
| `gemini-mcp-guard/` | Hardened OIDC RS256 + domain-scoped Read/Write MCP gateway (`:3009`) |
| `privado-exit-node/` | Dual-tunnel Gluetun Privado VPN + Tailscale/Headscale US exit node |
| `agx/` | AGX gateway & MCP HTTP container image + entrypoint |
| `onnx-embeddings/` | ONNX embeddings service Dockerfile |
| `stack/` | Main Compose stack definitions (`compose.yaml`, `compose.aux.yaml`, `compose.infra.yaml`) |
| `antigravity-headless/` | Sanitized `antigravity-headless` image (with pre-baked `obra/superpowers`), entrypoint, host guardrail wrapper, and Compose file |
| `fleet/` | Sanitized `opencode.canonical.json` and role-aware `sync-config.sh` (AGY, OpenCode, Hermes + `obra/superpowers`) |

## Usage

Copy `.env.example` values (or provide your own `.env` / `compose.override.yaml`) before running `docker compose up -d`.
For host-specific Tailscale/LAN `extra_hosts` or bind mounts, place overrides in an untracked `compose.override.yaml`.
