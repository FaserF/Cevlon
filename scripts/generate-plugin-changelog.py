#!/usr/bin/env python3
"""Lean delegating shim to centralized FaserF/repo-template scripts/plugin_changelog.py."""

from __future__ import annotations

import importlib.util
import sys
import urllib.request
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
TPL_REF = "v12.0.0"
SITE_URL = "https://faserf.github.io/smarthome-launcher"


def _load_central() -> Any:
    local = REPO_ROOT.parent / "repo-template" / "scripts" / "plugin_changelog.py"
    if not local.is_file():
        cache = REPO_ROOT / ".cache" / "repo-template" / "plugin_changelog.py"
        if not cache.is_file():
            cache.parent.mkdir(parents=True, exist_ok=True)
            urllib.request.urlretrieve(
                f"https://raw.githubusercontent.com/FaserF/repo-template/{TPL_REF}/scripts/plugin_changelog.py",
                cache,
            )
        local = cache
    spec = importlib.util.spec_from_file_location("central_plugin_changelog", local)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def main(argv: list[str] | None = None) -> int:
    mod = _load_central()
    args = list(sys.argv[1:] if argv is None else argv)
    if "--repo-root" not in args:
        args = ["--repo-root", str(REPO_ROOT), *args]
    if "--site-url" not in args:
        args = ["--site-url", SITE_URL, *args]
    return int(mod.main(args))


if __name__ == "__main__":
    raise SystemExit(main())
