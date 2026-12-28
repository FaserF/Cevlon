#!/usr/bin/env python3
"""Lean delegating shim to centralized FaserF/repo-template scripts/generate_plugins_catalog.py."""

from __future__ import annotations

import sys

from _repo_template_loader import REPO_ROOT, load_central_module


def main(argv: list[str] | None = None) -> int:
    mod = load_central_module(
        "generate_plugins_catalog.py", "central_generate_plugins_catalog"
    )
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
