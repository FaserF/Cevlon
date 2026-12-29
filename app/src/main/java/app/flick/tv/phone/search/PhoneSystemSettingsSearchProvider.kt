// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone.search

import android.content.Context
import android.content.Intent
import android.provider.Settings
import de.faserf.search.CusmSearchScorer
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider

/**
 * Granular Android System Settings deep-links (Pixel Launcher style) with DE/EN keywords.
 */
class PhoneSystemSettingsSearchProvider(
    private val context: Context,
    private val german: Boolean = true,
) : UniversalSearchProvider {
    override val id: String = "phone_system_settings"
    override val scope: SearchScope = SearchScope.SETTINGS
    override val isAsync: Boolean = false

    private data class SettingEntry(
        val id: String,
        val action: String,
        val titleDe: String,
        val titleEn: String,
        val keywords: String,
        val iconKey: String = "settings",
    )

    private val entries = listOf(
        SettingEntry("wifi", Settings.ACTION_WIFI_SETTINGS, "WLAN-Einstellungen", "Wi-Fi settings", "wifi wlan network internet netzwerk", "wifi"),
        SettingEntry("bt", Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth-Einstellungen", "Bluetooth settings", "bluetooth kopfhörer headphones pair", "bluetooth"),
        SettingEntry("display", Settings.ACTION_DISPLAY_SETTINGS, "Display & Helligkeit", "Display & brightness", "display screen helligkeit brightness dark theme dunkelmodus", "settings"),
        SettingEntry("sound", Settings.ACTION_SOUND_SETTINGS, "Ton & Vibration", "Sound & vibration", "sound audio ton volume lautstärke vibration", "volume"),
        SettingEntry("battery", Settings.ACTION_BATTERY_SAVER_SETTINGS, "Akku & Energiesparmodus", "Battery & saver", "battery akku energie strom saver sparmodus", "settings"),
        SettingEntry("storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "Speicherplatz", "Storage", "storage speicher disk platz", "settings"),
        SettingEntry("notifications", Settings.ACTION_APP_NOTIFICATION_SETTINGS, "Benachrichtigungen", "Notifications", "notifications benachrichtigungen push alert", "settings"),
        SettingEntry("apps", Settings.ACTION_APPLICATION_SETTINGS, "Apps verwalten", "Manage apps", "apps anwendungen uninstall deinstallieren", "apps"),
        SettingEntry("location", Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Standort & GPS", "Location & GPS", "location standort gps", "map"),
        SettingEntry("privacy", Settings.ACTION_PRIVACY_SETTINGS, "Datenschutz", "Privacy", "privacy datenschutz permissions berechtigungen", "lock"),
        SettingEntry("security", Settings.ACTION_SECURITY_SETTINGS, "Sicherheit & Sperrbildschirm", "Security & lock", "security sicherheit pin fingerprint biometrie", "lock"),
        SettingEntry("accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS, "Bedienungshilfen", "Accessibility", "accessibility bedienungshilfen font schriftgröße", "settings"),
        SettingEntry("locale", Settings.ACTION_LOCALE_SETTINGS, "Sprache & Region", "Language & region", "language sprache locale region", "translate"),
        SettingEntry("vpn", Settings.ACTION_VPN_SETTINGS, "VPN-Einstellungen", "VPN settings", "vpn tailscale wireguard tunnel", "wifi"),
        SettingEntry("airplane", Settings.ACTION_AIRPLANE_MODE_SETTINGS, "Flugmodus & Mobilfunk", "Airplane & mobile", "airplane flugmodus hotspot tethering mobile", "wifi"),
        SettingEntry("developer", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "Entwickleroptionen", "Developer options", "developer entwickler adb usb debugging", "settings"),
    )

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim()
        if (q.length < 3 && !query.isExplicitCommand) return emptyList()
        return entries.mapNotNull { entry ->
            val title = if (german) entry.titleDe else entry.titleEn
            val score = if (q.isEmpty()) 50.0 else CusmSearchScorer.scoreNormalized(q, title, entry.keywords)
            if (score <= 0.0) return@mapNotNull null
            UniversalSearchItem(
                id = "os_set:${entry.id}",
                kind = SearchResultKind.SYSTEM_SETTING,
                scope = SearchScope.SETTINGS,
                title = title,
                subtitle = if (german) "Android-Einstellungen" else "Android Settings",
                badge = "OS",
                iconKey = entry.iconKey,
                baseScore = score * 0.88,
                onPrimaryAction = {
                    runCatching {
                        val intent = Intent(entry.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (entry.action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                            intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        context.startActivity(intent)
                    }
                },
            )
        }.sortedByDescending { it.baseScore }.take(6)
    }
}
