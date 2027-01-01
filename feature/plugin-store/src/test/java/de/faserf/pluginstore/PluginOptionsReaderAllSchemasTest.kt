// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.InMemoryPluginSecretVault
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginOptionsReader
import de.faserf.plugin.PluginYamlParser
import de.faserf.plugin.optionsReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginOptionsReaderAllSchemasTest {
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
    fun all89OfficialPluginsProduceSchemaTypedOptionsWithoutLeakingSecrets() {
        val pluginsDir = resolvePluginsDir()
        val configFiles = pluginsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "config.yaml").isFile }
            ?.sortedBy { it.name }
            .orEmpty()
        assertEquals("Expected all 89 official plugin schemas", 89, configFiles.size)

        val vault = InMemoryPluginSecretVault()
        val store = PluginConfigStore(tmpDir.newFolder("cfg"), vault)

        for (dir in configFiles) {
            val yaml = File(dir, "config.yaml").readText(Charsets.UTF_8)
            val manifest = PluginYamlParser.parseManifest(yaml, defaultSlug = dir.name)
            for (secretKey in manifest.allSecretKeys()) {
                vault.putSecret(manifest.slug, secretKey, "secret-${manifest.slug}-$secretKey")
            }

            val reader = store.optionsReader(manifest)
            val typedJson = reader.toTypedJson(includeSecrets = false)

            for (secretKey in manifest.allSecretKeys()) {
                assertFalse(
                    "Secret '$secretKey' must not leak into JSON options for '${manifest.slug}'",
                    typedJson.has(secretKey),
                )
                assertEquals(
                    "secret-${manifest.slug}-$secretKey",
                    reader.secret(secretKey),
                )
            }

            for ((key, spec) in manifest.schema) {
                val value = typedJson.opt(key)
                when (spec.type) {
                    PluginOptionType.BOOL -> assertTrue("${manifest.slug}.$key should be Boolean", value is Boolean)
                    PluginOptionType.INT -> {
                        assertTrue("${manifest.slug}.$key should be Int/Number", value is Number && value !is Double)
                        val v = (value as Number).toInt()
                        spec.min?.toInt()?.let { assertTrue("${manifest.slug}.$key >= $it", v >= it) }
                        spec.max?.toInt()?.let { assertTrue("${manifest.slug}.$key <= $it", v <= it) }
                    }
                    PluginOptionType.FLOAT -> {
                        assertTrue("${manifest.slug}.$key should be Number", value is Number)
                        val v = (value as Number).toDouble()
                        spec.min?.let { assertTrue("${manifest.slug}.$key >= $it", v >= it) }
                        spec.max?.let { assertTrue("${manifest.slug}.$key <= $it", v <= it) }
                    }
                    PluginOptionType.LIST -> {
                        if (spec.choices.isNotEmpty()) {
                            assertTrue(
                                "${manifest.slug}.$key=$value should be in ${spec.choices}",
                                spec.choices.any { it.equals(value?.toString(), ignoreCase = true) },
                            )
                        }
                    }
                    PluginOptionType.URL, PluginOptionType.STR -> {
                        assertTrue("${manifest.slug}.$key should be String", value is String)
                    }
                    PluginOptionType.PASSWORD -> assertTrue("${manifest.slug}.$key should be null when secrets excluded", typedJson.isNull(key))
                }
            }
        }
    }

    @Test
    fun coercesStringsClampsBoundsAndRejectsInvalidUrls() {
        val pluginsDir = resolvePluginsDir()
        val manifest = PluginYamlParser.parseManifest(
            File(pluginsDir, "calendar-sync/config.yaml").readText(Charsets.UTF_8),
            defaultSlug = "calendar-sync",
        )
        val reader = PluginOptionsReader.fromMap(
            options = mapOf(
                "enabled" to "false",
                "ics_url" to "javascript:alert(1)",
                "lookahead_days" to "999",
            ),
            secrets = mapOf("caldav_token" to "tok-123"),
            manifest = manifest,
        )
        assertFalse(reader.bool("enabled"))
        assertNull(reader.urlOrNull("ics_url"))
        assertEquals("", reader.url("ics_url"))
        assertEquals(90, reader.int("lookahead_days"))
        assertEquals("tok-123", reader.secret("caldav_token"))

        val validUrlReader = PluginOptionsReader.fromMap(
            options = mapOf("ics_url" to "https://cal.example.org/feed.ics/"),
            manifest = manifest,
        )
        assertEquals("https://cal.example.org/feed.ics", validUrlReader.urlOrNull("ics_url"))
    }

    @Test
    fun builtinMappingsHonorCanonicalConfigYamlKeysAndLegacyAliases() {
        val base = FaserfRuntimeConfig()
        val aegis = BuiltinPluginConfigMappings.applyToRuntimeConfig(
            slug = BuiltinPluginConfigMappings.SLUG_AEGISBOT,
            options = mapOf("endpoint_url" to "https://aegis.example.org/"),
            secrets = mapOf("api_token" to "aegis-tok"),
            current = base,
        )
        assertEquals("https://aegis.example.org", aegis.aegisBotUrl)
        assertEquals("aegis-tok", aegis.aegisBotToken)

        val omni = BuiltinPluginConfigMappings.applyToRuntimeConfig(
            slug = BuiltinPluginConfigMappings.SLUG_OMNIROUTE,
            options = mapOf("base_url" to "https://omni.example.org/", "default_model" to "auto/coding"),
            secrets = mapOf("api_key" to "omni-key"),
            current = base,
        )
        assertEquals("https://omni.example.org", omni.omniRouteUrl)
        assertEquals("auto/coding", omni.omniRouteModel)
        assertEquals("omni-key", omni.omniRouteApiKey)

        val shield = BuiltinPluginConfigMappings.applyToRuntimeConfig(
            slug = BuiltinPluginConfigMappings.SLUG_SHIELDDNS,
            options = mapOf("api_url" to "https://dns.example.org/"),
            secrets = mapOf("api_token" to "dns-tok"),
            current = base,
        )
        assertEquals("https://dns.example.org", shield.shieldDnsUrl)

        val va = BuiltinPluginConfigMappings.applyToRuntimeConfig(
            slug = BuiltinPluginConfigMappings.SLUG_VIRTUAL_ANDROID,
            options = mapOf("endpoint_url" to "https://va.example.org/"),
            secrets = mapOf("auth_token" to "va-tok"),
            current = base,
        )
        assertEquals("https://va.example.org", va.virtualAndroidUrl)
        assertEquals("va-tok", va.virtualAndroidApiToken)

        val hermesCanonical = BuiltinPluginConfigMappings.applyToRuntimeConfig(
            slug = BuiltinPluginConfigMappings.SLUG_HERMES_AI,
            options = mapOf("hub_url" to "https://hermes.example.org/"),
            secrets = mapOf("api_token" to "hermes-tok"),
            current = base,
        )
        assertEquals("hermes-tok", hermesCanonical.hermesToken)

        val legacyFallback = BuiltinPluginConfigMappings.applyToRuntimeConfig(
            slug = BuiltinPluginConfigMappings.SLUG_HERMES_AI,
            options = mapOf("hub_url" to "https://hermes.example.org/"),
            secrets = mapOf("access_token" to "legacy-tok"),
            current = base,
        )
        assertEquals("legacy-tok", legacyFallback.hermesToken)
    }
}
