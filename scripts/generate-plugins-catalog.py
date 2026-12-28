#!/usr/bin/env python3
"""Lean delegating shim to centralized FaserF/repo-template scripts/generate_plugins_catalog.py."""

from __future__ import annotations

import importlib.util
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
TPL_REF = "v12.5.5"


def _load_central() -> Any:
    candidates = [
        Path("/tmp/faserf-tpl-scripts/generate_plugins_catalog.py"),
        REPO_ROOT.parent / "repo-template" / "scripts" / "generate_plugins_catalog.py",
        REPO_ROOT / ".cache" / "repo-template" / "generate_plugins_catalog.py",
    ]
    local = next((p for p in candidates if p.is_file()), None)
    if local is None:
        cache = candidates[-1]
        cache.parent.mkdir(parents=True, exist_ok=True)
        url = f"https://raw.githubusercontent.com/FaserF/repo-template/{TPL_REF}/scripts/generate_plugins_catalog.py"
        for attempt in range(4):
            try:
                urllib.request.urlretrieve(url, cache)
                break
            except (urllib.error.URLError, OSError):
                if attempt == 3:
                    raise
                time.sleep(2**attempt)
        local = cache
    spec = importlib.util.spec_from_file_location(
        "central_generate_plugins_catalog", local
    )
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def main(argv: list[str] | None = None) -> int:
    mod = _load_central()
    args = list(sys.argv[1:] if argv is None else argv)
    if "--plugins-dir" not in args:
        args = ["--plugins-dir", str(REPO_ROOT / "plugins"), *args]
    if "--output" not in args:
        args = [
            "--output",
            str(REPO_ROOT / "docs" / "reference" / "plugins-catalog.md"),
            *args,
        ]
    return int(mod.main(args))


if __name__ == "__main__":
    raise SystemExit(main())
