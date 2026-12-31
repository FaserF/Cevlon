# SPDX-License-Identifier: GPL-3.0-only
"""Tests for unified typed runtime option coercion across all 89 official plugins."""

from __future__ import annotations

import json
import subprocess
from pathlib import Path
from typing import Any

import yaml

from media_hub.plugin_options import coerce_typed_options

REPO_ROOT = Path(__file__).resolve().parents[2]
PLUGINS_DIR = REPO_ROOT / "plugins"


def _run_js_hook(slug: str, hook: str, ctx: dict[str, Any]) -> dict[str, Any]:
    source = (PLUGINS_DIR / slug / "plugin.js").read_text(encoding="utf-8")
    runner = (
        "const vm = require('vm');"
        "const input = JSON.parse(process.argv[1]);"
        "const sandbox = { console: { log(){}, debug(){}, warn(){}, error(){} } };"
        "const vmCtx = vm.createContext(sandbox);"
        "vm.runInContext(input.source, vmCtx, { timeout: 2000 });"
        "const fn = vmCtx[input.hook];"
        "if (typeof fn !== 'function') { process.stdout.write(JSON.stringify({ ok: false, error: 'missing_hook' })); process.exit(0); }"
        "const out = fn(input.ctx);"
        "process.stdout.write(JSON.stringify({ ok: true, result: out }));"
    )
    proc = subprocess.run(
        ["node", "-e", runner, json.dumps({"source": source, "hook": hook, "ctx": ctx})],
        capture_output=True,
        text=True,
        check=True,
        timeout=10,
    )
    return json.loads(proc.stdout)


def test_coerce_typed_options_all_schema_types() -> None:
    schema = {
        "enabled": "bool",
        "port": "int(1024,65535)",
        "count": "int",
        "base_url": "url",
        "mode": "list(libmpv|external)",
        "disabled_providers": "list",
        "label": "str",
    }
    defaults = {
        "enabled": True,
        "port": 8765,
        "count": 5,
        "base_url": "https://example.com/",
        "mode": "libmpv",
        "disabled_providers": [],
        "label": "default",
    }
    overrides = {
        "enabled": "false",
        "port": "99999",
        "count": "12",
        "base_url": " https://hub.example.org/// ",
        "mode": "INVALID",
        "disabled_providers": "a, b , , c",
        "label": " custom ",
    }

    out = coerce_typed_options(schema, defaults, overrides)
    assert out["enabled"] is False
    assert out["port"] == 65535
    assert out["count"] == 12
    assert out["base_url"] == "https://hub.example.org"
    assert out["mode"] == "libmpv"
    assert out["disabled_providers"] == ["a", "b", "c"]
    assert out["label"] == "custom"


def test_all_89_official_plugin_config_yaml_schemas_match_and_coerce() -> None:
    configs = sorted(PLUGINS_DIR.glob("*/config.yaml"))
    assert len(configs) == 89

    for cfg_path in configs:
        data = yaml.safe_load(cfg_path.read_text(encoding="utf-8"))
        assert isinstance(data, dict), cfg_path
        options = data.get("options") or {}
        schema = data.get("schema") or {}
        assert set(options) == set(schema), f"options/schema drift in {cfg_path}"

        typed = coerce_typed_options(schema, options)
        assert set(options).issubset(set(typed)), f"missing keys after coerce in {cfg_path}"


def test_all_18_js_plugins_have_valid_syntax() -> None:
    js_files = sorted(PLUGINS_DIR.glob("*/plugin.js"))
    assert len(js_files) == 18
    for js_file in js_files:
        proc = subprocess.run(["node", "--check", str(js_file)], capture_output=True, text=True, timeout=10)
        assert proc.returncode == 0, f"syntax error in {js_file}: {proc.stderr}"


def test_js_plugins_coerce_string_typed_options_at_runtime() -> None:
    mydealz = _run_js_hook(
        "ha-mydealz-deals",
        "onNotificationSourcePoll",
        {
            "options": {
                "enabled": "true",
                "min_temperature": "150",
                "include_freebies": "false",
                "max_items_per_poll": "1",
            },
            "events": [
                {"id": "1", "title": "Hot Deal", "temperature": 200},
                {"id": "2", "title": "Freebie", "temperature": 10, "is_freebie": True},
                {"id": "3", "title": "Second Hot", "temperature": 300},
            ],
        },
    )
    assert mydealz["ok"] is True
    assert mydealz["result"]["min_temperature"] == 150
    assert len(mydealz["result"]["items"]) == 1

    km = _run_js_hook(
        "ha-kadermanager-events",
        "onNotificationSourcePoll",
        {
            "options": {
                "enabled": "true",
                "access_mode": "INVALID_MODE",
            },
            "events": [],
        },
    )
    assert km["ok"] is True
    assert km["result"]["capability"]["mode"] == "read_only"

    otp = _run_js_hook(
        "otp-parcel-extractor",
        "onNotificationTriage",
        {
            "title": "Security code",
            "body": "Your OTP code is 123456",
            "options": {
                "enabled": "1",
                "otp_clipboard_ttl_seconds": "45",
                "otp_active_device_only": "false",
            },
        },
    )
    assert otp["ok"] is True
    assert otp["result"]["clipboard_ttl_seconds"] == 45
    assert otp["result"]["active_device_only"] is False
