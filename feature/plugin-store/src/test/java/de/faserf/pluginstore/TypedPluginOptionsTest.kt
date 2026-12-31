// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginYamlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TypedPluginOptionsTest {

    @Test
    fun `coerces bool int range url choice and list values`() {
        val manifest = PluginManifest(
            slug = "sample",
            name = "Sample",
            version = "1.0.0",
            options = mapOf(
                "enabled" to true,
                "port" to 8765,
                "base_url" to "https://example.com/",
                "mode" to "libmpv",
                "tags" to emptyList<String>(),
            ),
            schema = mapOf(
                "enabled" to PluginOptionSpec("enabled", PluginOptionType.BOOL, defaultValue = true),
                "port" to PluginOptionSpec("port", PluginOptionType.INT, min = 1024.0, max = 65535.0, defaultValue = 8765),
                "base_url" to PluginOptionSpec("base_url", PluginOptionType.URL, defaultValue = ""),
                "mode" to PluginOptionSpec("mode", PluginOptionType.LIST, choices = listOf("libmpv", "external"), defaultValue = "libmpv"),
                "tags" to PluginOptionSpec("tags", PluginOptionType.LIST, defaultValue = emptyList<String>()),
            ),
        )

        val typed = TypedPluginOptions.fromMap(
            manifest,
            mapOf(
                "enabled" to "false",
                "port" to "99999",
                "base_url" to " https://hub.example.org/// ",
                "mode" to "invalid",
                "tags" to "a, b , c",
            ),
        )

        assertFalse(typed.bool("enabled", default = true))
        assertEquals(65535, typed.int("port"))
        assertEquals("https://hub.example.org", typed.url("base_url"))
        assertEquals("libmpv", typed.choice("mode", default = "libmpv"))
        assertEquals(listOf("a", "b", "c"), typed.stringList("tags"))

        val map = typed.toTypedMap()
        assertEquals(false, map["enabled"])
        assertEquals(65535, map["port"])
        assertEquals("https://hub.example.org", map["base_url"])
        assertEquals("libmpv", map["mode"])
        assertEquals(listOf("a", "b", "c"), map["tags"])
    }

    @Test
    fun `parses and types all 89 official plugin config yaml schemas`() {
        val pluginsDir = listOf(File("plugins"), File("../plugins"), File("../../plugins"))
            .firstOrNull { it.isDirectory && File(it, "repository.json").isFile }
        requireNotNull(pluginsDir) { "Could not locate plugins/ directory" }

        val configs = pluginsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "config.yaml").isFile }
            ?.sortedBy { it.name }
            .orEmpty()

        assertEquals("Expected 89 official plugin config.yaml files", 89, configs.size)

        configs.forEach { dir ->
            val yaml = File(dir, "config.yaml").readText(Charsets.UTF_8)
            val manifest = PluginYamlParser.parseManifest(yaml, defaultSlug = dir.name)
            assertEquals(
                "options/schema key mismatch for plugin '${dir.name}'",
                manifest.options.keys,
                manifest.schema.keys,
            )
            val typed = TypedPluginOptions.fromMap(manifest, manifest.options).toTypedMap()
            manifest.options.keys.forEach { key ->
                assertTrue("Missing typed option '$key' for plugin '${dir.name}'", typed.containsKey(key))
            }
        }
    }
}
