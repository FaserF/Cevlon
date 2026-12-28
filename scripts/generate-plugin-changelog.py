#!/usr/bin/env python3
"""Lean delegating shim to centralized FaserF/repo-template scripts/plugin_changelog.py."""

from __future__ import annotations

import sys
from pathlib import Path

_SCRIPT_DIR = str(Path(__file__).resolve().parent)
if _SCRIPT_DIR not in sys.path:
    sys.path.insert(0, _SCRIPT_DIR)

from _repo_template_loader import REPO_ROOT, load_central_module  # noqa: E402

SITE_URL = "https://faserf.github.io/Cevlon"


def main(argv: list[str] | None = None) -> int:
    mod = load_central_module("plugin_changelog.py", "central_plugin_changelog")
    args = list(sys.argv[1:] if argv is None else argv)
    if "--repo-root" not in args:
        args = ["--repo-root", str(REPO_ROOT), *args]
    if "--site-url" not in args:
        args = ["--site-url", SITE_URL, *args]
    return int(mod.main(args))


if __name__ == "__main__":
    raise SystemExit(main())
