// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text as M3Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface as TvSurface
import androidx.tv.material3.Text
import app.flick.tv.BuildConfig
import app.flick.tv.FlickApplication
import app.flick.tv.R
import app.flick.tv.automation.ShizukuBinderRefreshEffect
import app.flick.tv.automation.inspectLauncherPermissions
import app.flick.tv.automation.launcherAccessibilityComponent
import app.flick.tv.automation.launcherNotificationListenerComponent
import app.flick.tv.automation.rememberAutoGrantAvailability
import app.flick.tv.automation.rememberAutoGrantLauncher
import app.flick.tv.automation.rememberLauncherPermissionRequester
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.LauncherPreset
import de.faserf.common.LauncherPresetEngine
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.TuningConfigStore
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.settingsui.FaserfPermissionMatrix
import de.faserf.settingsui.FaserfSetupWizardShell
import de.faserf.settingsui.SetupWizardStepSpec
import de.faserf.updater.UpdatePreferencesStore
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Responsive 5-step Setup & Full Categorized Permission Matrix Wizard for Phone & Android TV:
 * 1. Welcome
 * 2. Preset Selection (Minimal Standalone / Default / FaserF Default)
 * 3. Live Categorized Permission Matrix
 * 4. Optional QR / HA SSO Pairing (direct skip to Ready for Minimal Standalone)
 * 5. Restore Backup / Ready
 */
@Composable
fun SetupWizardDialog(
    configStore: EcosystemConfigStore,
    onOpenQrLogin: () -> Unit,
    onRestoreBackup: () -> Unit,
    onFinish: () -> Unit,
    onSkipSession: () -> Unit = onFinish,
    initialStep: SetupStep = SetupStep.WELCOME,
    onStepChanged: (SetupStep) -> Unit = {},
    tuningStore: TuningConfigStore? = null,
) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val ecoCfg by configStore.state.collectAsState()
    val resolvedTuning = tuningStore ?: remember(context) {
        (context.applicationContext as? FlickApplication)?.ecosystem?.tuning
    }
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val isDe = remember(currentLocale) { currentLocale.language.equals("de", ignoreCase = true) }
    val isTv = remember(context, ecoCfg.formFactorOverride) {
        BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    }
    val prefs = remember(context) { UpdatePreferencesStore(context) }

    var stepName by rememberSaveable(initialStep) { mutableStateOf(initialStep.name) }
    val rawStep = SetupStep.entries.firstOrNull { it.name == stepName } ?: SetupStep.WELCOME
    val step = if (!isTv && rawStep == SetupStep.MODE_CHOICE) SetupStep.READY else rawStep
    fun setStep(next: SetupStep) {
        val resolved = if (!isTv && next == SetupStep.MODE_CHOICE) SetupStep.READY else next
        stepName = resolved.name
        onStepChanged(resolved)
    }

    var selectedPreset by remember(ecoCfg.activePreset) { mutableStateOf(LauncherPreset.fromId(ecoCfg.activePreset)) }
    var selectedOperatingMode by remember(ecoCfg.castOnly.castOnlyMode) {
        mutableStateOf(
            if (ecoCfg.castOnly.castOnlyMode) de.faserf.tvshell.TvOperatingMode.CAST_ONLY
            else de.faserf.tvshell.TvOperatingMode.FULL_TV,
        )
    }
    var hadLocalRemoteInteraction by rememberSaveable { mutableStateOf(false) }
    val isMinimalStandalone = selectedPreset == LauncherPreset.MINIMAL_STANDALONE
    var snapshot by remember(isTv) { mutableStateOf(inspectLauncherPermissions(context, isTv)) }
    val autoGrantAvailability = rememberAutoGrantAvailability(snapshot, isTv)
    var autoGrantBusy by remember { mutableStateOf(false) }
    var autoGrantError by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    val requestGrant = rememberLauncherPermissionRequester(
        onStatusMessage = { statusMessage = it },
    ) {
        snapshot = inspectLauncherPermissions(context, isTv)
    }
    val runAutoGrant = rememberAutoGrantLauncher(
        isTv = isTv,
        onBusyChange = { autoGrantBusy = it },
        onStatusMessage = { statusMessage = it },
        onSnapshotUpdated = { snapshot = it },
        snapshot = snapshot,
        onErrorChange = { autoGrantError = it },
    )

    ShizukuBinderRefreshEffect {
        snapshot = inspectLauncherPermissions(context, isTv)
    }

    fun applySelectedPreset(preset: LauncherPreset) {
        selectedPreset = preset
        configStore.applyPreset(preset, isTv = isTv, preserveConnections = true)
        resolvedTuning?.update { LauncherPresetEngine.applyTuningPreset(it, preset, isTv = isTv) }
        if (!isTv) {
            app.flick.tv.phone.PhoneLauncherPrefsStore.get(context)
                .applyPresetWorkProfileMode(preset.id, forceOverride = true)
        }
    }

    fun skipSetupPersist() {
        configStore.update { it.copy(setupCompleted = true) }
        prefs.recordInstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.BUILD_DATE)
        onSkipSession()
    }

    androidx.activity.compose.BackHandler(enabled = step == SetupStep.WELCOME) {
        skipSetupPersist()
    }

    fun finishSetup() {
        val resolvedMode = de.faserf.tvshell.TvModeSelectionPolicy.resolveFinalMode(
            explicitChoice = if (isTv) selectedOperatingMode else null,
            hadLocalRemoteInteraction = hadLocalRemoteInteraction,
            completionChannel = if (hadLocalRemoteInteraction) {
                de.faserf.tvshell.SetupCompletionChannel.LOCAL_REMOTE
            } else {
                de.faserf.tvshell.SetupCompletionChannel.PHONE_QR_ZERO_TOUCH
            },
        )
        configStore.update {
            it.copy(
                setupCompleted = true,
                castOnly = it.castOnly.copy(castOnlyMode = isTv && resolvedMode == de.faserf.tvshell.TvOperatingMode.CAST_ONLY),
            )
        }
        prefs.recordInstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.BUILD_DATE)
        if (isTv) {
            if (de.faserf.hamqtt.DefaultHomePersistence.isHomeRoleOrDefaultHeld(context)) {
                de.faserf.hamqtt.DefaultHomePersistence.markConfigured(context, true)
            } else {
                de.faserf.hamqtt.DefaultHomePersistence.markConfigured(context, true)
                scope.launch {
                    AutomationRuntimeBridge.ensureInitialized(context)
                    AutomationRuntimeBridge.restoreDefaultHomeOnTvIfNeeded()
                }
            }
        }
        onFinish()
    }

    DisposableEffect(lifecycleOwner, context, isTv) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = inspectLauncherPermissions(context, isTv)
                if (isTv && de.faserf.hamqtt.DefaultHomePersistence.isHomeRoleOrDefaultHeld(context)) {
                    de.faserf.hamqtt.DefaultHomePersistence.markConfigured(context, true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val reducedMotion = de.faserf.designsystem.dpad.rememberIsReducedMotion()
    val stepBackScrub = de.faserf.designsystem.motion.rememberPredictiveBackScrubState(enabled = !isTv && step != SetupStep.WELCOME) {
        setStep(resolveBackSetupStep(step, includeTvModeChoice = isTv))
    }

    val essentialGranted = snapshot.items.count { it.id.isEssential && it.granted }
    val essentialTotal = snapshot.items.count { it.id.isEssential }
    val allEssentialReady = essentialGranted >= essentialTotal

    val visibleSteps = remember(isTv) {
        if (isTv) SetupStep.entries.toList() else SetupStep.entries.filter { it != SetupStep.MODE_CHOICE }
    }
    val stepSpecs = remember(step, isTv, selectedPreset, essentialGranted, essentialTotal, snapshot.grantedCount, snapshot.totalCount, isDe, ecoCfg.hermesUrl, ecoCfg.haToken, resources) {
        buildList {
            add(
                SetupWizardStepSpec(
                    id = SetupStep.WELCOME.name,
                    title = resources.getString(R.string.setup_welcome_title),
                    subtitle = resources.getString(R.string.setup_welcome_body),
                    iconKey = "home",
                    completed = step.ordinal > SetupStep.WELCOME.ordinal,
                ),
            )
            add(
                SetupWizardStepSpec(
                    id = SetupStep.PRESET.name,
                    title = if (isDe) "Setup-Profil wählen" else "Choose Setup Preset",
                    subtitle = if (isDe) {
                        "Aktiv: ${selectedPreset.titleDe}. Jederzeit in den Einstellungen änderbar."
                    } else {
                        "Selected: ${selectedPreset.titleEn}. Change anytime in Settings."
                    },
                    iconKey = "tune",
                    completed = step.ordinal > SetupStep.PRESET.ordinal,
                ),
            )
            add(
                SetupWizardStepSpec(
                    id = SetupStep.PERMISSIONS.name,
                    title = resources.getString(R.string.setup_perms_title),
                    subtitle = if (isDe) {
                        "$essentialGranted/$essentialTotal wichtig · ${snapshot.requiredMissingCount} offen · ${snapshot.grantedCount}/${snapshot.totalCount} gesamt."
                    } else {
                        "$essentialGranted/$essentialTotal essential · ${snapshot.requiredMissingCount} required missing · ${snapshot.grantedCount}/${snapshot.totalCount} total."
                    },
                    iconKey = "shield",
                    completed = allEssentialReady && step.ordinal > SetupStep.PERMISSIONS.ordinal,
                ),
            )
            add(
                SetupWizardStepSpec(
                    id = SetupStep.PAIR_HUB.name,
                    title = resources.getString(R.string.setup_pair_title),
                    subtitle = resources.getString(R.string.setup_pair_body),
                    iconKey = "qr",
                    completed = configStore.current.hermesConfigured || step.ordinal > SetupStep.PAIR_HUB.ordinal,
                ),
            )
            if (isTv) {
                add(
                    SetupWizardStepSpec(
                        id = SetupStep.MODE_CHOICE.name,
                        title = if (isDe) "TV-Modus wählen" else "Choose TV Mode",
                        subtitle = if (isDe) "Vollständiger TV-Launcher oder Nur-Cast Ambient." else "Full TV Launcher or Cast-Only Ambient.",
                        iconKey = "tv",
                        completed = step.ordinal > SetupStep.MODE_CHOICE.ordinal,
                    ),
                )
            }
            add(
                SetupWizardStepSpec(
                    id = SetupStep.READY.name,
                    title = resources.getString(R.string.setup_ready_title),
                    subtitle = resources.getString(R.string.setup_ready_body),
                    iconKey = "check",
                    completed = false,
                ),
            )
        }
    }

    val renderStepShell: @Composable (SetupStep) -> Unit = { displayStep ->
    val displayPrimaryLabel = when (displayStep) {
        SetupStep.WELCOME, SetupStep.PRESET, SetupStep.MODE_CHOICE -> stringResource(R.string.setup_continue)
        SetupStep.PERMISSIONS -> if (allEssentialReady) stringResource(R.string.setup_continue) else stringResource(R.string.setup_skip_for_now)
        SetupStep.PAIR_HUB -> if (isMinimalStandalone) {
            if (isDe) "Direkt weiter" else if (isTv) "Skip to Mode" else "Skip to Ready"
        } else stringResource(R.string.setup_open_qr)
        SetupStep.READY -> stringResource(R.string.setup_finish)
    }
    val displaySkipLabel = when (displayStep) {
        SetupStep.WELCOME, SetupStep.PRESET, SetupStep.PERMISSIONS, SetupStep.MODE_CHOICE -> stringResource(R.string.setup_skip_for_now)
        SetupStep.PAIR_HUB -> if (isMinimalStandalone) stringResource(R.string.setup_open_qr) else stringResource(R.string.setup_skip)
        SetupStep.READY -> stringResource(R.string.setup_restore_backup)
    }
    FaserfSetupWizardShell(
        steps = stepSpecs,
        activeIndex = visibleSteps.indexOf(displayStep).coerceAtLeast(0),
        primaryLabel = displayPrimaryLabel,
        onPrimary = {
            hadLocalRemoteInteraction = true
            when (displayStep) {
                SetupStep.WELCOME -> setStep(resolveNextSetupStep(displayStep, includeTvModeChoice = isTv))
                SetupStep.PRESET -> {
                    applySelectedPreset(selectedPreset)
                    setStep(resolveNextSetupStep(displayStep, includeTvModeChoice = isTv))
                }
                SetupStep.PERMISSIONS -> setStep(resolveNextSetupStep(displayStep, includeTvModeChoice = isTv))
                SetupStep.PAIR_HUB -> if (isMinimalStandalone) setStep(resolveNextSetupStep(displayStep, includeTvModeChoice = isTv)) else onOpenQrLogin()
                SetupStep.MODE_CHOICE -> setStep(SetupStep.READY)
                SetupStep.READY -> finishSetup()
            }
        },
        backLabel = if (displayStep != SetupStep.WELCOME) stringResource(R.string.setup_back) else null,
        onBack = if (displayStep != SetupStep.WELCOME) ({ setStep(resolveBackSetupStep(displayStep, includeTvModeChoice = isTv)) }) else null,
        skipLabel = displaySkipLabel,
        onSkip = when (displayStep) {
            SetupStep.WELCOME, SetupStep.PRESET, SetupStep.PERMISSIONS, SetupStep.MODE_CHOICE -> ::skipSetupPersist
            SetupStep.PAIR_HUB -> if (isMinimalStandalone) onOpenQrLogin else ({ setStep(resolveNextSetupStep(displayStep, includeTvModeChoice = isTv)) })
            SetupStep.READY -> onRestoreBackup
        },
        isTv = isTv,
        scrollableBody = displayStep != SetupStep.PERMISSIONS,
    ) { activeSpec ->
        when (SetupStep.entries.firstOrNull { it.name == activeSpec.id } ?: SetupStep.WELCOME) {
            SetupStep.WELCOME -> Text(
                if (isDe) {
                    "Adaptive Material-Expressive Oberfläche für Smartphone & Android TV — schnell, datenschutzfreundlich und optional mit Home Assistant, Jellyfin & Hermes koppelbar."
                } else {
                    "Adaptive Material Expressive interface for Phone & Android TV — fast, privacy-first, and optionally paired with Home Assistant, Jellyfin & Hermes."
                },
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
            SetupStep.PRESET -> SetupPresetStepContent(
                selected = selectedPreset,
                isTv = isTv,
                isDe = isDe,
                onSelect = ::applySelectedPreset,
            )
            SetupStep.PERMISSIONS -> FaserfPermissionMatrix(
                snapshot = snapshot,
                packageName = context.packageName,
                isTv = isTv,
                onGrant = requestGrant,
                onRefresh = { snapshot = inspectLauncherPermissions(context, isTv) },
                onAutoGrantAll = {
                    if (!autoGrantBusy && autoGrantAvailability.enabled) runAutoGrant()
                },
                autoGrantBusy = autoGrantBusy,
                autoGrantEnabled = autoGrantAvailability.enabled,
                autoGrantDisabledReason = if (isDe) autoGrantAvailability.disabledReasonDe else autoGrantAvailability.disabledReasonEn,
                autoGrantError = autoGrantError,
                statusMessage = statusMessage,
                accessibilityComponent = launcherAccessibilityComponent(context),
                notificationListenerComponent = launcherNotificationListenerComponent(context),
                modifier = Modifier.fillMaxSize(),
            )
            SetupStep.PAIR_HUB -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    when {
                        isMinimalStandalone && isDe -> "Minimal Standalone ist aktiv — kein Hub nötig. Du kannst direkt fortfahren oder optional später koppeln."
                        isMinimalStandalone -> "Minimal Standalone is selected — no hub needed. Skip straight to Ready or pair later in Settings."
                        isDe -> "Scanne den QR-Code, um Home Assistant, Hermes, Medien & zentrale Defaults über alle Geräte zu synchronisieren."
                        else -> "Scan the QR code to sync Home Assistant, Hermes, Media & central defaults across all devices."
                    },
                    color = M3ExpressiveTokens.OnSurfaceSubtle,
                    fontSize = 13.5.sp,
                )
                if (!isTv) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { setStep(resolveNextSetupStep(SetupStep.PAIR_HUB, includeTvModeChoice = false)) },
                        shape = RoundedCornerShape(999.dp),
                    ) { M3Text(stringResource(R.string.setup_skip)) }
                }
            }
            SetupStep.MODE_CHOICE -> de.faserf.tvui.TvFinalModeChoiceStep(
                selectedModeWire = selectedOperatingMode.wire,
                hadLocalRemoteInteraction = hadLocalRemoteInteraction,
                language = if (isDe) "de" else "en",
                onSelectMode = { wire ->
                    hadLocalRemoteInteraction = true
                    selectedOperatingMode = de.faserf.tvshell.TvOperatingMode.fromWire(wire)
                },
                onFinish = {
                    hadLocalRemoteInteraction = true
                    setStep(SetupStep.READY)
                },
            )
            SetupStep.READY -> Text(
                if (isDe) "Alles bereit! Du kannst Preset, Setup, Rechte-Matrix, What's New & OTA-Updates jederzeit in den Einstellungen öffnen."
                else "You're all set! Re-open Presets, Setup, Permissions Matrix, What's New & OTA updates anytime in Settings.",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
        }
    }
    }
    if (!isTv && step != SetupStep.WELCOME) {
        de.faserf.designsystem.motion.PredictiveLayerPeekContainer(
            progress = stepBackScrub.progress,
            swipeEdge = stepBackScrub.swipeEdge,
            reducedMotion = reducedMotion,
            underneathContent = { renderStepShell(resolveBackSetupStep(step, includeTvModeChoice = isTv)) },
            foregroundContent = { renderStepShell(step) },
        )
    } else {
        renderStepShell(step)
    }
}

@Composable
private fun SetupPresetStepContent(
    selected: LauncherPreset,
    isTv: Boolean,
    isDe: Boolean,
    onSelect: (LauncherPreset) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LauncherPreset.entries.forEach { preset ->
            val isSelected = preset == selected
            val title = if (isDe) preset.titleDe else preset.titleEn
            val summary = if (isDe) preset.summaryDe else preset.summaryEn
            val automationsCount = LauncherPresetEngine.automationTemplates(preset).size
            val badgeText = if (isDe) "$automationsCount Vorlagen" else "$automationsCount templates"
            if (isTv) {
                TvSurface(
                    onClick = { onSelect(preset) },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.25f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        focusedContainerColor = MaterialTheme.colorScheme.inverseSurface,
                        focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, if (isSelected) M3ExpressiveTokens.AccentPrimary else MaterialTheme.colorScheme.outlineVariant), shape = RoundedCornerShape(16.dp)),
                        focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(16.dp)),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("$title · $badgeText", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(summary, fontSize = 12.sp)
                        }
                        if (isSelected) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            } else {
                M3Surface(
                    onClick = { onSelect(preset) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            M3Text("$title · $badgeText", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            M3Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isSelected) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
