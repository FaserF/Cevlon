#!/usr/bin/env python3
"""Lean delegating shim to centralized FaserF/repo-template scripts/validate_plugins.py."""

from __future__ import annotations

import json
import sys
from pathlib import Path

_SCRIPT_DIR = str(Path(__file__).resolve().parent)
if _SCRIPT_DIR not in sys.path:
    sys.path.insert(0, _SCRIPT_DIR)

from _repo_template_loader import REPO_ROOT, load_central_module  # noqa: E402


def validate_plugins_dir(
    plugins_dir: Path,
    require_official: bool = True,
    validate_examples: bool = True,
) -> list[str]:
    mod = load_central_module("validate_plugins.py", "central_validate_plugins")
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
    mod = load_central_module("validate_plugins.py", "central_validate_plugins")
    args = list(sys.argv[1:] if argv is None else argv)
    if "--plugins-dir" not in args:
        args = ["--plugins-dir", str(REPO_ROOT / "plugins"), *args]
    req_file = REPO_ROOT / "plugins" / "required-slugs.json"
    if "--required-slugs-file" not in args and req_file.is_file():
        args = ["--required-slugs-file", str(req_file), *args]
    return int(mod.main(args))


if __name__ == "__main__":
    raise SystemExit(main())
