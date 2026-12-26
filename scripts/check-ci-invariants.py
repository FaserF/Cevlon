#!/usr/bin/env python3
"""Cross-surface CI invariant gate for FaserF/smarthome-launcher.

Checks:
1. FILE_LINE_LIMIT: First-party source/config/doc files stay <= 500 lines.
2. GRADLE_CI_TEST_PARITY: Every module in settings.gradle.kts (except :app-desktop)
   has a matching unit test task in .github/workflows/build.yml.
3. GATEWAY_PREFIX_PARITY: Every /api/v1/<seg> and /api/ws/<seg> prefix in server/media_hub/
   is routed in server/gateway.py MEDIA_HUB_PREFIXES.
4. WEB_API_AUTH_PARITY: web/src/**/*.{ts,tsx} does not call raw fetch("/api/...") bypassing apiFetch.
5. WORKFLOW_HYGIENE: External actions use 40-hex SHAs and jobs set finite timeout-minutes.
6. WORKFLOW_CONCURRENCY: Workflows declare concurrency + cancel-in-progress matching role.
7. WORKFLOW_LEAST_PRIVILEGE: Verification-only workflows avoid top-level write permissions.
8. TEMPLATE_CHECKOUT_REF: FaserF/repo-template checkouts do not pin mutable ref: main/master.
9. PLUGIN_SCHEMA_PARITY: plugins/antigravity/config.yaml schema keys map in BuiltinPluginConfigMappings.kt.
"""

from __future__ import annotations

import pathlib
import re
import sys
import tempfile

import yaml

MAX_LINES = 500
LINE_LIMIT_SUFFIXES = {
    ".kt", ".kts", ".java", ".py", ".ts", ".tsx", ".js", ".mjs", ".rs",
    ".css", ".xml", ".yml", ".yaml", ".md", ".sh", ".ps1", ".json",
}
SKIP_DIRS = {
    ".git", ".gradle", ".faserf-swarm", "build", "dist", "out-apks",
    "node_modules", "target", ".venv", "venv", "coverage", "third_party", "licenses",
}

INCLUDE_BLOCK_RE = re.compile(r"\binclude\s*\(([\s\S]*?)\)")
MODULE_NAME_RE = re.compile(r'":([a-zA-Z0-9_:-]+)"')
ROUTER_PREFIX_RE = re.compile(r"""APIRouter\([^)]*prefix\s*=\s*["'](/api/(?:v1|ws)/[^"']+)["']""")
ROUTE_DECORATOR_RE = re.compile(r"""@\w+\.(?:get|post|put|patch|delete|websocket|api_route)\(\s*["'](/api/(?:v1|ws)/[^"']+)["']""")
MEDIA_PREFIXES_RE = re.compile(r"MEDIA_HUB_PREFIXES\s*:[^=]*=\s*\(([\s\S]*?)\)")
RAW_FETCH_API_RE = re.compile(r"""(?<![\w.])fetch\s*\(\s*["'`]\.?/api/""")
USES_RE = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)")
SHA_PIN_RE = re.compile(r"@[0-9a-f]{40}$")
REUSABLE_TEMPLATE_RE = re.compile(r"^FaserF/repo-template/\.github/workflows/reusable-[\w.-]+\.yml@v\d+$")
EXEMPT_GATEWAY_PATHS = frozenset({"/api/v1/media-group-sessions"})
VERIFICATION_ONLY_WORKFLOWS = frozenset({
    "build.yml", "ci.yml", "docker.yml", "e2e.yml", "link-checker.yml", "linter.yml", "ui-audit.yml",
})
RELEASE_PUBLISH_WORKFLOWS = frozenset({
    "dev-bump.yml", "pages.yml", "release.yml", "scheduled-beta.yml", "update-mediaservicecore.yml",
})
MUTABLE_TEMPLATE_REFS = frozenset({"main", "master", "HEAD"})
PLUGIN_SCHEMA_ALLOWLIST = frozenset({"enabled"})


def _iter_first_party_files(root: pathlib.Path) -> list[pathlib.Path]:
    return [
        p for p in sorted(root.rglob("*"))
        if p.is_file()
        and not any(part in SKIP_DIRS for part in p.relative_to(root).parts)
        and p.suffix.lower() in LINE_LIMIT_SUFFIXES
        and not p.name.endswith((".min.js", ".min.css"))
    ]


def _load_line_limit_excludes(root: pathlib.Path) -> set[str]:
    excludes = {"package-lock.json", "plugins/repository.json"}
    cfg = root / ".github" / "repo-config.yml"
    if cfg.is_file():
        for line in cfg.read_text(encoding="utf-8", errors="replace").splitlines():
            stripped = line.strip()
            if stripped.startswith("- path:"):
                excludes.add(stripped.split(":", 1)[1].strip().strip("\"'"))
    return excludes


def _load_workflow_yaml(wf: pathlib.Path) -> dict[str, object] | None:
    try:
        loaded = yaml.safe_load(wf.read_text(encoding="utf-8"))
    except (OSError, yaml.YAMLError):
        return None
    return loaded if isinstance(loaded, dict) else None


def check_file_line_limits(root: pathlib.Path) -> list[str]:
    errors: list[str] = []
    excludes = _load_line_limit_excludes(root)
    for path in _iter_first_party_files(root):
        rel_str = path.relative_to(root).as_posix()
        if rel_str in excludes or path.name in excludes:
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        count = text.count("\n") + (1 if text and not text.endswith("\n") else 0)
        if count > MAX_LINES:
            errors.append(f"{rel_str}:{count}: [FILE_LINE_LIMIT] {count} lines exceeds limit ({MAX_LINES})")
    return errors


def check_gradle_ci_test_parity(root: pathlib.Path) -> list[str]:
    settings = root / "settings.gradle.kts"
    build_yml = root / ".github" / "workflows" / "build.yml"
    if not settings.is_file() or not build_yml.is_file():
        return []
    settings_text = settings.read_text(encoding="utf-8")
    build_text = build_yml.read_text(encoding="utf-8")
    modules = [
        m.group(1)
        for block in INCLUDE_BLOCK_RE.finditer(settings_text)
        for m in MODULE_NAME_RE.finditer(block.group(1))
        if m.group(1) != "app-desktop"
    ]
    errors: list[str] = []
    for mod in modules:
        if mod == "app":
            if not re.search(r"\btestStandardDebugUnitTest\b", build_text):
                errors.append(".github/workflows/build.yml:1: [GRADLE_CI_TEST_PARITY] Missing root unit test task for ':app'")
        elif not re.search(rf":{re.escape(mod)}:test\w*", build_text):
            errors.append(f".github/workflows/build.yml:1: [GRADLE_CI_TEST_PARITY] Missing CI unit test task for ':{mod}'")
    return errors


def _extract_gateway_prefixes(gateway_text: str) -> list[str]:
    m = MEDIA_PREFIXES_RE.search(gateway_text)
    return re.findall(r'"(/[^"]+)"', m.group(1)) if m else []


def _prefix_covered(route: str, prefixes: list[str]) -> bool:
    clean = route.split("{", 1)[0]
    if clean.rstrip("/") in EXEMPT_GATEWAY_PATHS:
        return True
    return any(
        clean == p.rstrip("/") or clean.startswith((p, p.rstrip("/") + "/"))
        for p in prefixes
    )


def check_gateway_prefix_parity(root: pathlib.Path) -> list[str]:
    gateway = root / "server" / "gateway.py"
    media_hub = root / "server" / "media_hub"
    if not gateway.is_file() or not media_hub.is_dir():
        return []
    prefixes = _extract_gateway_prefixes(gateway.read_text(encoding="utf-8"))
    if not prefixes:
        return ["server/gateway.py:1: [GATEWAY_PREFIX_PARITY] Could not parse MEDIA_HUB_PREFIXES"]
    errors: list[str] = []
    seen: set[str] = set()
    for py_file in sorted(media_hub.rglob("*.py")):
        if "tests" in py_file.parts:
            continue
        text = py_file.read_text(encoding="utf-8", errors="replace")
        for regex in (ROUTER_PREFIX_RE, ROUTE_DECORATOR_RE):
            for match in regex.finditer(text):
                parts = [p for p in match.group(1).split("{", 1)[0].rstrip("/").split("/") if p]
                if len(parts) < 3:
                    continue
                seg_path = "/" + "/".join(parts)
                if seg_path in seen:
                    continue
                seen.add(seg_path)
                if not _prefix_covered(seg_path, prefixes):
                    ln = text.count("\n", 0, match.start()) + 1
                    errors.append(
                        f"{py_file.relative_to(root)}:{ln}: [GATEWAY_PREFIX_PARITY] "
                        f"Route '{seg_path}' not covered by server/gateway.py MEDIA_HUB_PREFIXES"
                    )
    return errors


def check_web_api_auth_parity(root: pathlib.Path) -> list[str]:
    web_src = root / "web" / "src"
    if not web_src.is_dir():
        return []
    errors: list[str] = []
    for path in sorted(web_src.rglob("*")):
        if not path.is_file() or path.suffix not in {".ts", ".tsx"}:
            continue
        rel = path.relative_to(root)
        if rel.as_posix() == "web/src/lib/api.ts" or "__tests__" in rel.parts or ".test." in path.name:
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        for match in RAW_FETCH_API_RE.finditer(text):
            ln = text.count("\n", 0, match.start()) + 1
            errors.append(f"{rel}:{ln}: [WEB_API_AUTH_PARITY] Raw fetch('/api/...') bypasses apiFetch/X-Telegram-Init-Data")
    return errors


def check_workflow_hygiene(root: pathlib.Path) -> list[str]:
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    errors: list[str] = []
    for wf in sorted(wf_dir.glob("*.yml")):
        rel = wf.relative_to(root)
        lines = wf.read_text(encoding="utf-8").splitlines()
        in_jobs, cur_job, cur_job_line, job_lines = False, None, 0, []

        def _flush_job(file_rel: pathlib.Path, name: str | None, start_ln: int, body: list[str]) -> None:
            if not name:
                return
            joined = "\n".join(body)
            if re.search(r"^\s{4}runs-on:", joined, re.MULTILINE) and not re.search(
                r"^\s{4}timeout-minutes:\s*\d+", joined, re.MULTILINE
            ):
                errors.append(f"{file_rel}:{start_ln}: [WORKFLOW_HYGIENE] Job '{name}' missing finite timeout-minutes")

        for idx, line in enumerate(lines, start=1):
            stripped = line.strip()
            if stripped and not stripped.startswith("#"):
                um = USES_RE.match(line)
                if um:
                    ref = um.group(1)
                    if not ref.startswith("./") and not REUSABLE_TEMPLATE_RE.match(ref) and not SHA_PIN_RE.search(ref):
                        errors.append(f"{rel}:{idx}: [WORKFLOW_HYGIENE] Unpinned action '{ref}' (use 40-hex SHA)")
            if re.match(r"^jobs:\s*$", line):
                in_jobs = True
                continue
            if in_jobs and re.match(r"^[a-zA-Z]", line):
                _flush_job(rel, cur_job, cur_job_line, job_lines)
                cur_job, job_lines, in_jobs = None, [], False
                continue
            if in_jobs:
                jm = re.match(r"^  ([a-zA-Z0-9_-]+):\s*$", line)
                if jm:
                    _flush_job(rel, cur_job, cur_job_line, job_lines)
                    cur_job, cur_job_line, job_lines = jm.group(1), idx, []
                elif cur_job is not None:
                    job_lines.append(line)
        _flush_job(rel, cur_job, cur_job_line, job_lines)
    return errors


def check_workflow_concurrency(root: pathlib.Path) -> list[str]:
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    errors: list[str] = []
    for wf in sorted(wf_dir.glob("*.yml")):
        doc = _load_workflow_yaml(wf)
        if not doc or "jobs" not in doc:
            continue
        rel = wf.relative_to(root).as_posix()
        conc = doc.get("concurrency")
        if not isinstance(conc, dict) or "cancel-in-progress" not in conc:
            errors.append(f"{rel}:1: [WORKFLOW_CONCURRENCY] Missing concurrency.cancel-in-progress")
            continue
        cip = conc["cancel-in-progress"]
        cip_str = str(cip).strip().lower()
        if wf.name in RELEASE_PUBLISH_WORKFLOWS:
            if cip is True or cip_str == "true":
                errors.append(f"{rel}:1: [WORKFLOW_CONCURRENCY] Release/publish workflow must not set cancel-in-progress: true")
        elif wf.name in VERIFICATION_ONLY_WORKFLOWS:
            allowed_expr = "!startswith(github.ref, 'refs/tags/v')" in cip_str or "github.event_name == 'pull_request'" in cip_str
            if not (cip is True or cip_str == "true" or allowed_expr):
                errors.append(
                    f"{rel}:1: [WORKFLOW_CONCURRENCY] Verification workflow must set cancel-in-progress: true "
                    f"(or tag-guarded expression), got {cip!r}"
                )
    return errors


def check_workflow_permissions(root: pathlib.Path) -> list[str]:
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    errors: list[str] = []
    for wf in sorted(wf_dir.glob("*.yml")):
        if wf.name not in VERIFICATION_ONLY_WORKFLOWS:
            continue
        doc = _load_workflow_yaml(wf)
        if not doc:
            continue
        perms = doc.get("permissions")
        rel = wf.relative_to(root).as_posix()
        if isinstance(perms, str) and perms.lower() == "write-all":
            errors.append(f"{rel}:1: [WORKFLOW_LEAST_PRIVILEGE] Top-level permissions must not be 'write-all'")
        elif isinstance(perms, dict):
            writes = sorted(k for k, v in perms.items() if str(v).lower() == "write")
            if writes:
                errors.append(
                    f"{rel}:1: [WORKFLOW_LEAST_PRIVILEGE] Verification workflow has top-level write permissions: {writes}"
                )
    return errors


def check_template_checkout_refs(root: pathlib.Path) -> list[str]:
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    errors: list[str] = []
    for wf in sorted(wf_dir.glob("*.yml")):
        doc = _load_workflow_yaml(wf)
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
                if isinstance(cfg, dict) and cfg.get("repository") == "FaserF/repo-template":
                    ref = str(cfg.get("ref", "")).strip()
                    if not ref or ref in MUTABLE_TEMPLATE_REFS:
                        errors.append(
                            f"{rel}:1: [TEMPLATE_CHECKOUT_REF] Job '{job_name}' checks out "
                            f"FaserF/repo-template with mutable ref '{ref or '<unset>'}' (pin to v11 or SHA)"
                        )
    return errors


def check_builtin_plugin_schema_parity(root: pathlib.Path) -> list[str]:
    cfg_path = root / "plugins" / "antigravity" / "config.yaml"
    map_path = root / "feature" / "plugin-store" / "src" / "main" / "java" / "de" / "faserf" / "pluginstore" / "BuiltinPluginConfigMappings.kt"
    if not cfg_path.is_file() or not map_path.is_file():
        return []
    doc = _load_workflow_yaml(cfg_path)
    schema = doc.get("schema") if doc else None
    if not isinstance(schema, dict):
        return ["plugins/antigravity/config.yaml:1: [PLUGIN_SCHEMA_PARITY] Missing schema mapping"]
    kt_text = map_path.read_text(encoding="utf-8")
    branch = re.search(r"SLUG_ANTIGRAVITY\s*->\s*current\.copy\(([\s\S]*?)\)\s*\n\s*SLUG_", kt_text)
    if not branch:
        return [
            (
                "feature/plugin-store/src/main/java/de/faserf/pluginstore/BuiltinPluginConfigMappings.kt:1: "
                "[PLUGIN_SCHEMA_PARITY] Could not locate SLUG_ANTIGRAVITY mapping block"
            )
        ]
    block = branch.group(1)
    errors: list[str] = []
    for key in sorted(schema):
        if key in PLUGIN_SCHEMA_ALLOWLIST:
            continue
        if f'options["{key}"]' not in block:
            errors.append(
                f"plugins/antigravity/config.yaml:1: [PLUGIN_SCHEMA_PARITY] "
                f"Schema key '{key}' is not mapped in BuiltinPluginConfigMappings.kt SLUG_ANTIGRAVITY"
            )
    return errors


def run_all_checks(root: pathlib.Path) -> list[str]:
    return [
        *check_file_line_limits(root),
        *check_gradle_ci_test_parity(root),
        *check_gateway_prefix_parity(root),
        *check_web_api_auth_parity(root),
        *check_workflow_hygiene(root),
        *check_workflow_concurrency(root),
        *check_workflow_permissions(root),
        *check_template_checkout_refs(root),
        *check_builtin_plugin_schema_parity(root),
    ]


def self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        big = tmp / "big.py"
        big.write_text("x = 1\n" * 501, encoding="utf-8")
        assert any("FILE_LINE_LIMIT" in e for e in check_file_line_limits(tmp))
        big.unlink()

        (tmp / "settings.gradle.kts").write_text('include(\n    ":app",\n    ":core:demo",\n    ":app-desktop",\n)\n', encoding="utf-8")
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
        assert any("WORKFLOW_LEAST_PRIVILEGE" in e for e in check_workflow_permissions(tmp))
        assert any("TEMPLATE_CHECKOUT_REF" in e for e in check_template_checkout_refs(tmp))
        assert any("Unpinned action" in e for e in check_workflow_hygiene(tmp))

        (tmp / "server" / "media_hub").mkdir(parents=True)
        (tmp / "server" / "gateway.py").write_text('MEDIA_HUB_PREFIXES: tuple[str, ...] = (\n    "/api/v1/ok/",\n)\n', encoding="utf-8")
        (tmp / "server" / "media_hub" / "r.py").write_text('@router.get("/api/v1/missing/items")\ndef x(): pass\n@router.get("/api/v1/ok/items")\ndef y(): pass\n', encoding="utf-8")
        gw_errs = check_gateway_prefix_parity(tmp)
        assert len(gw_errs) == 1 and "/api/v1/missing" in gw_errs[0], gw_errs

        (tmp / "web" / "src").mkdir(parents=True)
        (tmp / "web" / "src" / "bad.ts").write_text('fetch("/api/v1/demo")\n', encoding="utf-8")
        assert any("WEB_API_AUTH_PARITY" in e for e in check_web_api_auth_parity(tmp))

        p_cfg = tmp / "plugins" / "antigravity" / "config.yaml"
        p_cfg.parent.mkdir(parents=True)
        p_cfg.write_text("schema:\n  enabled: bool\n  mapped_key: bool\n  missing_key: str\n", encoding="utf-8")
        m_kt = tmp / "feature" / "plugin-store" / "src" / "main" / "java" / "de" / "faserf" / "pluginstore" / "BuiltinPluginConfigMappings.kt"
        m_kt.parent.mkdir(parents=True)
        m_kt.write_text(
            'SLUG_ANTIGRAVITY -> current.copy(\n    agyMapped = options["mapped_key"] as? Boolean ?: false,\n)\nSLUG_OTHER -> current\n',
            encoding="utf-8",
        )
        schema_errs = check_builtin_plugin_schema_parity(tmp)
        assert len(schema_errs) == 1 and "missing_key" in schema_errs[0], schema_errs
    print("check-ci-invariants.py self-test OK")
    return 0


def main(argv: list[str]) -> int:
    if "--self-test" in argv:
        return self_test()
    root = pathlib.Path(argv[0]) if argv else pathlib.Path(__file__).resolve().parent.parent
    errors = run_all_checks(root)
    if errors:
        for err in errors:
            print(err, file=sys.stderr)
        print(f"check-ci-invariants.py: FAILED ({len(errors)} issue(s))", file=sys.stderr)
        return 1
    print(
        "check-ci-invariants.py: OK (line limits, Gradle, gateway, web auth, "
        "workflow hygiene/concurrency/permissions/refs, plugin schema parity)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
