# SPDX-License-Identifier: GPL-3.0-only
"""Sub-router for SwitchCraft script, manifest, and Windows Sandbox generators."""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .core_loader import get_switchcraft_option, load_packaging_core
from .storage import SwitchCraftStore


def register_generator_routes(
    router: APIRouter,
    state: Any,
    store: SwitchCraftStore,
    auth_deps: list[Any],
    gate_fn: Any,
) -> None:
    """Attach `/generate/{ps,psadt,macos,winget-manifest,wsb}` routes."""

    @router.post("/generate/ps", dependencies=auth_deps)
    async def generate_ps(request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_intune_detection_ps1, generate_intune_ps1

        body = await request.json()
        app_name = str(body.get("app_name") or "").strip()
        installer_file = str(body.get("installer_file") or "").strip()
        if not app_name or not installer_file:
            return JSONResponse({"error": "app_name and installer_file are required"}, status_code=400)
        script = generate_intune_ps1(
            app_name=app_name,
            installer_file=installer_file,
            install_args=str(body.get("install_args") or "/qn /norestart"),
            uninstall_args=str(body.get("uninstall_args") or ""),
            publisher=str(body.get("publisher") or "Unknown Publisher"),
            version=str(body.get("version") or "1.0.0"),
            product_code=body.get("product_code"),
        )
        files: dict[str, str] = {"install.ps1": script}
        result: dict[str, Any] = {
            "ok": True,
            "content": script,
            "script": script,
            "filename": "install.ps1",
            "files": files,
        }
        if body.get("include_detection", True):
            det = generate_intune_detection_ps1(
                app_name=app_name,
                min_version=body.get("min_version") or body.get("version"),
                product_code=body.get("product_code"),
                file_path=body.get("detection_file_path"),
            )
            result["detection_script"] = det
            files["detect.ps1"] = det
        store.add_item(
            "history",
            {"kind": "generate_ps", "product_name": app_name, "file_name": installer_file},
            state=state,
            max_items=500,
        )
        return result

    @router.post("/generate/psadt", dependencies=auth_deps)
    async def generate_psadt(request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_psadt_v4_script

        body = await request.json()
        app_name = str(body.get("app_name") or "").strip()
        installer_file = str(body.get("installer_file") or "").strip()
        if not app_name or not installer_file:
            return JSONResponse({"error": "app_name and installer_file are required"}, status_code=400)
        script = generate_psadt_v4_script(
            app_vendor=str(body.get("app_vendor") or body.get("publisher") or "Unknown Vendor"),
            app_name=app_name,
            app_version=str(body.get("app_version") or body.get("version") or "1.0.0"),
            installer_file=installer_file,
            install_args=str(body.get("install_args") or "/qn /norestart"),
            uninstall_args=str(body.get("uninstall_args") or ""),
            app_arch=str(body.get("app_arch") or "x64"),
            app_lang=str(body.get("app_lang") or "EN"),
        )
        fname = "Invoke-AppDeployToolkit.ps1"
        store.add_item(
            "history",
            {"kind": "generate_psadt", "product_name": app_name, "file_name": installer_file},
            state=state,
            max_items=500,
        )
        return {"ok": True, "content": script, "script": script, "filename": fname, "files": {fname: script}}

    @router.post("/generate/macos", dependencies=auth_deps)
    async def generate_macos(request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_macos_install_sh, generate_macos_mobileconfig
        from faserf_packaging.models import MacOsMetadata

        body = await request.json()
        meta = MacOsMetadata(
            file_path=str(body.get("file_path") or body.get("installer_file") or "app.pkg"),
            package_kind=str(body.get("package_kind") or "pkg"),
            bundle_id=body.get("bundle_id"),
            product_name=str(body.get("product_name") or body.get("app_name") or "App"),
            product_version=str(body.get("product_version") or body.get("version") or "1.0.0"),
            min_os_version=body.get("min_os_version"),
            package_ids=list(body.get("package_ids") or []),
        )
        script = generate_macos_install_sh(
            meta,
            install_cmd=body.get("install_cmd"),
            pre_install=str(body.get("pre_install") or ""),
            post_install=str(body.get("post_install") or ""),
        )
        files: dict[str, str] = {"install.sh": script}
        result: dict[str, Any] = {
            "ok": True,
            "content": script,
            "script": script,
            "filename": "install.sh",
            "files": files,
        }
        if body.get("include_mobileconfig"):
            profile = generate_macos_mobileconfig(
                identifier=str(body.get("profile_identifier") or f"{meta.bundle_id or 'com.example.app'}.profile"),
                display_name=str(meta.product_name or "Managed App"),
                payload_type=str(body.get("payload_type") or "com.apple.security.firewall"),
                payload_content=body.get("payload_content"),
                organization=str(body.get("organization") or "Organization"),
                description=str(body.get("description") or "Managed configuration profile"),
            )
            result["mobileconfig"] = profile
            files["profile.mobileconfig"] = profile
            if body.get("only_mobileconfig") or str(body.get("format") or "").lower() == "mobileconfig":
                result["content"] = profile
                result["filename"] = "profile.mobileconfig"
        return result

    @router.post("/generate/winget-manifest", dependencies=auth_deps)
    async def generate_winget_manifest_endpoint(request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_winget_manifests
        from faserf_packaging.models import WingetInstallerEntry

        body = await request.json()
        try:
            installers = [
                WingetInstallerEntry(
                    architecture=str(item["architecture"]),
                    installer_url=str(item["installer_url"]),
                    installer_sha256=str(item["installer_sha256"]),
                    installer_type=str(item["installer_type"]),
                    scope=item.get("scope"),
                    installer_switches=dict(item.get("installer_switches") or {}),
                    product_code=item.get("product_code"),
                )
                for item in (body.get("installers") or [])
            ]
            bundle = generate_winget_manifests(
                package_identifier=str(body.get("package_identifier") or ""),
                package_version=str(body.get("package_version") or ""),
                publisher=str(body.get("publisher") or ""),
                package_name=str(body.get("package_name") or ""),
                short_description=str(body.get("short_description") or ""),
                license_name=str(body.get("license_name") or body.get("license") or ""),
                installers=installers,
                default_locale=str(body.get("default_locale") or "en-US"),
                manifest_version=str(body.get("manifest_version") or "1.6.0"),
                publisher_url=body.get("publisher_url"),
                package_url=body.get("package_url"),
                license_url=body.get("license_url"),
                description=body.get("description"),
                tags=list(body["tags"]) if body.get("tags") else None,
            )
            first_name, first_content = next(iter(bundle.files.items()), ("", ""))
            return {
                "ok": True,
                "content": first_content,
                "filename": first_name,
                "package_identifier": bundle.package_identifier,
                "package_version": bundle.package_version,
                "default_locale": bundle.default_locale,
                "files": bundle.files,
            }
        except (KeyError, ValueError) as exc:
            logging.getLogger("switchcraft.routes_generators").warning("Invalid manifest request: %s", exc)
            return JSONResponse({"ok": False, "error": "invalid_manifest", "message": "Invalid manifest parameters"}, status_code=400)

    @router.post("/generate/wsb", dependencies=auth_deps)
    async def generate_wsb(request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_windows_sandbox_wsb

        body = await request.json()
        folders = body.get("mapped_folders") or []
        if not isinstance(folders, list) or not all(isinstance(f, dict) and f.get("host_folder") for f in folders):
            return JSONResponse(
                {"error": "mapped_folders must be a list of objects containing host_folder"}, status_code=400
            )
        default_ro = bool(get_switchcraft_option("sandbox_default_readonly", state, default=True))
        wsb_xml = generate_windows_sandbox_wsb(
            mapped_folders=folders,
            logon_command=body.get("logon_command"),
            networking=bool(body.get("networking", False)),
            vgpu=bool(body.get("vgpu", True)),
            memory_in_mb=int(body["memory_in_mb"]) if body.get("memory_in_mb") is not None else None,
            default_read_only=bool(body.get("default_read_only", default_ro)),
        )
        return {
            "ok": True,
            "content": wsb_xml,
            "wsb": wsb_xml,
            "filename": "sandbox.wsb",
            "files": {"sandbox.wsb": wsb_xml},
        }
