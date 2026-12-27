#!/usr/bin/env python3
"""Lean delegating shim to centralized FaserF/repo-template scripts/validate_plugins.py."""

from __future__ import annotations

import importlib.util
import json
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
TPL_REF = "v12"


def _load_central() -> Any:
    candidates = [
        Path("/tmp/faserf-tpl-scripts/validate_plugins.py"),
        REPO_ROOT.parent / "repo-template" / "scripts" / "validate_plugins.py",
        REPO_ROOT / ".cache" / "repo-template" / "validate_plugins.py",
    ]
    local = next((p for p in candidates if p.is_file()), None)
    if local is None:
        cache = candidates[-1]
        cache.parent.mkdir(parents=True, exist_ok=True)
        url = f"https://raw.githubusercontent.com/FaserF/repo-template/{TPL_REF}/scripts/validate_plugins.py"
        for attempt in range(4):
            try:
                urllib.request.urlretrieve(url, cache)
                break
            except (urllib.error.URLError, OSError):
                if attempt == 3:
                    raise
                time.sleep(2**attempt)
        local = cache
    spec = importlib.util.spec_from_file_location("central_validate_plugins", local)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def validate_plugins_dir(
    plugins_dir: Path,
    require_official: bool = True,
    validate_examples: bool = True,
) -> list[str]:
    mod = _load_central()
    req_file = plugins_dir / "required-slugs.json"
    required = None
    if require_official and req_file.is_file():
        required = list(json.loads(req_file.read_text(encoding="utf-8")))
    return list(
        mod.validate_plugins_dir(
            plugins_dir, required_slugs=required, validate_examples=validate_examples
        )
    )


def main(argv: list[str] | None = None) -> int:
    mod = _load_central()
    args = list(sys.argv[1:] if argv is None else argv)
    if "--plugins-dir" not in args:
        args = ["--plugins-dir", str(REPO_ROOT / "plugins"), *args]
    req_file = REPO_ROOT / "plugins" / "required-slugs.json"
    if "--required-slugs-file" not in args and req_file.is_file():
        args = ["--required-slugs-file", str(req_file), *args]
    return int(mod.main(args))


if __name__ == "__main__":
    raise SystemExit(main())
