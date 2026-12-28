"""Cusm-style AST logging & exception hygiene gate for modified server modules."""

from __future__ import annotations

import ast
from pathlib import Path

_SERVER_DIR = Path(__file__).resolve().parents[1]
_TARGET_FILES = (
    "gateway.py",
    "presets.py",
    "media_hub/unified_observability.py",
    "media_hub/account_sync.py",
    "media_hub/routes_accounts.py",
    "media_hub/audio_pipeline.py",
    "media_hub/repo_resolver.py",
    "media_hub/db.py",
    "media_hub/main.py",
)


def test_no_silent_except_pass_or_raise_e() -> None:
    violations: list[str] = []
    for rel in _TARGET_FILES:
        path = _SERVER_DIR / rel
        if not path.is_file():
            continue
        tree = ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
        for node in ast.walk(tree):
            if isinstance(node, ast.ExceptHandler):
                if len(node.body) == 1 and isinstance(node.body[0], ast.Pass):
                    violations.append(f"{rel}:{node.lineno}: silent except/pass")
                exc_name = node.name
                if exc_name:
                    for sub in ast.walk(node):
                        if (
                            isinstance(sub, ast.Raise)
                            and sub.cause is None
                            and isinstance(sub.exc, ast.Name)
                            and sub.exc.id == exc_name
                        ):
                            violations.append(f"{rel}:{sub.lineno}: raise {exc_name} without 'from'")
    assert not violations, "Exception hygiene violations:\n" + "\n".join(violations)
