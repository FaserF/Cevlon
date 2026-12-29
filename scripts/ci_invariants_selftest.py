"""Self-test suite for `scripts/check-ci-invariants.py`."""

from __future__ import annotations

import pathlib
import tempfile
from collections.abc import Callable

CheckFn = Callable[[pathlib.Path], list[str]]
VERIFICATION_ONLY_WORKFLOWS = frozenset(
    {
        "build.yml",
        "ci.yml",
        "docker.yml",
        "e2e.yml",
        "link-checker.yml",
        "linter.yml",
        "ui-audit.yml",
    }
)
MUTABLE_TEMPLATE_REFS = frozenset({"main", "master", "HEAD"})


def check_workflow_permissions(
    root: pathlib.Path,
    load_yaml: Callable[[pathlib.Path], dict | None],
) -> list[str]:
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    errors: list[str] = []
    for wf in sorted(wf_dir.glob("*.yml")):
        if wf.name not in VERIFICATION_ONLY_WORKFLOWS:
            continue
        doc = load_yaml(wf)
        if not doc:
            continue
        perms = doc.get("permissions")
        rel = wf.relative_to(root).as_posix()
        if isinstance(perms, str) and perms.lower() == "write-all":
            errors.append(
                f"{rel}:1: [WORKFLOW_LEAST_PRIVILEGE] Top-level permissions must not be 'write-all'"
            )
        elif isinstance(perms, dict):
            writes = sorted(k for k, v in perms.items() if str(v).lower() == "write")
            if writes:
                errors.append(
                    f"{rel}:1: [WORKFLOW_LEAST_PRIVILEGE] Verification workflow has top-level write permissions: {writes}"
                )
    return errors


def check_template_checkout_refs(
    root: pathlib.Path,
    load_yaml: Callable[[pathlib.Path], dict | None],
) -> list[str]:
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    errors: list[str] = []
    for wf in sorted(wf_dir.glob("*.yml")):
        doc = load_yaml(wf)
        jobs = doc.get("jobs") if doc else None
        if not isinstance(jobs, dict):
            continue
        rel = wf.relative_to(root).as_posix()
        for job_name, job in jobs.items():
            if not isinstance(job, dict):
                continue
            steps = job.get("steps")
            if not isinstance(steps, list):
                continue
            for step in steps:
                if not isinstance(step, dict):
                    continue
                cfg = step.get("with")
                if (
                    isinstance(cfg, dict)
                    and cfg.get("repository") == "FaserF/repo-template"
                ):
                    ref = str(cfg.get("ref", "")).strip()
                    if not ref or ref in MUTABLE_TEMPLATE_REFS:
                        errors.append(
                            f"{rel}:1: [TEMPLATE_CHECKOUT_REF] Job '{job_name}' checks out "
                            f"FaserF/repo-template with mutable ref '{ref or '<unset>'}' (pin to v12 or SHA)"
                        )
    return errors


def run_self_test(
    *,
    check_file_line_limits: CheckFn,
    check_gradle_ci_test_parity: CheckFn,
    check_unified_server_routes: CheckFn,
    check_web_api_auth_parity: CheckFn,
    check_workflow_hygiene: CheckFn,
    check_workflow_concurrency: CheckFn,
    check_workflow_permissions: CheckFn,
    check_template_checkout_refs: CheckFn,
    check_builtin_plugin_schema_parity: CheckFn,
) -> int:
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        big = tmp / "big.py"
        big.write_text("x = 1\n" * 501, encoding="utf-8")
        assert any("FILE_LINE_LIMIT" in e for e in check_file_line_limits(tmp))
        big.unlink()

        (tmp / "settings.gradle.kts").write_text(
            'include(\n    ":app",\n    ":core:demo",\n    ":app-desktop",\n)\n',
            encoding="utf-8",
        )
        wf_dir = tmp / ".github" / "workflows"
        wf_dir.mkdir(parents=True)
        (wf_dir / "build.yml").write_text(
            "concurrency:\n  group: b\n  cancel-in-progress: false\n"
            "permissions:\n  contents: write\n"
            "jobs:\n  t:\n    runs-on: ubuntu-latest\n    timeout-minutes: 10\n"
            "    steps:\n      - uses: actions/checkout@v7\n"
            "        with:\n          repository: FaserF/repo-template\n          ref: main\n"
            "      - run: ./gradlew testStandardDebugUnitTest\n",
            encoding="utf-8",
        )
        assert any(":core:demo" in e for e in check_gradle_ci_test_parity(tmp))
        assert any("WORKFLOW_CONCURRENCY" in e for e in check_workflow_concurrency(tmp))
        assert any(
            "WORKFLOW_LEAST_PRIVILEGE" in e for e in check_workflow_permissions(tmp)
        )
        assert any(
            "TEMPLATE_CHECKOUT_REF" in e for e in check_template_checkout_refs(tmp)
        )
        assert any("Unpinned action" in e for e in check_workflow_hygiene(tmp))

        (tmp / "server" / "media_hub").mkdir(parents=True)
        (tmp / "server" / "hermes_hub").mkdir(parents=True)
        (tmp / "server" / "app.py").write_text("def assert_no_duplicate_routes(a): pass\n", encoding="utf-8")
        (tmp / "server" / "media_hub" / "r.py").write_text(
            '@router.get("/api/v1/dup/items")\ndef x(): pass\n',
            encoding="utf-8",
        )
        (tmp / "server" / "hermes_hub" / "r.py").write_text(
            '@routes.get("/api/v1/dup/items")\ndef y(): pass\n',
            encoding="utf-8",
        )
        gw_errs = check_unified_server_routes(tmp)
        assert len(gw_errs) == 1 and "/api/v1/dup/items" in gw_errs[0], gw_errs

        (tmp / "web" / "src").mkdir(parents=True)
        (tmp / "web" / "src" / "bad.ts").write_text(
            'fetch("/api/v1/demo")\n', encoding="utf-8"
        )
        assert any("WEB_API_AUTH_PARITY" in e for e in check_web_api_auth_parity(tmp))

        p_cfg = tmp / "plugins" / "antigravity" / "config.yaml"
        p_cfg.parent.mkdir(parents=True)
        p_cfg.write_text(
            "schema:\n  enabled: bool\n  mapped_key: bool\n  missing_key: str\n",
            encoding="utf-8",
        )
        m_kt = (
            tmp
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
        m_kt.parent.mkdir(parents=True)
        m_kt.write_text(
            'SLUG_ANTIGRAVITY -> current.copy(\n    agyMapped = options["mapped_key"] as? Boolean ?: false,\n)\nSLUG_OTHER -> current\n',
            encoding="utf-8",
        )
        schema_errs = check_builtin_plugin_schema_parity(tmp)
        assert len(schema_errs) == 1 and "missing_key" in schema_errs[0], schema_errs
    print("check-ci-invariants.py self-test OK")
    return 0
