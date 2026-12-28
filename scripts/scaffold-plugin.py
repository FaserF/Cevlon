#!/usr/bin/env python3
"""Lean delegating shim to centralized FaserF/repo-template scripts/scaffold_plugin.py."""

from __future__ import annotations

import sys

from _repo_template_loader import REPO_ROOT, load_central_module


def main(argv: list[str] | None = None) -> int:
    mod = load_central_module("scaffold_plugin.py", "central_scaffold_plugin")
    args = list(sys.argv[1:] if argv is None else argv)
    if "--target-dir" not in args:
        args = ["--target-dir", str(REPO_ROOT / "plugins"), *args]
    return int(mod.main(args))


if __name__ == "__main__":
    raise SystemExit(main())
