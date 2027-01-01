"""Shared loader for centralized scripts from FaserF/repo-template."""

from __future__ import annotations

import importlib.util
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
TPL_REF = "v12.6.3"


def load_central_module(script_name: str, module_alias: str | None = None) -> Any:
    """Resolve and load a Python script from local repo-template or pinned GitHub raw."""
    candidates = [
        Path("/tmp/faserf-tpl-scripts") / script_name,
        REPO_ROOT.parent / "repo-template" / "scripts" / script_name,
        REPO_ROOT / ".cache" / "repo-template" / script_name,
    ]
    local = next((p for p in candidates if p.is_file()), None)
    if local is None:
        cache = candidates[-1]
        cache.parent.mkdir(parents=True, exist_ok=True)
        url = (
            f"https://raw.githubusercontent.com/FaserF/repo-template/{TPL_REF}"
            f"/scripts/{script_name}"
        )
        tmp_cache = cache.with_suffix(cache.suffix + f".{os.getpid()}.tmp")
        for attempt in range(4):
            try:
                with urllib.request.urlopen(url, timeout=15) as resp:
                    tmp_cache.write_bytes(resp.read())
                os.replace(tmp_cache, cache)
                break
            except (urllib.error.URLError, OSError):
                tmp_cache.unlink(missing_ok=True)
                if attempt == 3:
                    raise
                time.sleep(2**attempt)
        local = cache
    alias = module_alias or f"central_{Path(script_name).stem}"
    parent_dir = str(local.parent)
    added = parent_dir not in sys.path
    if added:
        sys.path.insert(0, parent_dir)
    try:
        spec = importlib.util.spec_from_file_location(alias, local)
        if spec is None or spec.loader is None:
            raise ImportError(f"Could not load spec for {local}")
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        return mod
    finally:
        if added and parent_dir in sys.path:
            sys.path.remove(parent_dir)
