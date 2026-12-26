# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for scripts/check-ci-invariants.py."""

from __future__ import annotations

import importlib.util
import pathlib
import sys

SCRIPT_PATH = pathlib.Path(__file__).resolve().parent / "check-ci-invariants.py"
SPEC = importlib.util.spec_from_file_location("check_ci_invariants", SCRIPT_PATH)
assert SPEC is not None and SPEC.loader is not None
mod = importlib.util.module_from_spec(SPEC)
sys.modules["check_ci_invariants"] = mod
SPEC.loader.exec_module(mod)


def test_self_test_passes() -> None:
    assert mod.self_test() == 0


def test_workflow_concurrency_rules(tmp_path: pathlib.Path) -> None:
    wf_dir = tmp_path / ".github" / "workflows"
    wf_dir.mkdir(parents=True)

    (wf_dir / "linter.yml").write_text(
        "concurrency:\n  group: lint\n  cancel-in-progress: true\njobs:\n  l:\n    runs-on: ubuntu-latest\n",
        encoding="utf-8",
    )
    (wf_dir / "release.yml").write_text(
        "concurrency:\n  group: rel\n  cancel-in-progress: false\njobs:\n  r:\n    runs-on: ubuntu-latest\n",
        encoding="utf-8",
    )
    (wf_dir / "build.yml").write_text(
        "concurrency:\n  group: b\n  cancel-in-progress: ${{ !startsWith(github.ref, 'refs/tags/v') }}\n"
        "jobs:\n  b:\n    runs-on: ubuntu-latest\n",
        encoding="utf-8",
    )
    assert mod.check_workflow_concurrency(tmp_path) == []

    (wf_dir / "release.yml").write_text(
        "concurrency:\n  group: rel\n  cancel-in-progress: true\njobs:\n  r:\n    runs-on: ubuntu-latest\n",
        encoding="utf-8",
    )
    (wf_dir / "ui-audit.yml").write_text(
        "jobs:\n  u:\n    runs-on: ubuntu-latest\n",
        encoding="utf-8",
    )
    (wf_dir / "e2e.yml").write_text(
        "concurrency:\n  group: e\n  cancel-in-progress: false\njobs:\n  e:\n    runs-on: ubuntu-latest\n",
        encoding="utf-8",
    )
    errs = mod.check_workflow_concurrency(tmp_path)
    assert any("release.yml" in e for e in errs), errs
    assert any("ui-audit.yml" in e for e in errs), errs
    assert any("e2e.yml" in e for e in errs), errs


def test_workflow_least_privilege(tmp_path: pathlib.Path) -> None:
    wf_dir = tmp_path / ".github" / "workflows"
    wf_dir.mkdir(parents=True)

    (wf_dir / "ci.yml").write_text(
        "permissions:\n  contents: read\njobs:\n  ci:\n    permissions:\n      contents: write\n",
        encoding="utf-8",
    )
    assert mod.check_workflow_permissions(tmp_path) == []

    (wf_dir / "ci.yml").write_text(
        "permissions:\n  contents: write\n  pull-requests: write\njobs:\n  ci:\n    uses: x\n",
        encoding="utf-8",
    )
    errs = mod.check_workflow_permissions(tmp_path)
    assert len(errs) == 1 and "WORKFLOW_LEAST_PRIVILEGE" in errs[0] and "contents" in errs[0], errs


def test_template_checkout_ref_rejects_mutable_refs(tmp_path: pathlib.Path) -> None:
    wf_dir = tmp_path / ".github" / "workflows"
    wf_dir.mkdir(parents=True)
    sha = "3d3c42e5aac5ba805825da76410c181273ba90b1"
    (wf_dir / "good.yml").write_text(
        f"jobs:\n  ok:\n    steps:\n      - uses: actions/checkout@{sha}\n"
        "        with:\n          repository: FaserF/repo-template\n          ref: v11\n",
        encoding="utf-8",
    )
    assert mod.check_template_checkout_refs(tmp_path) == []

    (wf_dir / "bad.yml").write_text(
        f"jobs:\n  nope:\n    steps:\n      - uses: actions/checkout@{sha}\n"
        "        with:\n          repository: FaserF/repo-template\n          ref: main\n",
        encoding="utf-8",
    )
    errs = mod.check_template_checkout_refs(tmp_path)
    assert len(errs) == 1 and "TEMPLATE_CHECKOUT_REF" in errs[0] and "main" in errs[0], errs


def test_builtin_plugin_schema_parity(tmp_path: pathlib.Path) -> None:
    cfg = tmp_path / "plugins" / "antigravity" / "config.yaml"
    kt = (
        tmp_path
        / "feature"
        / "plugin-store"
        / "src"
        / "main"
        / "java"
        / "de"
        / "faserf"
        / "pluginstore"
        / "BuiltinPluginConfigMappings.kt"
    )
    cfg.parent.mkdir(parents=True)
    kt.parent.mkdir(parents=True)
    cfg.write_text(
        "schema:\n  enabled: bool\n  default_mode: list(a|b)\n  relay_fallback: list(off|on)\n",
        encoding="utf-8",
    )
    kt.write_text(
        'SLUG_ANTIGRAVITY -> current.copy(\n'
        '    agyPluginEnabled = enabled,\n'
        '    agyDefaultMode = options["default_mode"] as? String ?: "standard",\n'
        '    agyRelayFallback = options["relay_fallback"] as? String ?: "off",\n'
        ')\nSLUG_OTHER -> current\n',
        encoding="utf-8",
    )
    assert mod.check_builtin_plugin_schema_parity(tmp_path) == []

    kt.write_text(
        'SLUG_ANTIGRAVITY -> current.copy(\n'
        '    agyPluginEnabled = enabled,\n'
        ')\nSLUG_OTHER -> current\n',
        encoding="utf-8",
    )
    errs = mod.check_builtin_plugin_schema_parity(tmp_path)
    assert any("default_mode" in e for e in errs) and any("relay_fallback" in e for e in errs), errs


def test_file_line_limits_and_web_auth(tmp_path: pathlib.Path) -> None:
    small = tmp_path / "ok.py"
    small.write_text("a = 1\n" * 500, encoding="utf-8")
    assert mod.check_file_line_limits(tmp_path) == []
    big = tmp_path / "too_big.py"
    big.write_text("a = 1\n" * 501, encoding="utf-8")
    assert any("too_big.py" in e for e in mod.check_file_line_limits(tmp_path))

    web_src = tmp_path / "web" / "src"
    web_src.mkdir(parents=True)
    (web_src / "lib").mkdir()
    (web_src / "lib" / "api.ts").write_text('fetch("/api/health")\n', encoding="utf-8")
    (web_src / "bad.tsx").write_text('fetch("/api/v1/items")\n', encoding="utf-8")
    errs = mod.check_web_api_auth_parity(tmp_path)
    assert len(errs) == 1 and "bad.tsx" in errs[0], errs
