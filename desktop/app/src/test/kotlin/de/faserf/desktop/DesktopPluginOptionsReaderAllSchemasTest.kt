// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.state.DesktopPluginRuntimeSupport
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.plugin.InMemoryPluginSecretVault
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginYamlParser
import de.faserf.plugin.StoredPluginConfig
import de.faserf.plugin.optionsReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopPluginOptionsReaderAllSchemasTest {
    @get:Rule
    val tmpDir = TemporaryFolder()

    private fun resolvePluginsDir(): File {
        val candidates = listOf(
            File("plugins"),
            File("../plugins"),
            File("../../plugins"),
        )
        return candidates.firstOrNull { File(it, "repository.json").isFile }
            ?: error("Could not locate plugins/ directory from ${File(".").absolutePath}")
    }

    @Test
    fun all89OfficialPluginsResolveTypedOptionsAndIsolateSecretsOnDesktop() {
        val pluginsDir = resolvePluginsDir()
        val configFiles = pluginsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "config.yaml").isFile }
            ?.sortedBy { it.name }
            .orEmpty()
        assertEquals("Expected all 89 official plugin schemas", 89, configFiles.size)

        val vault = InMemoryPluginSecretVault()
        val store = PluginConfigStore(tmpDir.newFolder("desktop-cfg"), vault)

        for (dir in configFiles) {
            val manifest = PluginYamlParser.parseManifest(
                File(dir, "config.yaml").readText(Charsets.UTF_8),
                defaultSlug = dir.name,
            )
            for (secretKey in manifest.allSecretKeys()) {
                vault.putSecret(manifest.slug, secretKey, "desk-sec-$secretKey")
            }

            val reader = store.optionsReader(manifest)
            val typedJson = reader.toTypedJson(includeSecrets = false)

            for (secretKey in manifest.allSecretKeys()) {
                assertFalse(
                    "Secret '$secretKey' must not leak into JSON options for '${manifest.slug}'",
                    typedJson.has(secretKey),
                )
                assertEquals("desk-sec-$secretKey", reader.secret(secretKey))
            }

            for ((key, spec) in manifest.schema) {
                val value = typedJson.opt(key)
                when (spec.type) {
                    PluginOptionType.BOOL -> assertTrue("${manifest.slug}.$key should be Boolean", value is Boolean)
                    PluginOptionType.INT -> assertTrue("${manifest.slug}.$key should be Int/Number", value is Number && value !is Double)
                    PluginOptionType.FLOAT -> assertTrue("${manifest.slug}.$key should be Number", value is Number)
                    PluginOptionType.LIST -> if (spec.choices.isNotEmpty()) {
                        assertTrue(
                            "${manifest.slug}.$key=$value should be in ${spec.choices}",
                            spec.choices.any { it.equals(value?.toString(), ignoreCase = true) },
                        )
                    }
                    PluginOptionType.URL, PluginOptionType.STR -> assertTrue("${manifest.slug}.$key should be String", value is String)
                    PluginOptionType.PASSWORD -> assertTrue(typedJson.isNull(key))
                }
            }
        }
    }

    @Test
    fun runtimeSupportEvaluatesHealthAndPropagatesCoreOptions() {
        val pluginsDir = resolvePluginsDir()
        val haManifest = PluginYamlParser.parseManifest(
            File(pluginsDir, "homeassistant/config.yaml").readText(Charsets.UTF_8),
            defaultSlug = "homeassistant",
        )
        val omniManifest = PluginYamlParser.parseManifest(
            File(pluginsDir, "omniroute/config.yaml").readText(Charsets.UTF_8),
            defaultSlug = "omniroute",
        )
        val vault = InMemoryPluginSecretVault().apply {
            putSecret("homeassistant", "access_token", "ha-tok")
            putSecret("omniroute", "api_key", "omni-key")
        }

        val missingHaCfg = StoredPluginConfig(
            slug = "homeassistant",
            enabled = true,
            options = emptyMap(),
        )
        assertEquals(
            PluginHealthStatus.DEGRADED,
            DesktopPluginRuntimeSupport.evaluateConfigHealth(haManifest, missingHaCfg, vault).status,
        )

        val goodHaCfg = StoredPluginConfig(
            slug = "homeassistant",
            enabled = true,
            options = mapOf("ha_url" to "https://ha.example.org", "companion_port" to 8765),
        )
        assertEquals(
            PluginHealthStatus.HEALTHY,
            DesktopPluginRuntimeSupport.evaluateConfigHealth(haManifest, goodHaCfg, vault).status,
        )

        val omniCfg = StoredPluginConfig(
            slug = "omniroute",
            enabled = true,
            options = mapOf("base_url" to "https://omni.example.org"),
        )
        var syncedPrefs = DesktopPreferences()
        val syncedSecrets = mutableMapOf<String, String>()
        DesktopPluginRuntimeSupport.propagateCorePluginOptions(
            configs = mapOf("homeassistant" to goodHaCfg, "omniroute" to omniCfg),
            secretVault = vault,
            onSync = { fn -> syncedPrefs = fn(syncedPrefs) },
            onSecretSync = { k, v -> syncedSecrets[k] = v },
        )
        assertEquals("https://ha.example.org", syncedPrefs.haUrl)
        assertEquals(8765, syncedPrefs.companionPort)
        assertEquals("https://omni.example.org", syncedSecrets["omniroute_base_url"])
        assertEquals("omni-key", syncedSecrets["omniroute_api_key"])
    }
}
