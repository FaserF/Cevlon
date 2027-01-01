#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Provision a Cevlon Android device over ADB via AdbProvisioningProvider."""

from __future__ import annotations

import argparse
import re
import secrets
import shutil
import subprocess
import sys
from pathlib import Path

DEFAULT_ADB_FALLBACK = "/host/opt/android-sdk/platform-tools/adb"
PACKAGE_PREFIXES = ("app.flick.tv", "de.faserf.cevlon")
_SENSITIVE_KEY_RE = re.compile(r"(token|api[_-]?key|password|secret)=\S+", re.IGNORECASE)


def resolve_adb(explicit: str | None) -> str:
    if explicit:
        return explicit
    found = shutil.which("adb")
    if found:
        return found
    if Path(DEFAULT_ADB_FALLBACK).is_file():
        return DEFAULT_ADB_FALLBACK
    raise RuntimeError("adb binary not found; pass --adb explicitly")


def run_adb(adb: str, serial: str, args: list[str], *, check: bool = True) -> subprocess.CompletedProcess[str]:
    cmd = [adb, "-s", serial, *args]
    return subprocess.run(cmd, check=check, text=True, capture_output=True, encoding="utf-8", errors="replace")


def redact_output(text: str) -> str:
    return _SENSITIVE_KEY_RE.sub(r"\1=[REDACTED]", text)


def detect_package(adb: str, serial: str, explicit: str | None) -> str:
    if explicit:
        return explicit.strip()
    res = run_adb(adb, serial, ["shell", "pm", "list", "packages"], check=True)
    candidates: list[str] = []
    for line in res.stdout.splitlines():
        if not line.startswith("package:"):
            continue
        pkg = line.removeprefix("package:").strip()
        if any(pkg == p or pkg.startswith(f"{p}.") for p in PACKAGE_PREFIXES):
            candidates.append(pkg)
    if not candidates:
        raise RuntimeError("No Cevlon package detected on device; pass --package explicitly")
    for pref in ("app.flick.tv", "de.faserf.cevlon", "app.flick.tv.debug"):
        if pref in candidates:
            return pref
    return min(candidates)


def call_provider(
    adb: str,
    serial: str,
    package: str,
    method: str,
    extras: list[tuple[str, str]] | None = None,
) -> int:
    uri = f"content://{package}.provision"
    cmd = ["shell", "content", "call", "--uri", uri, "--method", method]
    for key, val in extras or []:
        cmd.extend(["--extra", f"{key}:s:{val}"])
    res = run_adb(adb, serial, cmd, check=False)
    if res.stdout:
        print(redact_output(res.stdout.strip()))
    if res.stderr:
        print(redact_output(res.stderr.strip()), file=sys.stderr)
    if res.returncode != 0:
        return res.returncode
    if "ok=false" in res.stdout.lower():
        return 1
    return 0


def cmd_claim(args: argparse.Namespace, adb: str, package: str) -> int:
    if not args.hub_url or not args.code:
        print("--hub-url and --code are required for --mode claim", file=sys.stderr)
        return 2
    extras = [("hub_url", args.hub_url.strip().rstrip("/")), ("code", args.code.strip())]
    if args.device_name:
        extras.append(("device_name", args.device_name.strip()))
    return call_provider(adb, args.serial, package, "claim_hub", extras)


def cmd_file(args: argparse.Namespace, adb: str, package: str) -> int:
    if not args.file:
        print("--file is required for --mode file", file=sys.stderr)
        return 2
    local_path = Path(args.file)
    if not local_path.is_file():
        print(f"File not found: {local_path}", file=sys.stderr)
        return 2
    remote_path = f"/data/local/tmp/cevlon_prov_{secrets.token_hex(8)}.json"
    push_res = run_adb(adb, args.serial, ["push", str(local_path), remote_path], check=False)
    if push_res.returncode != 0:
        print(redact_output(push_res.stderr.strip() or push_res.stdout.strip()), file=sys.stderr)
        return push_res.returncode
    try:
        return call_provider(adb, args.serial, package, "apply_file", [("path", remote_path)])
    finally:
        run_adb(adb, args.serial, ["shell", "rm", "-f", remote_path], check=False)


def main() -> int:
    parser = argparse.ArgumentParser(description="Provision Cevlon Android devices via ADB")
    parser.add_argument("--adb", default=None, help="Path to adb binary")
    parser.add_argument("--serial", required=True, help="ADB device serial (e.g. host:5555)")
    parser.add_argument("--package", default=None, help="Target Android package name")
    parser.add_argument("--mode", choices=("claim", "file", "status"), required=True)
    parser.add_argument("--hub-url", default=None, help="Hub base URL for claim mode")
    parser.add_argument("--code", default=None, help="Single-use claim code for claim mode")
    parser.add_argument("--device-name", default=None, help="Optional device name override")
    parser.add_argument("--file", default=None, help="Local JSON provisioning file for file mode")
    args = parser.parse_args()

    try:
        adb = resolve_adb(args.adb)
        package = detect_package(adb, args.serial, args.package)
    except RuntimeError as exc:
        print(str(exc), file=sys.stderr)
        return 2

    if args.mode == "status":
        return call_provider(adb, args.serial, package, "status")
    if args.mode == "claim":
        return cmd_claim(args, adb, package)
    return cmd_file(args, adb, package)


if __name__ == "__main__":
    raise SystemExit(main())
