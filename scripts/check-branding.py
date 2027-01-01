#!/usr/bin/env python3
"""Zero-branding & legacy-brand CI gate for Cevlon.

Fails with exit code 1 if:
- any forbidden upstream brand token appears outside allowlisted notice/license paths; or
- any legacy "Smart Home Launcher" / "SmartHomeLauncher" token appears in user-facing
  source trees outside the narrow migration/compatibility allowlist.
"""

from __future__ import annotations

import argparse
import os
import re
import sys
import tempfile
from pathlib import Path

FORBIDDEN_PATTERN: re.Pattern[str] = re.compile(
    r"(plezy|tasker|tellyscope|revera|spotishit|obeliskbots|caruno-git)",
    re.IGNORECASE,
)

LEGACY_BRAND_PATTERN: re.Pattern[str] = re.compile(
    r"(Smart Home Launcher|SmartHomeLauncher)",
)

LEGACY_SCAN_PREFIXES: tuple[str, ...] = (
    "desktop/app/src/main/",
    "desktop/app/packaging/windows/",
    "app/src/main/res/",
    "web/src/",
    "server/",
)

LEGACY_ALLOWLIST_FILES: frozenset[str] = frozenset(
    {
        "desktop/app/src/main/kotlin/de/faserf/desktop/DesktopCache.kt",
        "desktop/app/src/main/kotlin/de/faserf/desktop/AppWindow.kt",
        "desktop/app/src/main/kotlin/de/faserf/desktop/windows/WindowsAutostart.kt",
        "desktop/app/src/main/kotlin/de/faserf/desktop/ui/SettingsPillars.kt",
        "desktop/app/packaging/windows/build-installer.ps1",
        "desktop/app/packaging/windows/app-image.ps1",
        "desktop/app/packaging/windows/test_windows_packaging.py",
    }
)

EXCLUDED_DIRS: frozenset[str] = frozenset(
    {
        ".faserf-swarm",
        ".git",
        ".gradle",
        ".idea",
        "build",
        "__pycache__",
        "node_modules",
    }
)

ALLOWLIST_PREFIXES: tuple[str, ...] = (
    "app/src/main/assets/licenses/",
    "assets/licenses/",
    "desktop/licenses/",
    "desktop/app/licenses/",
)

THIS_FILE: Path = Path(__file__).resolve()

ALLOWLIST_FILES: frozenset[str] = frozenset(
    {
        "THIRD_PARTY_NOTICES.md",
        "scripts/check-branding.py",
    }
)

BINARY_EXTENSIONS: frozenset[str] = frozenset(
    {
        ".aar",
        ".apk",
        ".aab",
        ".bin",
        ".dll",
        ".exe",
        ".gif",
        ".ico",
        ".jar",
        ".jpeg",
        ".jpg",
        ".keystore",
        ".otf",
        ".png",
        ".so",
        ".ttf",
        ".webp",
        ".zip",
        ".zst",
    }
)


def is_allowlisted(rel_posix: str, full_path: Path | None = None) -> bool:
    if full_path is not None and full_path.resolve() == THIS_FILE:
        return True
    if rel_posix in ALLOWLIST_FILES:
        return True
    if any(rel_posix.startswith(prefix) for prefix in ALLOWLIST_PREFIXES):
        return True
    return "/assets/licenses/" in f"/{rel_posix}"


def is_legacy_checked(rel_posix: str) -> bool:
    if rel_posix in LEGACY_ALLOWLIST_FILES:
        return False
    return any(rel_posix.startswith(prefix) for prefix in LEGACY_SCAN_PREFIXES)


def scan_file(path: Path, rel_posix: str) -> list[str]:
    if path.suffix.lower() in BINARY_EXTENSIONS:
        return []
    try:
        raw = path.read_bytes()
    except OSError:
        return []
    if b"\x00" in raw[:4096]:
        return []
    text = raw.decode("utf-8", errors="replace")
    findings: list[str] = []
    check_legacy = is_legacy_checked(rel_posix)
    for line_no, line in enumerate(text.splitlines(), start=1):
        match = FORBIDDEN_PATTERN.search(line)
        if match is not None:
            findings.append(
                f"{rel_posix}:{line_no}: forbidden token '{match.group(0)}'"
            )
        if check_legacy:
            legacy = LEGACY_BRAND_PATTERN.search(line)
            if legacy is not None:
                findings.append(
                    f"{rel_posix}:{line_no}: legacy brand token '{legacy.group(0)}'"
                )
    return findings


def scan_root(root: Path) -> list[str]:
    findings: list[str] = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if d not in EXCLUDED_DIRS)
        for name in sorted(filenames):
            file_path = Path(dirpath) / name
            rel_posix = file_path.relative_to(root).as_posix()
            if is_allowlisted(rel_posix, file_path):
                continue
            findings.extend(scan_file(file_path, rel_posix))
    return findings


def run_self_test() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        (root / "clean.kt").write_text("class CinemaEngine\n", encoding="utf-8")
        (root / "THIRD_PARTY_NOTICES.md").write_text(
            "plezy tasker tellyscope revera\n", encoding="utf-8"
        )
        lic_dir = root / "app/src/main/assets/licenses"
        lic_dir.mkdir(parents=True)
        (lic_dir / "notice.txt").write_text("Plezy GPL-3.0\n", encoding="utf-8")
        desk_lic = root / "desktop/licenses"
        desk_lic.mkdir(parents=True)
        (desk_lic / "notice.txt").write_text("Plezy desktop\n", encoding="utf-8")
        allow_dir = root / "desktop/app/src/main/kotlin/de/faserf/desktop"
        allow_dir.mkdir(parents=True)
        (allow_dir / "DesktopCache.kt").write_text(
            'const val LEGACY = "SmartHomeLauncher"\n', encoding="utf-8"
        )
        assert scan_root(root) == [], "Expected clean self-test fixture to pass"

        dirty = root / "dirty.kt"
        dirty.write_text('val x = "Revera"\n// tasker\n', encoding="utf-8")
        web_dir = root / "web/src"
        web_dir.mkdir(parents=True)
        (web_dir / "banner.tsx").write_text(
            "<span>Smart Home Launcher</span>\n", encoding="utf-8"
        )
        hits = scan_root(root)
        assert len(hits) == 3, f"Expected 3 hits, got {hits}"
        assert hits[0].startswith("dirty.kt:1:"), hits[0]
        assert hits[1].startswith("dirty.kt:2:"), hits[1]
        assert "legacy brand token" in hits[2], hits[2]
    print("check-branding.py self-test: OK")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify zero forbidden upstream branding and legacy names."
    )
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parent.parent,
        help="Repository root to scan (defaults to parent of scripts/).",
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="Run built-in fixture verification tests.",
    )
    args = parser.parse_args(argv)
    if args.self_test:
        return run_self_test()
    root: Path = args.root.resolve()
    findings = scan_root(root)
    if findings:
        for finding in findings:
            print(finding, file=sys.stderr)
        print(f"check-branding: FAILED ({len(findings)} match(es))", file=sys.stderr)
        return 1
    print(f"check-branding: OK ({root})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
