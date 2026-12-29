# ADR-002: Unified Transit Architecture (DBF + Bahn-Vorhersage)

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Users previously had only a basic DBF connector (`dbf-transit`) with a silent fallback to a public server (`dbf.finalrewind.org`), a broken `POST /_geolocation` parser (reading `stations` instead of `candidates` and treating kilometers as meters), an `api_base_url` vs `base_url` mapping mismatch in `BuiltinPluginConfigMappings.kt`, and no A→B routing or ML delay/transfer reliability scoring.

## Decision

1. **Centralized AAR (`FaserF/repo-template/android-packages/transit-core`)**:
   - Single pure-JVM Kotlin library providing `DbfTransitClient`, `BahnvorhersageClient`, `UnifiedTransitRepository`, `TransitDepartureFormatter` (IRIS + EFA/HAFAS), `TransitLocationResolver` (fixed `POST /_geolocation` km→m + DS100/EVA deduplication), and `TransitMapsDeepLink` (Google Maps transit `3e3` / walking deep-links with `6e0`/`6e1` epoch timestamps).
2. **Strict Self-Hosted Only Defaults**:
   - Both `dbf-transit` and `bahnvorhersage` ship with `api_base_url: ""` and zero silent fallback to public community servers. Users explicitly configure their own self-hosted URL (or manually enter an official URL). Unconfigured surfaces render a direct setup CTA linking to Plugin Store settings.
3. **Consolidated Virtual App (`transit`)**:
   - Dual-slug activation (`dbf-transit` OR `bahnvorhersage`) enables the single DB Navigator-style **Transit** Virtual App (`CORE_TRANSIT` / `TransitAlias`) across Phone and TV with zero manual provider selection.
   - Bahn-Vorhersage supplies A→B routing, transfer reliability scores (`transferScore`), and delay distributions (`departureDelayPrediction` / `arrivalDelayPrediction`). DBF enriches leg 1 with live departure status, platform changes, and cancellations, and powers GPS nearby discovery (`POST /_geolocation`) with HTTP 300 candidate resolution.
4. **Google Maps Transit Integration**:
   - Journey cards, live departure rows, and nearest/favorite station headers expose direct Google Maps deep-links preserving exact departure/arrival time windows.

## Credits & Acknowledgments

- **DBF / DB-Infoscreen (`db-fakedisplay`)** by **Daniel Friesel (derf)** — [finalrewind.org/projects/db-fakedisplay](https://finalrewind.org/projects/db-fakedisplay/) · [dbf.finalrewind.org](https://dbf.finalrewind.org)
- **Bahn-Vorhersage** — [bahnvorhersage.de](https://bahnvorhersage.de) · [gitlab.com/bahnvorhersage](https://gitlab.com/bahnvorhersage)
- **ha-db_infoscreen** — [faserf.github.io/ha-db_infoscreen](https://faserf.github.io/ha-db_infoscreen/)
