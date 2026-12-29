#!/usr/bin/env python3
"""Single-source-of-truth asset generator and drift verifier for Cevlon.

Canonical sources:
- assets/logo.png
- shared/tv-ui/src/commonMain/resources/wallpapers/cevlon_tv_default.webp

Usage:
  python3 scripts/sync_assets.py --check
  python3 scripts/sync_assets.py --generate
"""

from __future__ import annotations

import hashlib
import shutil
import sys
from pathlib import Path

from PIL import Image

REPO_ROOT = Path(__file__).resolve().parent.parent
LOGO_SRC = REPO_ROOT / "assets" / "logo.png"
CEVLON_TV_WALLPAPER_SRC = (
    REPO_ROOT
    / "shared"
    / "tv-ui"
    / "src"
    / "commonMain"
    / "resources"
    / "wallpapers"
    / "cevlon_tv_default.webp"
)
DREAM_BACKDROP_DST = (
    REPO_ROOT
    / "feature"
    / "hermes-jarvis"
    / "src"
    / "main"
    / "res"
    / "drawable-nodpi"
    / "dream_default_backdrop.webp"
)

# (relative destination path, square pixel size)
LOGO_EXACT_COPIES: tuple[str, ...] = (
    "docs/assets/logo.png",
    "web/public/pwa-512.png",
    "desktop/app/icons/icon-512.png",
)

LOGO_RESIZED: tuple[tuple[str, int], ...] = (
    ("web/public/pwa-192.png", 192),
    ("web/public/favicon.png", 64),
    ("desktop/app/icons/icon-64.png", 64),
    ("desktop/app/icons/icon-48.png", 48),
    ("app/src/main/res/mipmap-xxxhdpi/ic_launcher.png", 192),
    ("app/src/main/res/mipmap-mdpi/ic_launcher.png", 48),
)

SCREENSHOT_DIRS: tuple[str, ...] = (
    "docs/screenshots",
    "docs/assets/screenshots",
)


def _sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def _resize_logo(src: Path, dst: Path, size: int) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    with Image.open(src) as img:
        rgba = img.convert("RGBA")
        resized = rgba.resize((size, size), Image.Resampling.LANCZOS)
        resized.save(dst, "PNG", optimize=True)


def generate() -> int:
    if not LOGO_SRC.is_file():
        print(f"ERROR: missing canonical logo: {LOGO_SRC}", file=sys.stderr)
        return 1
    if not CEVLON_TV_WALLPAPER_SRC.is_file():
        print(f"ERROR: missing canonical wallpaper: {CEVLON_TV_WALLPAPER_SRC}", file=sys.stderr)
        return 1

    # Normalize 512px master copy from canonical logo, then fan out identical copies.
    first_512 = REPO_ROOT / LOGO_EXACT_COPIES[0]
    _resize_logo(LOGO_SRC, first_512, 512)
    for rel in LOGO_EXACT_COPIES[1:]:
        dst = REPO_ROOT / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(first_512, dst)

    for rel, size in LOGO_RESIZED:
        _resize_logo(LOGO_SRC, REPO_ROOT / rel, size)

    DREAM_BACKDROP_DST.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(CEVLON_TV_WALLPAPER_SRC, DREAM_BACKDROP_DST)
    print("sync_assets.py --generate: OK")
    return 0


def check() -> int:
    errors: list[str] = []
    if not LOGO_SRC.is_file():
        errors.append(f"Missing canonical logo: {LOGO_SRC.relative_to(REPO_ROOT)}")
    if not CEVLON_TV_WALLPAPER_SRC.is_file():
        errors.append(
            f"Missing canonical wallpaper: {CEVLON_TV_WALLPAPER_SRC.relative_to(REPO_ROOT)}"
        )

    # 1. Verify all 512px logo copies match each other.
    hashes_512: dict[str, str] = {}
    for rel in LOGO_EXACT_COPIES:
        p = REPO_ROOT / rel
        if not p.is_file():
            errors.append(f"Missing derived logo copy: {rel}")
            continue
        hashes_512[rel] = _sha256(p)
        with Image.open(p) as img:
            if img.size != (512, 512):
                errors.append(f"{rel}: expected 512x512, got {img.size[0]}x{img.size[1]}")
    if len(set(hashes_512.values())) > 1:
        errors.append(f"512px logo copies diverged: {sorted(hashes_512)}")

    # 2. Verify resized logo outputs exist with expected dimensions.
    for rel, size in LOGO_RESIZED:
        p = REPO_ROOT / rel
        if not p.is_file():
            errors.append(f"Missing resized logo: {rel}")
            continue
        with Image.open(p) as img:
            if img.size != (size, size):
                errors.append(
                    f"{rel}: expected {size}x{size}, got {img.size[0]}x{img.size[1]}"
                )

    # 3. Verify dream backdrop matches canonical wallpaper.
    if DREAM_BACKDROP_DST.is_file() and CEVLON_TV_WALLPAPER_SRC.is_file():
        if _sha256(DREAM_BACKDROP_DST) != _sha256(CEVLON_TV_WALLPAPER_SRC):
            errors.append(
                f"{DREAM_BACKDROP_DST.relative_to(REPO_ROOT)} drifted from "
                f"{CEVLON_TV_WALLPAPER_SRC.relative_to(REPO_ROOT)}"
            )
    elif not DREAM_BACKDROP_DST.is_file():
        errors.append(f"Missing {DREAM_BACKDROP_DST.relative_to(REPO_ROOT)}")

    # 4. Verify no legacy PNG screenshots remain (all converted to WebP).
    for rel_dir in SCREENSHOT_DIRS:
        d = REPO_ROOT / rel_dir
        if d.is_dir():
            for png in sorted(d.glob("*.png")):
                errors.append(f"Unconverted PNG screenshot: {png.relative_to(REPO_ROOT)}")

    if errors:
        for err in errors:
            print(f"sync_assets.py: FAIL: {err}", file=sys.stderr)
        return 1
    print("sync_assets.py --check: OK (logo copies, dimensions, backdrop, WebP screenshots)")
    return 0


def main(argv: list[str]) -> int:
    if "--generate" in argv:
        return generate()
    return check()


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
