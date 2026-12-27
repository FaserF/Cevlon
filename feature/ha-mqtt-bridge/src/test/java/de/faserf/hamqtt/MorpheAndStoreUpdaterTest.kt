// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.CustomSourceType
import de.faserf.updater.DetectionState
import de.faserf.updater.ForgejoReleaseSource
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.MorpheCatalogApp
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.StoreLookupResult
import de.faserf.updater.UpdateRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MorpheAndStoreUpdaterTest {
    private fun sampleCatalogApp(
        name: String = "youtube",
        pkg: String = "app.morphe.android.youtube",
        arch: String = "arm64-v8a",
        version: String = "21.40.1",
        versionCode: Long = 0L,
        sha: String = "a".repeat(64),
        updatedAt: String = "2026-12-27T12:00:00Z",
        sig: String = "patch-v5.2.0",
    ) = MorpheCatalogApp(
        appName = name,
        packageName = pkg,
        source = "morphe",
        arch = arch,
        versionName = version,
        versionCode = versionCode,
        apkName = "$name-$arch-morphe-v$version.apk",
        sizeBytes = 123_456L,
        sha256 = sha,
        updatedAt = updatedAt,
        downloadUrl = "https://portal.example.org/$name.apk",
        buildSignature = sig,
    )

    @Test
    fun morpheBuildPrefsDetectsVersionBumpAndSameVersionPatchRebuild() {
        val newerVer = sampleCatalogApp(version = "21.41.0")
        val (bumpNewer, bumpIsPatch) = MorpheBuildPrefs.evaluateUpdate(
            catalogApp = newerVer,
            installedVersionName = "21.40.1",
            installedVersionCode = 100L,
            installedLastUpdateMs = 1_700_000_000_000L,
        )
        assertTrue(bumpNewer)
        assertFalse(bumpIsPatch)

        val sameVerDiffSha = sampleCatalogApp(version = "21.40.1", sha = "b".repeat(64))
        val (shaNewer, shaIsPatch) = MorpheBuildPrefs.evaluateUpdate(
            catalogApp = sameVerDiffSha,
            installedVersionName = "21.40.1",
            installedVersionCode = 100L,
            installedLastUpdateMs = 1_800_000_000_000L,
            recordedSha256 = "a".repeat(64),
        )
        assertTrue(shaNewer)
        assertTrue(shaIsPatch)

        val sameVerNewerTs = sampleCatalogApp(version = "21.40.1", updatedAt = "2026-12-27T12:00:00Z")
        val olderInstallMs = MorpheBuildPrefs.parseIsoEpochMs("2026-12-26T12:00:00Z")!!
        val (tsNewer, tsIsPatch) = MorpheBuildPrefs.evaluateUpdate(
            catalogApp = sameVerNewerTs,
            installedVersionName = "21.40.1",
            installedVersionCode = 100L,
            installedLastUpdateMs = olderInstallMs,
        )
        assertTrue(tsNewer)
        assertTrue(tsIsPatch)

        val (sameShaNewer, _) = MorpheBuildPrefs.evaluateUpdate(
            catalogApp = sameVerNewerTs,
            installedVersionName = "21.40.1",
            installedVersionCode = 100L,
            installedLastUpdateMs = olderInstallMs,
            recordedSha256 = "a".repeat(64),
        )
        assertFalse("Matching SHA-256 must not re-flag update", sameShaNewer)

        val downgrade = sampleCatalogApp(version = "20.10.0")
        val (downNewer, _) = MorpheBuildPrefs.evaluateUpdate(
            catalogApp = downgrade,
            installedVersionName = "21.40.1",
            installedVersionCode = 100L,
            installedLastUpdateMs = olderInstallMs,
        )
        assertFalse(downNewer)
    }

    @Test
    fun selectBestArchPrefersPrimaryDeviceAbi() {
        val apps = listOf(
            sampleCatalogApp(name = "youtube", arch = "armeabi-v7a"),
            sampleCatalogApp(name = "youtube", arch = "arm64-v8a"),
            sampleCatalogApp(name = "youtube", arch = "x86_64"),
        )
        val picked = FleetUpdateCheckers.selectBestArchPerApp(apps, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals(1, picked.size)
        assertEquals("arm64-v8a", picked.first().arch)
    }

    @Test
    fun findInstalledMorphePackageMatchesAlias() {
        val byPkg = mapOf(
            "app.revanced.android.youtube" to InstalledAppSummary("app.revanced.android.youtube", "YouTube", "21.40.1", 1L),
        )
        val found = FleetUpdateCheckers.findInstalledMorphePackage("youtube", "app.morphe.android.youtube", byPkg)
        assertNotNull(found)
        assertEquals("app.revanced.android.youtube", found!!.packageName)
    }

    @Test
    fun checkStoreSpecDetectsAntigravityApkUpdateWithoutFakeError() = runTest {
        val pm = mockk<PackageManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true) {
            every { packageName } returns "de.fabiseitz.launcher"
            every { packageManager } returns pm
        }
        val configStore = mockk<EcosystemConfigStore> {
            every { current } returns FaserfRuntimeConfig(deviceId = "pixel", deviceName = "Pixel 10 Pro")
        }
        val storeSource = mockk<HybridStoreSource>()
        coEvery {
            storeSource.lookup(
                packageName = "com.google.android.apps.antigravity",
                slugOrUrl = "google-inc/google-antigravity",
                sourceHint = CustomSourceType.APKMIRROR,
                arch = any(),
                hubResolverUrl = any(),
                hubAuthToken = any(),
            )
        } returns StoreLookupResult(
            source = CustomSourceType.APKMIRROR,
            latestVersion = "2026.12.18.1048586977",
            isSplitBundle = true,
            manualFallbackUrl = "https://www.apkmirror.com/apk/google-inc/google-antigravity/release/",
            challengeRequired = true,
            changelog = "Google Antigravity 2026.12.18.1048586977 by Google LLC",
        )
        val checkers = FleetUpdateCheckers(
            context = context,
            configStore = configStore,
            updateRepo = mockk<UpdateRepository>(relaxed = true),
            forgejoSource = mockk<ForgejoReleaseSource>(relaxed = true),
            morpheSource = mockk<MorphePortalSource>(relaxed = true),
            storeSource = storeSource,
            isTvDevice = false,
        )
        val spec = BuiltInUpdateCatalog.byId(BuiltInUpdateCatalog.ID_ANTIGRAVITY)!!
        val installed = mapOf(
            "com.google.android.apps.antigravity" to InstalledAppSummary(
                packageName = "com.google.android.apps.antigravity",
                label = "Google Antigravity",
                versionName = "2026.12.10.1040000000",
                versionCode = 100L,
            ),
        )
        val item = checkers.checkStoreSpec(spec, installed)
        assertEquals(DetectionState.DETECTED, item.detectionState)
        assertTrue("Expected Antigravity update to be flagged", item.hasUpdate)
        assertEquals("2026.12.18.1048586977", item.latestVersion)
        assertEquals("", item.error)
        assertTrue(item.manualFallbackUrl.contains("apkmirror.com"))
    }

    @Test
    fun checkMorpheSurfacesErrorInsteadOfEmptyListWhenCatalogUnreachable() = runTest {
        val pm = mockk<PackageManager>(relaxed = true) {
            every { getPackageInfo("app.morphe.android.youtube", 0) } returns PackageInfo().apply {
                versionName = "21.40.1"
                lastUpdateTime = 1_700_000_000_000L
            }
        }
        val context = mockk<Context>(relaxed = true) {
            every { packageName } returns "de.fabiseitz.launcher"
            every { packageManager } returns pm
        }
        val configStore = mockk<EcosystemConfigStore> {
            every { current } returns FaserfRuntimeConfig(
                deviceId = "pixel",
                deviceName = "Pixel",
                mediaHubUrl = "https://hub.example.org",
            )
        }
        val morpheSource = mockk<MorphePortalSource>()
        coEvery { morpheSource.fetchCatalog("https://hub.example.org", "") } returns Result.failure(IllegalStateException("HTTP 502"))
        val checkers = FleetUpdateCheckers(
            context = context,
            configStore = configStore,
            updateRepo = mockk<UpdateRepository>(relaxed = true),
            forgejoSource = mockk<ForgejoReleaseSource>(relaxed = true),
            morpheSource = morpheSource,
            storeSource = mockk<HybridStoreSource>(relaxed = true),
            isTvDevice = false,
        )
        val byPkg = mapOf(
            "app.morphe.android.youtube" to InstalledAppSummary("app.morphe.android.youtube", "YouTube", "21.40.1", 10L),
        )
        val (items, _) = checkers.checkMorphe(byPkg)
        assertEquals(1, items.size)
        assertTrue(items.first().error.contains("502"))
    }

    @Test
    fun installedAppScannerFiltersOnlySideloadedAndFdroidInstallers() {
        assertTrue(InstalledAppUpdateScanner.isSideloadOrFdroidInstaller(null))
        assertTrue(InstalledAppUpdateScanner.isSideloadOrFdroidInstaller("org.fdroid.fdroid"))
        assertTrue(InstalledAppUpdateScanner.isSideloadOrFdroidInstaller("com.looker.droidify"))
        assertTrue(InstalledAppUpdateScanner.isSideloadOrFdroidInstaller("dev.imranr.obtainium"))
        assertTrue(InstalledAppUpdateScanner.isSideloadOrFdroidInstaller("com.google.android.packageinstaller"))
        assertFalse(InstalledAppUpdateScanner.isSideloadOrFdroidInstaller("com.android.vending"))
    }
}
