// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import de.faserf.hamqtt.ButtonAction
import de.faserf.hamqtt.ButtonActionKind
import de.faserf.hamqtt.ButtonMapperStore
import de.faserf.hamqtt.ButtonPressType
import de.faserf.hamqtt.ButtonRule
import de.faserf.hamqtt.ButtonTrigger
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/**
 * Unified M3 Expressive Settings subpage for the optional Universal Button & Key Mapper
 * (combining MX3 Air Mouse scan-code burst remapping and KeyMapper rules/constraints).
 * Disabled by default until enabled or a preset is applied.
 */
internal fun buildButtonMapperSubPage(
    context: Context,
    onMessage: (String) -> Unit,
    visibleOn: Set<SettingsFormFactor> = setOf(SettingsFormFactor.TV, SettingsFormFactor.PHONE),
): SettingsEntry.SubPage {
    val cfg = ButtonMapperStore.load(context)
    val engine = LauncherAccessibilityService.buttonMapperEngine
    val serviceActive = LauncherAccessibilityService.instance != null
    val statusText = when {
        !cfg.enabled -> "Off (default) · ${cfg.rules.size} rule(s) saved"
        !serviceActive -> "Enabled · Enable Accessibility Service to intercept keys"
        else -> "Active · ${cfg.rules.count { it.enabled }} / ${cfg.rules.size} rule(s)"
    }
    val targetOptions = if (cfg.rules.isNotEmpty()) buildButtonMapperTargetOptions(context) else emptyList()
    val mainHandler = Handler(Looper.getMainLooper())
    val diagSummary = buildString {
        val lastKey = engine.lastSeenKeyEvent
        if (lastKey != null) {
            append("Last key: key=${lastKey.keyCode}, scan=${lastKey.scanCode}")
            if (lastKey.deviceName.isNotBlank()) append(" (${lastKey.deviceName})")
        } else {
            append("Last key: none yet")
        }
        if (engine.lastInterceptSummary.isNotBlank()) {
            append(" · ")
            append(engine.lastInterceptSummary)
        }
    }

    val ruleEntries = if (cfg.rules.isEmpty()) {
        listOf(
            SettingsEntry.Action(
                id = "bm_no_rules",
                title = "No mapping rules configured",
                summary = "Apply a preset below or press Record Next Button to capture a key.",
                iconKey = "tune",
                iconTint = SettingsTone.DEFAULT,
                visibleOn = visibleOn,
                onClick = { onMessage("Choose a preset or tap Record Next Button") },
            ),
        )
    } else {
        cfg.rules.map { rule ->
            buildRuleEditorSubPage(context, rule, targetOptions, visibleOn, onMessage)
        }
    }

    return SettingsEntry.SubPage(
        id = "sub_button_mapper",
        title = "Remote & Button Mapper",
        summary = statusText,
        iconKey = "tune",
        iconTint = SettingsTone.PRIMARY,
        visibleOn = visibleOn,
        keywords = listOf(
            "button mapper", "key mapper", "remote", "remap", "tcl", "mx3",
            "scancode", "keycode", "netflix", "prime", "youtube", "guard", "media",
            "burst", "double press", "long press", "accessibility",
        ),
        groups = listOf(
            SettingsCardGroup(
                id = "bm_general",
                title = "Engine & Accessibility",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "bm_master_enabled",
                        title = "Enable Button & Key Mapper",
                        summary = "Off by default. Intercepts mapped remote/hardware keys & OEM app launches.",
                        checked = cfg.enabled,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            ButtonMapperStore.setEnabled(context, enabled)
                            onMessage("Button Mapper ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_accessibility_status",
                        title = "Accessibility Service",
                        summary = if (serviceActive) {
                            "Running · Ready to intercept hardware keys & OEM buttons"
                        } else {
                            "Not running · Tap to open Android Accessibility Settings"
                        },
                        iconKey = "security",
                        iconTint = if (serviceActive) SettingsTone.PRIMARY else SettingsTone.AMBER,
                        visibleOn = visibleOn,
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_record_next",
                        title = "Record Next Button Press",
                        summary = "Press any button on your remote or phone to capture its keyCode & scanCode.",
                        iconKey = "apps",
                        iconTint = SettingsTone.INFO,
                        visibleOn = visibleOn,
                        onClick = {
                            engine.startRecording { ev ->
                                mainHandler.post {
                                    val newId = "custom_${ev.keyCode}_${ev.scanCode}"
                                    val current = ButtonMapperStore.load(context)
                                    val exists = current.rules.any { it.id == newId }
                                    if (!exists && (ev.keyCode > 0 || ev.scanCode > 0)) {
                                        val newRule = ButtonRule(
                                            id = newId,
                                            label = "Key ${ev.keyCode}/Scan ${ev.scanCode} -> Cinema",
                                            enabled = true,
                                            trigger = ButtonTrigger(keyCode = ev.keyCode, scanCode = ev.scanCode),
                                            action = ButtonAction(
                                                kind = ButtonActionKind.LAUNCH_CHAIN,
                                                launchTargets = listOf("virtual:cinema"),
                                            ),
                                        )
                                        ButtonMapperStore.upsertRule(context, newRule)
                                        if (!current.enabled) ButtonMapperStore.setEnabled(context, true)
                                    }
                                    onMessage("Captured keyCode=${ev.keyCode}, scanCode=${ev.scanCode} (${ev.deviceName.ifBlank { "input" }})")
                                }
                            }
                            onMessage("Listening... press any remote or hardware button now")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_diagnostics",
                        title = "Last Key / Intercept",
                        summary = diagSummary,
                        iconKey = "tune",
                        iconTint = SettingsTone.DEFAULT,
                        visibleOn = visibleOn,
                        onClick = { onMessage(diagSummary) },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "bm_presets",
                title = "1-Tap Presets",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "bm_preset_tcl",
                        title = "Apply TCL Smart TV Pro Preset",
                        summary = "Netflix -> Clone/Cinema · Prime Video -> Prime Mod · Guard & Media -> Cinema · YouTube -> Video/SmartTube · TCL Channel & Browser -> Hermes AI (Merges with existing rules)",
                        iconKey = "home",
                        iconTint = SettingsTone.TEAL,
                        visibleOn = visibleOn,
                        onClick = {
                            val next = ButtonMapperStore.applyPreset(context, "tcl_smart_tv_pro", enable = true, merge = true)
                            onMessage("Applied TCL preset (${next.rules.size} rule(s), enabled)")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_preset_mx3",
                        title = "Apply MX3 Air Mouse Preset",
                        summary = "Page Up/Down -> 5x D-Pad Up/Down burst outside Live TV (Merges with existing rules)",
                        iconKey = "tune",
                        iconTint = SettingsTone.PURPLE,
                        visibleOn = visibleOn,
                        onClick = {
                            val next = ButtonMapperStore.applyPreset(context, "mx3_air_mouse", enable = true, merge = true)
                            onMessage("Applied MX3 preset (${next.rules.size} rule(s), enabled)")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_preset_clear",
                        title = "Disable & Clear All Rules",
                        summary = "Resets Button Mapper to unused default state",
                        iconKey = "security",
                        iconTint = SettingsTone.AMBER,
                        visibleOn = visibleOn,
                        onClick = {
                            ButtonMapperStore.applyPreset(context, "clear", enable = false, merge = false)
                            onMessage("Button Mapper disabled & rules cleared")
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "bm_rules",
                title = "Active Rules (${cfg.rules.size})",
                entries = ruleEntries,
            ),
        ),
    )
}

private fun buildRuleEditorSubPage(
    context: Context,
    rule: ButtonRule,
    targetOptions: List<SettingsChoiceOption>,
    visibleOn: Set<SettingsFormFactor>,
    onMessage: (String) -> Unit,
): SettingsEntry.SubPage {
    val stateLabel = if (rule.enabled) "ON" else "OFF"
    val editorEntries = mutableListOf<SettingsEntry>(
        SettingsEntry.Toggle(
            id = "bm_rule_enabled_${rule.id}",
            title = "Rule Enabled",
            summary = "Turn this individual mapping on or off",
            checked = rule.enabled,
            visibleOn = visibleOn,
            onCheckedChange = { checked ->
                ButtonMapperStore.upsertRule(context, rule.copy(enabled = checked))
                onMessage("${rule.label}: ${if (checked) "ON" else "OFF"}")
            },
        ),
        SettingsEntry.SingleChoice(
            id = "bm_rule_target_${rule.id}",
            title = "Action Target",
            summary = formatRuleAction(rule),
            iconKey = "apps",
            iconTint = SettingsTone.PRIMARY,
            selectedId = selectedButtonMapperTargetId(rule.action),
            options = targetOptions,
            visibleOn = visibleOn,
            onSelect = { selectedId ->
                val updatedAction = applyButtonMapperTargetSelection(rule.action, selectedId)
                ButtonMapperStore.upsertRule(context, rule.copy(action = updatedAction))
                val chosen = targetOptions.firstOrNull { it.id == selectedId }?.label ?: selectedId
                onMessage("${rule.label} -> $chosen")
            },
        ),
    )

    if (rule.trigger.keyCode > 0 || rule.trigger.scanCode > 0) {
        editorEntries.add(
            SettingsEntry.SingleChoice(
                id = "bm_rule_press_${rule.id}",
                title = "Press Type",
                summary = rule.trigger.pressType.name.lowercase(),
                iconKey = "tune",
                iconTint = SettingsTone.INFO,
                selectedId = rule.trigger.pressType.name,
                options = listOf(
                    SettingsChoiceOption(ButtonPressType.SINGLE.name, "Single press", "Triggers on short tap"),
                    SettingsChoiceOption(ButtonPressType.DOUBLE.name, "Double press", "Two taps within window"),
                    SettingsChoiceOption(ButtonPressType.LONG.name, "Long press", "Hold past delay threshold"),
                ),
                visibleOn = visibleOn,
                onSelect = { selectedId ->
                    val nextPress = runCatching { ButtonPressType.valueOf(selectedId) }.getOrDefault(ButtonPressType.SINGLE)
                    ButtonMapperStore.upsertRule(context, rule.copy(trigger = rule.trigger.copy(pressType = nextPress)))
                    onMessage("${rule.label}: ${nextPress.name.lowercase()}")
                },
            ),
        )
    }

    editorEntries.add(
        SettingsEntry.Action(
            id = "bm_rule_test_${rule.id}",
            title = "Test Action Now",
            summary = "Dispatches this rule's action via Launcher Accessibility Service",
            iconKey = "apps",
            iconTint = SettingsTone.TEAL,
            visibleOn = visibleOn,
            onClick = {
                val svc = LauncherAccessibilityService.instance
                if (svc == null) {
                    onMessage("Accessibility Service is not running")
                } else {
                    val ok = svc.testButtonAction(rule.action)
                    onMessage(if (ok) "Test dispatched: ${formatRuleAction(rule)}" else "Test failed: target unavailable")
                }
            },
        ),
    )

    editorEntries.add(
        SettingsEntry.Action(
            id = "bm_rule_delete_${rule.id}",
            title = "Delete Rule",
            summary = "Removes this rule from Button Mapper",
            iconKey = "security",
            iconTint = SettingsTone.AMBER,
            destructive = true,
            visibleOn = visibleOn,
            onClick = {
                ButtonMapperStore.deleteRule(context, rule.id)
                onMessage("Deleted rule: ${rule.label}")
            },
        ),
    )

    return SettingsEntry.SubPage(
        id = "bm_rule_${rule.id}",
        title = rule.label,
        summary = "[$stateLabel] ${formatRuleTrigger(rule)} -> ${formatRuleAction(rule)}",
        iconKey = "tune",
        iconTint = if (rule.enabled) SettingsTone.PRIMARY else SettingsTone.DEFAULT,
        visibleOn = visibleOn,
        groups = listOf(
            SettingsCardGroup(
                id = "bm_rule_editor_${rule.id}",
                title = formatRuleTrigger(rule),
                entries = editorEntries,
            ),
        ),
    )
}
