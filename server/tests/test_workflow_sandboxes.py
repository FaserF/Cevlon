# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Workflow Engine v2 JS, Python AST, and PowerShell relay sandboxes."""

from __future__ import annotations

import shutil

import pytest
from server.hermes_hub.workflows.sandboxes import (
    run_js_sandbox,
    run_powershell_relay,
    run_python_ast_sandbox,
    validate_python_ast,
)


def test_python_ast_blocks_escapes_and_dangerous_imports() -> None:
    assert validate_python_ast("import math\nresult = math.sqrt(context['n'])") == (True, "")
    ok, err = validate_python_ast("import os\nresult = os.listdir('.')")
    assert not ok and "os" in err

    ok, err = validate_python_ast("x = ().__class__.__mro__")
    assert not ok and "dunder" in err

    ok, err = validate_python_ast("open('/etc/passwd').read()")
    assert not ok and "open" in err

    ok, err = validate_python_ast("eval('1+1')")
    assert not ok and "eval" in err

    ok, err = validate_python_ast("from math import __doc__")
    assert not ok and "dunder" in err

    ok, err = validate_python_ast("import math as __m")
    assert not ok and "dunder" in err


@pytest.mark.asyncio
async def test_python_ast_sandbox_executes_and_times_out() -> None:
    res = await run_python_ast_sandbox(
        "import math\nresult = {'root': math.sqrt(context['v'])}",
        {"v": 16},
        timeout_s=3.0,
    )
    assert res["ok"] is True
    assert res["result"] == {"root": 4.0}

    blocked = await run_python_ast_sandbox("import subprocess\nresult = 1", {})
    assert blocked["ok"] is False
    assert blocked.get("blocked") is True

    slow = await run_python_ast_sandbox("while True:\n    pass", {}, timeout_s=1.0)
    assert slow["ok"] is False


@pytest.mark.asyncio
async def test_js_sandbox_node_vm() -> None:
    if not shutil.which("node"):
        pytest.skip("node binary not installed")
    res = await run_js_sandbox("return { doubled: context.x * 2 };", {"x": 21}, timeout_s=3.0)
    assert res["ok"] is True
    assert res["result"] == {"doubled": 42}

    bad = await run_js_sandbox("const fs = require('fs'); return fs;", {}, timeout_s=3.0)
    assert bad["ok"] is False


@pytest.mark.asyncio
async def test_powershell_relay_gated_by_env(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("SWITCHCRAFT_ALLOW_PS_RELAY", raising=False)
    res = await run_powershell_relay("Get-Date", {})
    assert res["ok"] is False
    assert res.get("status_code") == 503

    monkeypatch.setenv("SWITCHCRAFT_ALLOW_PS_RELAY", "true")
    res2 = await run_powershell_relay("Get-Date", {})
    assert res2["ok"] is False
    assert res2.get("status_code") == 503


@pytest.mark.asyncio
async def test_sandbox_strips_parent_env_secrets(monkeypatch: pytest.MonkeyPatch) -> None:
    from unittest.mock import AsyncMock, patch

    monkeypatch.setenv("SUPER_SECRET_API_TOKEN", "should-not-leak")
    captured_env: dict[str, str] = {}

    class _FakeProc:
        returncode = 0

        async def communicate(self, _raw: bytes) -> tuple[bytes, bytes]:
            return b'{"ok": true, "result": 1}\n', b""

    async def _fake_exec(*_args: object, **kwargs: object) -> _FakeProc:
        env = kwargs.get("env")
        assert isinstance(env, dict)
        captured_env.update(env)
        return _FakeProc()

    with patch("server.hermes_hub.workflows.sandboxes.asyncio.create_subprocess_exec", new=AsyncMock(side_effect=_fake_exec)):
        res = await run_python_ast_sandbox("result = 1", {})
    assert res["ok"] is True
    assert "SUPER_SECRET_API_TOKEN" not in captured_env
