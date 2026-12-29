"""Contract parity test asserting every HermesEndpoints/HermesAutomationPaths constant maps to a server route."""

from __future__ import annotations

import glob
import re
from pathlib import Path

import pytest


def _collect_server_routes(repo_root: Path) -> set[str]:
    routes: set[str] = set()
    scan_paths = glob.glob(str(repo_root / "server/**/*.py"), recursive=True)
    scan_paths.extend(glob.glob(str(repo_root.parent / "repo-template/packages/*/src/**/*.py"), recursive=True))
    for p in scan_paths:
        s = Path(p).read_text(encoding="utf-8", errors="ignore")
        for m in re.finditer(
            r"\.(?:get|post|put|delete|patch|route|add_get|add_post|add_put|add_delete|add_route)\(\s*"
            r"(?:['\"][A-Z*]+['\"]\s*,\s*)?['\"](/[^'\"]+)['\"]",
            s,
        ):
            routes.add(m.group(1))
        pref_m = re.search(r"APIRouter\(prefix=['\"](/[^'\"]+)['\"]", s)
        if pref_m:
            pref = pref_m.group(1).rstrip("/")
            for m in re.finditer(r"@router\.(?:get|post|put|delete|patch)\(['\"]([^'\"]*)['\"]", s):
                sub = m.group(1)
                routes.add(pref + ("/" + sub.lstrip("/") if sub and sub != "/" else ""))
    return routes


def _matches(path: str, server_routes: set[str]) -> bool:
    base = path.split("?")[0].rstrip("/").replace("%s", "SEG") or "/"
    for sr in server_routes:
        sr_clean = sr.rstrip("/") or "/"
        escaped = re.escape(sr_clean)
        pat = "^" + re.sub(r"\\\{.*?\\\}", "[^/]+", escaped) + "$"
        if re.match(pat, base):
            return True
    return False


def test_hermes_domain_endpoints_match_server_routes():
    repo_root = Path(__file__).resolve().parents[2]
    sibling_rt = (
        repo_root.parent
        / "repo-template/android-packages/hermes-domain-core/src/main/kotlin/de/faserf/ecosystem/hermes"
    )
    if not sibling_rt.is_dir():
        pytest.skip("Sibling repo-template checkout not present")

    server_routes = _collect_server_routes(repo_root)
    mismatches: list[str] = []
    for fname in ("HermesDomainEndpoints.kt", "HermesAutomationEndpoints.kt"):
        fp = sibling_rt / fname
        if not fp.is_file():
            continue
        for m in re.finditer(r'const val [A-Z0-9_]+ = "(/api/[^"]+)"', fp.read_text(encoding="utf-8")):
            raw = m.group(1)
            if not _matches(raw, server_routes):
                mismatches.append(f"{fname}: {raw}")

    assert not mismatches, f"Unmatched client endpoints: {mismatches}"
