"""Tests verifying typed runtime option schemas across all 89 official plugins and JS plugins."""

from __future__ import annotations

import json
import re
import shutil
import subprocess
from pathlib import Path

import pytest
import yaml

REPO_ROOT = Path(__file__).resolve().parents[2]
PLUGINS_DIR = REPO_ROOT / "plugins"


def _load_all_manifests() -> list[tuple[str, dict]]:
    manifests = []
    for cfg in sorted(PLUGINS_DIR.glob("*/config.yaml")):
        data = yaml.safe_load(cfg.read_text(encoding="utf-8")) or {}
        manifests.append((cfg.parent.name, data))
    return manifests


def test_all_89_plugins_option_defaults_match_schema_specs() -> None:
    manifests = _load_all_manifests()
    assert len(manifests) == 89
    for slug, data in manifests:
        options = data.get("options") or {}
        schema = data.get("schema") or {}
        assert schema, f"{slug}: schema must not be empty"
        for key, spec in schema.items():
            assert key in options, f"{slug}: schema key '{key}' missing from options"
            val = options[key]
            spec_str = str(spec).strip()
            if spec_str == "bool":
                assert isinstance(val, bool), f"{slug}.{key}: expected bool, got {val!r}"
            elif spec_str.startswith("int"):
                assert isinstance(val, int) and not isinstance(val, bool), f"{slug}.{key}: expected int, got {val!r}"
                m = re.match(r"int\((-?\d+),(-?\d+)\)$", spec_str)
                if m:
                    lo, hi = int(m.group(1)), int(m.group(2))
                    assert lo <= val <= hi, f"{slug}.{key}: default {val} outside [{lo}, {hi}]"
            elif spec_str.startswith("float"):
                assert isinstance(val, (int, float)) and not isinstance(val, bool)
            elif spec_str == "list":
                assert isinstance(val, list), f"{slug}.{key}: expected list, got {val!r}"
            elif spec_str.startswith("list(") and spec_str.endswith(")"):
                choices = [c.strip() for c in spec_str[5:-1].split("|")]
                assert str(val) in choices, f"{slug}.{key}: default {val!r} not in {choices}"
            elif spec_str in ("str", "url", "password"):
                assert isinstance(val, str), f"{slug}.{key}: expected str, got {val!r}"
            else:
                pytest.fail(f"{slug}.{key}: unrecognized schema spec {spec_str!r}")


@pytest.mark.skipif(shutil.which("node") is None, reason="node runtime not available")
def test_js_connector_plugins_respect_typed_options_and_ctx_secrets() -> None:
    script = r"""
const fs = require('fs');
const vm = require('vm');
const path = require('path');

function runPlugin(slug, code) {
  const src = fs.readFileSync(path.join(process.argv[1], slug, 'plugin.js'), 'utf8');
  const captured = { requests: [] };
  const sandbox = {
    console,
    http: {
      fetch(url, initRaw) {
        const init = JSON.parse(initRaw || '{}');
        captured.requests.push({ url, init });
        return { statusCode: 200, body: '{}' };
      },
    },
    storage: { get: () => null, set: () => {} },
  };
  vm.createContext(sandbox);
  vm.runInContext(src + '\n' + code, sandbox);
  return { result: sandbox.__out, captured };
}

const checks = {};

// 1. calendar-sync: disabled via string "false" returns empty cards; ctx.secrets supplies Bearer token
checks.calDisabled = runPlugin('calendar-sync', '__out = onConnectorCards({ options: { enabled: "false", ics_url: "https://cal.example/a.ics" } });').result;
checks.calBadUrl = runPlugin('calendar-sync', '__out = onAction("refresh", {}, { options: { enabled: true, ics_url: "javascript:alert(1)" } });').result;
checks.calAuth = runPlugin('calendar-sync', '__out = onAction("refresh", {}, { options: { enabled: true, ics_url: "https://cal.example/a.ics", lookahead_days: "999" }, secrets: { caldav_token: "sec-cal" } });');

// 2. nextcloud: ctx.secrets supplies app_password; disabled returns []
checks.ncDisabled = runPlugin('nextcloud', '__out = onConnectorCards({ options: { enabled: "false", base_url: "https://nc.example" } });').result;
checks.ncAuth = runPlugin('nextcloud', '__out = onAction("status", {}, { options: { enabled: true, base_url: "https://nc.example/" }, secrets: { app_password: "sec-nc" } });');

// 3. vaultwarden: disabled returns [] and rejects non-http URLs
checks.vwDisabled = runPlugin('vaultwarden', '__out = onConnectorCards({ options: { enabled: false, base_url: "https://vw.example" } });').result;
checks.vwBadUrl = runPlugin('vaultwarden', '__out = onAction("alive", {}, { options: { enabled: true, base_url: "file:///etc/passwd" } });').result;

// 4. wiki-js: ctx.secrets supplies api_key; disabled returns status=disabled
checks.wikiDisabled = runPlugin('wiki-js', '__out = onAction("search", { query: "test" }, { options: { enabled: "0", base_url: "https://wiki.example" } });').result;
checks.wikiAuth = runPlugin('wiki-js', '__out = onAction("search", { query: "test" }, { options: { enabled: true, base_url: "https://wiki.example/" }, secrets: { api_key: "sec-wiki" } });');

console.log(JSON.stringify(checks));
"""
    proc = subprocess.run(
        ["node", "-e", script, str(PLUGINS_DIR)],
        capture_output=True,
        text=True,
        check=True,
    )
    out = json.loads(proc.stdout)
    assert out["calDisabled"] == []
    assert out["calBadUrl"]["status"] == "unconfigured"
    assert out["calAuth"]["captured"]["requests"][0]["init"]["headers"]["Authorization"] == "Bearer sec-cal"
    assert out["ncDisabled"] == []
    assert out["ncAuth"]["captured"]["requests"][1]["init"]["headers"]["Authorization"] == "Bearer sec-nc"
    assert out["vwDisabled"] == []
    assert out["vwBadUrl"]["status"] == "unconfigured"
    assert out["wikiDisabled"]["status"] == "disabled"
    assert out["wikiAuth"]["captured"]["requests"][0]["init"]["headers"]["Authorization"] == "Bearer sec-wiki"
