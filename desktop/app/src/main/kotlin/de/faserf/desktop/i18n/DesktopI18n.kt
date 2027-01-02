// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.w3c.dom.Element
import java.io.InputStream
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lightweight Android-compatible `strings.xml` loader for Compose Desktop.
 *
 * Resolution rules match Android's `FaserfLocaleManager`:
 * - `"en"` -> [Locale.ENGLISH]
 * - `"de"` -> [Locale.GERMAN]
 * - `"system"` (default) -> [Locale.GERMAN] on German OS locales, otherwise [Locale.ENGLISH]
 */
object DesktopI18n {
    const val MODE_SYSTEM = "system"
    const val MODE_EN = "en"
    const val MODE_DE = "de"

    private const val EN_PATH = "i18n/values/strings.xml"
    private const val DE_PATH = "i18n/values-de/strings.xml"
    private const val EN_EXT_PATH = "i18n/values/strings_ext.xml"
    private const val DE_EXT_PATH = "i18n/values-de/strings_ext.xml"
    private const val EN_PLUGINS_PATH = "i18n/values/strings_plugins.xml"
    private const val DE_PLUGINS_PATH = "i18n/values-de/strings_plugins.xml"
    private const val EN_UI_PATH = "i18n/values/strings_ui.xml"
    private const val DE_UI_PATH = "i18n/values-de/strings_ui.xml"
    private const val EN_NEXSCORE_PATH = "i18n/values/strings_nexscore.xml"
    private const val DE_NEXSCORE_PATH = "i18n/values-de/strings_nexscore.xml"

    fun normalizeMode(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        MODE_EN -> MODE_EN
        MODE_DE -> MODE_DE
        else -> MODE_SYSTEM
    }

    private val _systemLocale = MutableStateFlow(Locale.getDefault(Locale.Category.DISPLAY))
    val systemLocale: StateFlow<Locale> = _systemLocale.asStateFlow()

    fun refreshSystemLocale(locale: Locale = Locale.getDefault(Locale.Category.DISPLAY)) {
        _systemLocale.value = locale
    }

    fun resolveLocale(mode: String?, systemLocale: Locale = _systemLocale.value): Locale =
        when (normalizeMode(mode)) {
            MODE_EN -> Locale.ENGLISH
            MODE_DE -> Locale.GERMAN
            else -> if (systemLocale.language.equals("de", ignoreCase = true)) {
                Locale.GERMAN
            } else {
                Locale.ENGLISH
            }
        }

    internal fun parseXml(stream: InputStream): Map<String, String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = factory.newDocumentBuilder().parse(stream)
        val nodes = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>(nodes.length)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name").trim()
            if (name.isEmpty()) continue
            out[name] = unescapeAndroidXml(el.textContent.orEmpty())
        }
        return out
    }

    internal fun unescapeAndroidXml(raw: String): String {
        val trimmed = if (raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"')) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }
        return trimmed
            .replace("\\'", "'")
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
            .replace("\\\\", "\\")
    }

    private fun loadResource(path: String): Map<String, String> {
        val cl = DesktopI18n::class.java.classLoader
        val stream = cl.getResourceAsStream(path) ?: return emptyMap()
        return stream.use(::parseXml)
    }

    val enStrings: Map<String, String> by lazy {
        loadResource(EN_PATH) +
            loadResource(EN_EXT_PATH) +
            loadResource(EN_PLUGINS_PATH) +
            loadResource(EN_UI_PATH) +
            loadResource(EN_NEXSCORE_PATH)
    }
    val deStrings: Map<String, String> by lazy {
        loadResource(DE_PATH) +
            loadResource(DE_EXT_PATH) +
            loadResource(DE_PLUGINS_PATH) +
            loadResource(DE_UI_PATH) +
            loadResource(DE_NEXSCORE_PATH)
    }

    fun bundleFor(mode: String?, systemLocale: Locale = _systemLocale.value): DesktopStringBundle {
        val locale = resolveLocale(mode, systemLocale)
        val active = if (locale.language == "de") deStrings else enStrings
        return DesktopStringBundle(locale = locale, active = active, fallback = enStrings)
    }
}

class DesktopStringBundle(
    val locale: Locale,
    private val active: Map<String, String>,
    private val fallback: Map<String, String>,
) {
    fun get(key: String, vararg args: Any): String {
        val template = active[key] ?: fallback[key] ?: return key
        if (args.isEmpty()) return template
        return runCatching { String.format(locale, template, *args) }.getOrDefault(template)
    }
}

val LocalDesktopLocale = staticCompositionLocalOf<Locale> {
    DesktopI18n.systemLocale.value
}

val LocalDesktopI18n = staticCompositionLocalOf<DesktopStringBundle> {
    DesktopI18n.bundleFor(DesktopI18n.MODE_SYSTEM, DesktopI18n.systemLocale.value)
}

@Composable
fun tr(key: String, vararg args: Any): String = LocalDesktopI18n.current.get(key, *args)
