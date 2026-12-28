"""Unit tests for centralized scripts/validate-plugins.py & generate-plugin-changelog.py shims (v2.0 only)."""

from __future__ import annotations

import importlib.util
import json
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
_VP_PATH = REPO_ROOT / "scripts" / "validate-plugins.py"
_SPEC = importlib.util.spec_from_file_location("validate_plugins", _VP_PATH)
assert _SPEC is not None and _SPEC.loader is not None
vp = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(vp)


def _make_v2_fixture(
    root: Path,
    *,
    schema_version: str = "2.1",
    removable: bool = True,
    core_protected: bool = False,
    availability: str = "default_on",
    default_enabled: bool = True,
    options_enabled: bool = True,
    preset_defaults: dict[str, bool] | None = None,
    engine: str = "native:sample",
) -> Path:
    p = root / "sample"
    (p / "translations").mkdir(parents=True, exist_ok=True)
    entry: dict[str, Any] = {
        "slug": "sample",
        "path": "sample",
        "kind": "virtual_app",
        "integration_type": "virtual_app",
        "iot_class": "local_polling",
        "quality_scale": "silver",
        "platforms": ["android_tv", "web"],
        "facets": ["virtual_app"],
        "default_enabled": default_enabled,
        "removable": removable,
        "core_protected": core_protected,
        "availability": availability,
    }
    extra_pd = ""
    if preset_defaults is not None:
        entry["preset_defaults"] = preset_defaults
        extra_pd = "preset_defaults:\n" + "".join(f"  {k}: {str(v).lower()}\n" for k, v in preset_defaults.items())
    (root / "repository.json").write_text(
        json.dumps(
            {
                "name": "Test",
                "url": "https://example.com",
                "maintainer": "Test",
                "schema_version": schema_version,
                "channels": ["stable"],
                "plugins": [entry],
            }
        ),
        encoding="utf-8",
    )
    (p / "config.yaml").write_text(
        f'slug: sample\nschema_version: "{schema_version}"\nbuiltin: true\n'
        f"removable: {str(removable).lower()}\nkind: virtual_app\n"
        f"integration_type: virtual_app\niot_class: local_polling\nquality_scale: silver\n"
        f"platforms:\n  - android_tv\n  - web\nfacets:\n  - virtual_app\n"
        f"default_enabled: {str(default_enabled).lower()}\ncore_protected: {str(core_protected).lower()}\n"
        f"availability: {availability}\nengine: {engine}\n{extra_pd}"
        f"options:\n  enabled: {str(options_enabled).lower()}\nschema:\n  enabled: bool\nsecrets:\n  - token\n",
        encoding="utf-8",
    )
    (p / "DOCS.md").write_text(
        "# Sample Docs\n\n"
        "Sample documentation for plugin validation testing.\n\n"
        "## Setup\n\n"
        "Install the sample plugin through the plugin store.\n"
        "Ensure all prerequisites are available before enabling.\n\n"
        "## Configuration\n\n"
        "Enable the plugin via `options.enabled`.\n"
        "Configure the required `token` secret in settings.\n\n"
        "## Troubleshooting\n\n"
        "Check logs when startup fails.\n",
        encoding="utf-8",
    )
    (p / "README.md").write_text(
        "# Sample Plugin\n\n"
        "A sample plugin fixture used for automated validation.\n\n"
        "## Features\n\n"
        "- Provides a minimal v2.1 compliant plugin structure.\n",
        encoding="utf-8",
    )
    (p / "icon.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg"></svg>', encoding="utf-8")
    tr = "configuration:\n  enabled:\n    name: On\nsecrets:\n  token:\n    name: Token\n"
    (p / "translations/en.yaml").write_text(tr, encoding="utf-8")
    (p / "translations/de.yaml").write_text(tr, encoding="utf-8")
    return p


def test_valid_v2_and_rejects_v1(tmp_path: Path) -> None:
    r2 = tmp_path / "v2"
    _make_v2_fixture(r2)
    assert vp.validate_plugins_dir(r2, require_official=False, validate_examples=False) == []

    r1 = tmp_path / "v1"
    _make_v2_fixture(r1, schema_version="1.0")
    errs = vp.validate_plugins_dir(r1, require_official=False, validate_examples=False)
    assert any("2.1" in e for e in errs)


def test_translation_mismatch_and_core_protected(tmp_path: Path) -> None:
    r2 = tmp_path / "v2"
    p2 = _make_v2_fixture(r2)
    (p2 / "translations/de.yaml").write_text("configuration:\n  enabled:\n    name: An\n", encoding="utf-8")
    assert any(
        "translation mismatch" in e
        for e in vp.validate_plugins_dir(r2, require_official=False, validate_examples=False)
    )

    r_bad = tmp_path / "bad"
    _make_v2_fixture(r_bad, removable=True, core_protected=True)
    assert any(
        "core_protected" in e for e in vp.validate_plugins_dir(r_bad, require_official=False, validate_examples=False)
    )


def test_availability_preset_and_js_engine(tmp_path: Path) -> None:
    opt_pd = {"minimal_standalone": False, "default": False, "faserf_default": True}
    r_opt = tmp_path / "opt"
    _make_v2_fixture(r_opt, availability="opt_in", default_enabled=False, options_enabled=False, preset_defaults=opt_pd)
    assert vp.validate_plugins_dir(r_opt, require_official=False, validate_examples=False) == []

    r_js = tmp_path / "missing_js"
    _make_v2_fixture(r_js, engine="js:sample")
    assert any(
        "requires 'plugin.js'" in e
        for e in vp.validate_plugins_dir(r_js, require_official=False, validate_examples=False)
    )


def test_repo_plugins_and_changelog_cache_pass() -> None:
    assert vp.validate_plugins_dir(REPO_ROOT / "plugins") == []
    cache_path = REPO_ROOT / "plugins" / "changelog-cache.json"
    assert cache_path.is_file()
    cache = json.loads(cache_path.read_text(encoding="utf-8"))
    repo = json.loads((REPO_ROOT / "plugins" / "repository.json").read_text(encoding="utf-8"))
    assert cache["schema_version"] == "2.1"
    assert {e["slug"] for e in repo["plugins"]}.issubset(set(cache["plugins"].keys()))
