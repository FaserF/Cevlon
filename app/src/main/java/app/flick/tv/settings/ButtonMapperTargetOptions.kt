// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import android.content.Intent
import de.faserf.hamqtt.ButtonAction
import de.faserf.hamqtt.ButtonActionKind
import de.faserf.hamqtt.ButtonRule
import de.faserf.settingsui.SettingsChoiceOption

private val VIRTUAL_TARGETS = listOf(
    "virtual:cinema" to "Cevlon Cinema",
    "virtual:video" to "Cevlon Video",
    "virtual:music" to "Cevlon Music",
    "virtual:hermes" to "Hermes AI",
    "virtual:settings" to "Cevlon Settings",
)

private val PREFERRED_TV_PACKAGES = listOf(
    "com.netflix.ninja.clone",
    "com.amazon.amazonvideo.livingroom.mod",
    "org.smarttube.stable",
    "org.jellyfin.androidtv",
    "com.edde746.plezy",
    "com.disney.disneyplus",
)

private val SYSTEM_ACTIONS = listOf(
    "home" to "System: Home",
    "back" to "System: Back",
    "recents" to "System: Recents",
    "notifications" to "System: Notifications",
    "quick_settings" to "System: Quick Settings",
    "power_dialog" to "System: Power Dialog",
)

internal fun buildButtonMapperTargetOptions(context: Context): List<SettingsChoiceOption> {
    val options = mutableListOf<SettingsChoiceOption>()
    VIRTUAL_TARGETS.forEach { (id, label) ->
        options.add(SettingsChoiceOption(id = id, label = label, subtitle = "Cevlon overlay"))
    }
    val pm = context.packageManager
    val installedPkgs = linkedMapOf<String, String>()
    for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || installedPkgs.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg).ifBlank { pkg }
            installedPkgs[pkg] = label
        }
    }
    val preferred = PREFERRED_TV_PACKAGES.mapNotNull { pkg ->
        installedPkgs.remove(pkg)?.let { label -> pkg to label }
    }
    val others = installedPkgs.entries.sortedBy { it.value.lowercase() }.map { it.key to it.value }
    (preferred + others).forEach { (pkg, label) ->
        options.add(SettingsChoiceOption(id = "package:$pkg", label = label, subtitle = pkg))
    }
    SYSTEM_ACTIONS.forEach { (key, label) ->
        options.add(SettingsChoiceOption(id = "system:$key", label = label, subtitle = "Global action"))
    }
    return options
}

internal fun selectedButtonMapperTargetId(action: ButtonAction): String = when (action.kind) {
    ButtonActionKind.LAUNCH_CHAIN -> action.launchTargets.firstOrNull().orEmpty()
    ButtonActionKind.SYSTEM_ACTION -> action.systemAction.takeIf { it.isNotBlank() }?.let { "system:$it" }.orEmpty()
    else -> ""
}

internal fun applyButtonMapperTargetSelection(action: ButtonAction, selectedId: String): ButtonAction = when {
    selectedId.startsWith("virtual:") || selectedId.startsWith("package:") -> {
        val remaining = action.launchTargets.filterNot { it == selectedId }
        action.copy(
            kind = ButtonActionKind.LAUNCH_CHAIN,
            launchTargets = listOf(selectedId) + remaining.take(1).filter { it.startsWith("virtual:") && !selectedId.startsWith("virtual:") },
            systemAction = "",
        )
    }
    selectedId.startsWith("system:") -> action.copy(
        kind = ButtonActionKind.SYSTEM_ACTION,
        launchTargets = emptyList(),
        systemAction = selectedId.removePrefix("system:"),
    )
    else -> action
}

internal fun formatRuleTrigger(rule: ButtonRule): String = buildString {
    if (rule.trigger.oemInterceptPackage.isNotBlank()) append("App: ${rule.trigger.oemInterceptPackage}")
    if (rule.trigger.keyCode > 0) append("${if (isNotEmpty()) " · " else ""}Key ${rule.trigger.keyCode}")
    if (rule.trigger.scanCode > 0) append("${if (isNotEmpty()) " · " else ""}Scan ${rule.trigger.scanCode}")
    append(" · ${rule.trigger.pressType.name.lowercase()}")
}

internal fun formatRuleAction(rule: ButtonRule): String = when {
    rule.action.launchTargets.isNotEmpty() -> rule.action.launchTargets.joinToString(" -> ")
    rule.action.targetKeyCode > 0 -> "Key ${rule.action.targetKeyCode} (${rule.action.burstCount}x)"
    rule.action.systemAction.isNotBlank() -> "System: ${rule.action.systemAction}"
    rule.action.haService.isNotBlank() -> "HA: ${rule.action.haService}"
    else -> rule.action.kind.name
}
