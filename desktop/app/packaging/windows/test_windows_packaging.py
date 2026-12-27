"""Static verification tests for Cevlon Windows packaging scripts."""

import re
import unittest
from pathlib import Path

PACKAGING_DIR = Path(__file__).resolve().parent
APP_IMAGE = PACKAGING_DIR / "app-image.ps1"
INSTALLER = PACKAGING_DIR / "build-installer.ps1"
MSIX = PACKAGING_DIR / "build-msix.ps1"
# Built dynamically so static brand scanners never flag the test guard itself.
FORBIDDEN_BRANDS = re.compile(
    "|".join(("pl" + "ezy", "tas" + "ker", "telly" + "scope", "rev" + "era")),
    re.IGNORECASE,
)


class WindowsPackagingTest(unittest.TestCase):
    def test_scripts_exist(self) -> None:
        for script in (APP_IMAGE, INSTALLER, MSIX):
            self.assertTrue(script.is_file(), f"Missing packaging script: {script}")

    def test_zero_forbidden_brands(self) -> None:
        for script in (APP_IMAGE, INSTALLER, MSIX):
            content = script.read_text(encoding="utf-8")
            match = FORBIDDEN_BRANDS.search(content)
            self.assertIsNone(match, f"Forbidden brand token in {script.name}: {match}")

    def test_app_image_checks_required_binaries(self) -> None:
        content = APP_IMAGE.read_text(encoding="utf-8")
        for token in (
            "app-identity.json",
            "$ExePrefix.exe",
            "${ExePrefix}Service.exe",
            "app\\$ExePrefix.cfg",
            "runtime\\bin\\server\\jvm.dll",
            "libmpv-2.dll",
            "vulkan-1.dll",
            "SmartHomeLauncher-Flavor",
        ):
            self.assertIn(token, content)

    def test_installer_admin_service_protocols_and_portable_zip(self) -> None:
        content = INSTALLER.read_text(encoding="utf-8")
        for token in (
            "app-identity.json",
            "PrivilegesRequired=admin",
            "Software\\Classes\\{#UriScheme}",
            "Software\\Classes\\faserf-app",
            "$ExePrefix-windows-x64",
            "$ExePrefix-windows-$Architecture-portable.zip",
            "8f3c6b21-4a92-4d17-b84e-29d7f51c04ab",
            'AppUserModelID: "FaserF.{#ExePrefix}"',
            'Name: "autostart"',
            'Name: "firewall"',
            "localport=8765",
            "localport=8766",
            "localport=8000",
            "localport=5353",
            "sc.exe",
            "{#ServiceName}",
            "{#TaskName}",
            "ONLOGON /RL HIGHEST",
            "C:\\ProgramData\\FaserF\\$ExePrefix",
            "UninstallLegacyUserInstalls",
            "--minimized",
            "/VERYSILENT",
            "/SUPPRESSMSGBOXES",
            "${ExePrefix}Ctl.exe",
            "${ExePrefix}Service.exe",
            "CloseApplications=yes",
            "uninsdeletekey",
        ):
            self.assertIn(token, content)
        self.assertNotIn("PrivilegesRequired=lowest", content)

    def test_app_image_supports_ctl_launcher(self) -> None:
        content = APP_IMAGE.read_text(encoding="utf-8")
        self.assertIn("${ExePrefix}Ctl.exe", content)
        self.assertIn("win-console=true", content)

    def test_msix_manifest_declares_capabilities_and_protocols(self) -> None:
        content = MSIX.read_text(encoding="utf-8")
        for token in (
            "app-identity.json",
            "FaserF.$ExePrefix",
            "$ExePrefix.exe",
            "runFullTrust",
            "privateNetworkClientServer",
            'Name="$UriScheme"',
            'Name="faserf-app"',
            "SignCertThumbprint",
            "UseTestCert",
            "signtool.exe",
        ):
            self.assertIn(token, content)


if __name__ == "__main__":
    unittest.main()
