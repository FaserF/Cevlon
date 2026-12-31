# SPDX-License-Identifier: GPL-3.0-only
"""Centralized identity, ports, feature flags, and runtime config SSoT.

Renaming the project later requires updating ``app-identity.json`` at the
repository root (or setting ``APP_*`` environment overrides).
"""

from __future__ import annotations

import json
import os
from dataclasses import dataclass
from pathlib import Path
from typing import Any

ROOT_DIR = Path(__file__).resolve().parent.parent
IDENTITY_FILE = ROOT_DIR / "app-identity.json"

_FALLBACK_IDENTITY: dict[str, Any] = {
    "displayName": "Cevlon",
    "shortName": "Cevlon",
    "subtitle": "Unified Smart Home, Media & AI Hub",
    "description": "Unified Super-App Hub for Media, Live Radio, Smart Home, TV Remote, and AI.",
    "slug": "cevlon",
    "serviceId": "cevlon-hub",
    "exeName": "Cevlon",
    "uriScheme": "cevlon",
    "imageRepo": "ghcr.io/faserf/cevlon-hub",
    "repoSlug": "FaserF/cevlon",
    "branch": "main",
    "pagesUrl": "",
    "customDomain": "",
    "packageId": "de.fabiseitz.launcher",
    "mdnsService": "_cevlon-hub._tcp.local.",
    "version": "0.8.9-dev0",
    "defaultHost": "0.0.0.0",
    "defaultPort": 8198,
    "mediaInternalPort": 8199,
    "hermesInternalPort": 8091,
}

FEATURE_FLAG_KEYS: tuple[str, ...] = (
    "HUB_ENABLE_MEDIA",
    "HUB_ENABLE_HERMES",
    "HUB_ENABLE_WEBHOOKS",
    "HUB_ENABLE_CALLS",
    "HUB_ENABLE_FINANCE",
    "HUB_ENABLE_OCR",
    "HUB_ENABLE_SHOP",
    "SWITCHCRAFT_ENABLED",
    "MORPHE_ENABLED",
    "NEXSCORE_ENABLED",
)


def _load_identity(path: Path = IDENTITY_FILE) -> dict[str, Any]:
    data = dict(_FALLBACK_IDENTITY)
    if path.is_file():
        loaded = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(loaded, dict):
            data.update(loaded)
    return data


IDENTITY: dict[str, Any] = _load_identity()


@dataclass(frozen=True)
class AppIdentity:
    display_name: str
    short_name: str
    subtitle: str
    description: str
    slug: str
    service_id: str
    image_repo: str
    repo_slug: str
    package_id: str
    mdns_service: str
    version: str = ""
    repo_url: str = ""
    pages_url: str = ""
    releases_url: str = ""
    changelog_url: str = ""
    exe_name: str = ""
    uri_scheme: str = ""


def _derive_pages_url(repo_slug: str, raw_pages: str, custom_domain: str) -> str:
    dom = custom_domain.strip().removeprefix("https://").removeprefix("http://").strip("/")
    if dom:
        return f"https://{dom}/"
    manual = raw_pages.strip()
    if manual:
        return manual if manual.endswith("/") else f"{manual}/"
    if "/" in repo_slug:
        owner, repo = repo_slug.split("/", 1)
        if repo.lower() == f"{owner.lower()}.github.io":
            return f"https://{owner.lower()}.github.io/"
        return f"https://{owner.lower()}.github.io/{repo}/"
    return ""


def get_app_identity() -> AppIdentity:
    """Return active project identity with optional ``APP_*`` env overrides."""
    repo_slug = os.environ.get("APP_REPO_SLUG") or str(IDENTITY["repoSlug"])
    branch = str(IDENTITY.get("branch") or "main")
    repo_url = (
        os.environ.get("APP_REPO_URL")
        or str(IDENTITY.get("repoUrl") or f"https://github.com/{repo_slug}")
    ).rstrip("/")
    pages_url = os.environ.get("APP_PAGES_URL") or _derive_pages_url(
        repo_slug,
        str(IDENTITY.get("pagesUrl") or ""),
        str(IDENTITY.get("customDomain") or ""),
    )
    slug = os.environ.get("APP_SLUG") or str(IDENTITY["slug"])
    return AppIdentity(
        display_name=os.environ.get("APP_DISPLAY_NAME") or str(IDENTITY["displayName"]),
        short_name=os.environ.get("APP_SHORT_NAME") or str(IDENTITY["shortName"]),
        subtitle=os.environ.get("APP_SUBTITLE") or str(IDENTITY["subtitle"]),
        description=os.environ.get("APP_DESCRIPTION") or str(IDENTITY["description"]),
        slug=slug,
        service_id=os.environ.get("APP_SERVICE_ID") or str(IDENTITY["serviceId"]),
        image_repo=os.environ.get("APP_IMAGE_REPO") or str(IDENTITY["imageRepo"]),
        repo_slug=repo_slug,
        package_id=os.environ.get("APP_PACKAGE_ID") or str(IDENTITY["packageId"]),
        mdns_service=os.environ.get("APP_MDNS_SERVICE") or str(IDENTITY["mdnsService"]),
        version=str(IDENTITY.get("version") or ""),
        repo_url=repo_url,
        pages_url=pages_url,
        releases_url=f"{repo_url}/releases",
        changelog_url=f"{repo_url}/blob/{branch}/CHANGELOG.md",
        exe_name=str(IDENTITY.get("exeName") or IDENTITY.get("shortName") or IDENTITY["displayName"]),
        uri_scheme=str(IDENTITY.get("uriScheme") or slug),
    )


def env_bool(name: str, default: bool) -> bool:
    """Parse boolean environment variable with a safe fallback."""
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def get_feature_flags() -> dict[str, bool]:
    """Return active feature flags (core 4 enabled by default, extras opt-in)."""
    return {
        "media": env_bool("HUB_ENABLE_MEDIA", True),
        "hermes": env_bool("HUB_ENABLE_HERMES", True),
        "webhooks": env_bool("HUB_ENABLE_WEBHOOKS", True),
        "calls": env_bool("HUB_ENABLE_CALLS", True),
        "finance": env_bool("HUB_ENABLE_FINANCE", False),
        "ocr": env_bool("HUB_ENABLE_OCR", False),
        "shop": env_bool("HUB_ENABLE_SHOP", False),
        "switchcraft": env_bool("SWITCHCRAFT_ENABLED", False),
        "morphe": env_bool("MORPHE_ENABLED", False),
        "nexscore": env_bool("NEXSCORE_ENABLED", False),
    }


def get_upstream_hub_url() -> str:
    """Return central upstream hub URL when running in thin-proxy mode."""
    return os.environ.get("HUB_UPSTREAM_URL", "").strip().rstrip("/")


def get_subapp_yaml_config() -> dict[str, Any]:
    """Read optional ``subapps:`` mapping from ``SERVER_CONFIG_PATH`` or bootstrap state."""
    cfg_path_raw = os.environ.get("SERVER_CONFIG_PATH", "").strip()
    if not cfg_path_raw:
        try:
            from server.bootstrap_config import load_server_config_state

            subapps = load_server_config_state().get("subapps")
            return dict(subapps) if isinstance(subapps, dict) else {}
        except (OSError, ValueError, ImportError):
            return {}
    cfg_path = Path(cfg_path_raw)
    if not cfg_path.is_file():
        return {}
    try:
        import yaml  # type: ignore[import-untyped]

        loaded = yaml.safe_load(cfg_path.read_text(encoding="utf-8"))
        if isinstance(loaded, dict) and isinstance(loaded.get("subapps"), dict):
            return dict(loaded["subapps"])
    except (OSError, ValueError, ImportError):
        return {}
    return {}


def get_stream_gateway_url() -> str:
    """Return optional external stream gateway URL (e.g. nginx stream_gateway :8097)."""
    return os.environ.get("STREAM_GATEWAY_URL", "").strip().rstrip("/")


DEFAULT_HOST: str = str(IDENTITY["defaultHost"])
DEFAULT_PORT: int = int(IDENTITY["defaultPort"])
DEFAULT_MEDIA_INTERNAL_PORT: int = int(IDENTITY["mediaInternalPort"])
DEFAULT_HERMES_INTERNAL_PORT: int = int(IDENTITY["hermesInternalPort"])

APP_DISPLAY_NAME: str = get_app_identity().display_name
APP_SHORT_NAME: str = get_app_identity().short_name
APP_SLUG: str = get_app_identity().slug
APP_SERVICE_ID: str = get_app_identity().service_id
APP_IMAGE_REPO: str = get_app_identity().image_repo
APP_REPO_SLUG: str = get_app_identity().repo_slug
