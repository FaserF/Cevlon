# `gemini-mcp-guard` Stack Backup

Hardened public-safe OIDC + domain-scoped MCP gateway stack (`docker/gemini-mcp-guard/`).

## Contents

- `compose.yaml` — hardened Compose service (`read_only: true`, `no-new-privileges:true`, `127.0.0.1:3009` on `jarvis_jarvis-net`).
- `Dockerfile` & `requirements.txt` — `python:3.14-slim` + `aiohttp`, `PyJWT[crypto]`, `PyYAML`.
- `app.py` — OIDC RS256 JWKS verifier, fail-closed allowlist, rate limit, JSON audit log, SSE/JSON proxy.
- `domain_router.py` & `domains.yaml` — 5 broader domain-scoped Read/Write MCP gateways with native MCP Tool Annotations (`title`, `readOnlyHint`, `destructiveHint`) for Claude & Gemini.
- `denylist.yaml` — secret/token/env, destructive infra/DB, and direct shell/SSH/code-exec blocklist.
- `test_app.py` — unit tests covering fail-closed checks, SSE rewriting, domain/read-only enforcement, and denylist blocking.

## Notes

- `OIDC_ISSUER` stays `https://ha.example.com/oidc` (matches JWT `iss`), while `OIDC_JWKS_URL` uses the direct Tailscale address `http://<ha-tailscale-ip>:8123/oidc/jwks` to avoid unreachable LAN hairpin DNS inside Docker.
- Deploy / update:

```bash
cd docker/gemini-mcp-guard
sudo docker compose --env-file .env build
sudo docker compose --env-file .env up -d --force-recreate
```
