# ADR-001: Unified ASGI Hub & v13 Template Centralization

- **Status:** Accepted
- **Date:** 2026-12-28

## Context

Cevlon serves Android TV, Android Phone, Windows Desktop, and Web PWA/Telegram Mini App clients alongside Home Assistant Ingress and 78 modular plugins. Maintaining duplicated server entrypoints, validation scripts, design tokens, and shared Kotlin libraries in-repo caused drift and bloated maintenance.

## Decision

1. **Unified ASGI Server:** Route REST, WebSocket, MCP, Home Assistant Ingress, and Web Hub static assets through a single FastAPI/ASGI gateway (`server/`, default port `:8198`) with feature-flagged adapters and zero hardcoded personal state.
2. **Centralized Template SSoT (`FaserF/repo-template`):** Consume reusable GitHub Actions workflows (`reusable-*.yml@v12`), design tokens (`@faserf/tokens@^12.5.0`), Android/Desktop JVM libraries (`de.faserf:*` pinned via `faserfRepoTemplate` in `gradle/libs.versions.toml` with optional local composite substitutions), and shared validation scripts loaded via `scripts/_repo_template_loader.py` (preparing migration toward v13 centralization).
3. **Auditable Decision Trails:** Record architectural and business decisions as one file per decision under `docs/adr/` and `docs/bdr/`, indexed in their respective `INDEX.md` tables.

## Consequences & Proof

- Lower duplication and single-point updates for workflows, tokens, and core libraries; local composite builds remain opt-in via `gradle/faserf-substitutions.settings.gradle.kts`.
- Verified via `python3 scripts/check-ci-invariants.py`, `python3 scripts/validate-plugins.py`, `python3 ../repo-template/scripts/check_template_drift.py`, and `python3 ../repo-template/scripts/check_docs_quality.py`.
