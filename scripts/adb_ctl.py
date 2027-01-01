#!/usr/bin/env python3
"""Ergonomic developer & AI-test CLI wrapping FaserfConfigReceiver over ADB."""
from __future__ import annotations

import argparse
import json
import sys

try:
    import android_ui_crawler
    from android_ui_crawler_lib import AdbClient
except ImportError:
    from scripts import android_ui_crawler
    from scripts.android_ui_crawler_lib import AdbClient


def _print(ok: bool, data: object) -> int:
    print(json.dumps(data, indent=2, ensure_ascii=False))
    return 0 if ok else 1


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="adb_ctl", description="Control every Cevlon setting, action & test over ADB.")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--package", default="de.fabiseitz.launcher")
    parser.add_argument("--activity", default="de.fabiseitz.launcher/app.flick.tv.MainActivity")
    sub = parser.add_subparsers(dest="cmd", required=True)

    for simple in ("ping", "manifest", "routes", "list-settings", "telemetry"):
        sub.add_parser(simple)
    p_get = sub.add_parser("get")
    p_get.add_argument("key")
    p_set = sub.add_parser("set")
    p_set.add_argument("key")
    p_set.add_argument("value")
    p_rst = sub.add_parser("reset")
    p_rst.add_argument("key")
    p_aj = sub.add_parser("apply-json")
    p_aj.add_argument("json_str")
    p_nav = sub.add_parser("navigate")
    p_nav.add_argument("route")
    p_nav.add_argument("--sub", dest="sub_route", default="")
    p_act = sub.add_parser("action")
    p_act.add_argument("id")
    p_act.add_argument("--args", dest="action_args", default="{}")
    p_st = sub.add_parser("state")
    p_st.add_argument("scope", nargs="?", default="all")
    p_exp = sub.add_parser("export-config")
    p_exp.add_argument("--path", default="/sdcard/cevlon-export.json")
    p_imp = sub.add_parser("import-config")
    p_imp.add_argument("--path", required=True)
    p_imp.add_argument("--mode", default="merge")
    p_cr = sub.add_parser("crawl")
    p_cr.add_argument("extra", nargs=argparse.REMAINDER)

    args = parser.parse_args(argv)
    adb = AdbClient(args.serial, args.package, args.activity)

    match args.cmd:
        case "ping":
            return _print(*adb.broadcast("telemetry_ping"))
        case "telemetry":
            return _print(*adb.broadcast("telemetry_snapshot"))
        case "manifest":
            return _print(*adb.control("manifest"))
        case "routes":
            ok, data = adb.control("manifest")
            return _print(ok, data.get("routes", data) if isinstance(data, dict) else data)
        case "list-settings":
            return _print(*adb.broadcast("list_settings"))
        case "get":
            return _print(*adb.broadcast("get", {"key": args.key}))
        case "set":
            return _print(*adb.broadcast("set", {"key": args.key, "value": args.value}))
        case "reset":
            return _print(*adb.broadcast("reset", {"key": args.key}))
        case "apply-json":
            return _print(*adb.broadcast("apply_json", {"json": args.json_str}))
        case "navigate":
            return _print(*adb.control("navigate", {"route": args.route, "sub": args.sub_route}))
        case "action":
            parsed = json.loads(args.action_args)
            return _print(*adb.control("action", {"id": args.id, "args": parsed}))
        case "state":
            return _print(*adb.control("state", {"scope": args.scope}))
        case "export-config":
            return _print(*adb.broadcast("export_full_config", {"path": args.path}))
        case "import-config":
            return _print(*adb.broadcast("import_full_config", {"path": args.path, "mode": args.mode}))
        case "crawl":
            extra = [a for a in args.extra if a != "--"]
            if args.serial and "--serial" not in extra:
                extra = ["--serial", args.serial, *extra]
            if "--package" not in extra:
                extra = ["--package", args.package, *extra]
            if "--activity" not in extra:
                extra = ["--activity", args.activity, *extra]
            return android_ui_crawler.main(extra)
    return 2


if __name__ == "__main__":
    sys.exit(main())
