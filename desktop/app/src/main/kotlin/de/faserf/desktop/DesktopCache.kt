package de.faserf.desktop

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/** OS-appropriate cache and data directories for Cevlon Desktop, with legacy migration fallback. */
object DesktopCache {
    const val VENDOR_FOLDER = "FaserF"
    val APP_FOLDER: String = DesktopProjectIdentity.exeName
    const val LEGACY_APP_FOLDER = "SmartHomeLauncher"

    @Volatile
    var dataDirOverride: Path? = null

    fun cacheDirectory(
        osName: String = System.getProperty("os.name"),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home"),
    ): Path = dataDirOverride?.resolve("cache") ?: when {
        osName.startsWith("Windows") -> {
            val base = env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, "AppData", "Local").toString()
            preferCurrentOrLegacy(
                current = Path.of(base, VENDOR_FOLDER, APP_FOLDER, "cache"),
                legacy = Path.of(base, VENDOR_FOLDER, LEGACY_APP_FOLDER, "cache"),
            )
        }
        osName.lowercase().startsWith("mac") -> preferCurrentOrLegacy(
            current = Path.of(home, "Library", "Caches", "de.faserf.${DesktopProjectIdentity.slug}"),
            legacy = Path.of(home, "Library", "Caches", "de.faserf.smarthomelauncher"),
        )
        else -> {
            val base = env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, ".cache").toString()
            preferCurrentOrLegacy(
                current = Path.of(base, DesktopProjectIdentity.slug),
                legacy = Path.of(base, "smarthomelauncher"),
            )
        }
    }

    fun dataDirectory(
        osName: String = System.getProperty("os.name"),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home"),
    ): Path = dataDirOverride ?: when {
        osName.startsWith("Windows") -> {
            val base = env("APPDATA")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, "AppData", "Roaming").toString()
            preferCurrentOrLegacy(
                current = Path.of(base, VENDOR_FOLDER, APP_FOLDER),
                legacy = Path.of(base, VENDOR_FOLDER, LEGACY_APP_FOLDER),
            )
        }
        osName.lowercase().startsWith("mac") -> preferCurrentOrLegacy(
            current = Path.of(home, "Library", "Application Support", "de.faserf.${DesktopProjectIdentity.slug}"),
            legacy = Path.of(home, "Library", "Application Support", "de.faserf.smarthomelauncher"),
        )
        else -> {
            val base = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, ".local", "share").toString()
            preferCurrentOrLegacy(
                current = Path.of(base, DesktopProjectIdentity.slug),
                legacy = Path.of(base, "smarthomelauncher"),
            )
        }
    }

    internal fun preferCurrentOrLegacy(current: Path, legacy: Path): Path =
        if (!Files.exists(current) && Files.exists(legacy)) legacy else current

    fun artworkCacheDirectory(
        osName: String = System.getProperty("os.name"),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home"),
    ): File = createPrivateDirectories(cacheDirectory(osName, env, home).resolve("artwork"), osName).toFile()

    /** Creates [directory] restricted to the current user on POSIX platforms. */
    fun createPrivateDirectories(
        directory: Path,
        osName: String = System.getProperty("os.name"),
    ): Path {
        Files.createDirectories(directory)
        if (!osName.startsWith("Windows")) {
            try {
                Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
            } catch (_: UnsupportedOperationException) {
                // Non-POSIX filesystem; directory already created.
            } catch (e: IOException) {
                DesktopLog.w("DesktopCache", e) { "Could not tighten permissions on $directory" }
            }
        }
        return directory
    }
}
