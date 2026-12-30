// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.flick.tv.BuildConfig
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.FaserfPermissionMatrix

/**
 * Permission Health Center delegating directly to the centralized [FaserfPermissionMatrix]
 * so Setup Wizard, App Updated, and Routine Studio share a single zero-duplication SSoT UI.
 */
@Composable
fun PermissionHealthWizardContent(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isTv = remember(context) {
        BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, EcosystemConfigStore.get(context).current.formFactorOverride)
    }
    var busy by remember { mutableStateOf(false) }
    var autoGrantError by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }
    val isDe = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.language.equals("de", ignoreCase = true)
    var snapshot by remember(isTv) { mutableStateOf(inspectLauncherPermissions(context, isTv)) }
    val autoGrantAvailability = rememberAutoGrantAvailability(snapshot, isTv)
    val requestGrant = rememberLauncherPermissionRequester(
        onStatusMessage = { statusMsg = it },
    ) {
        snapshot = inspectLauncherPermissions(context, isTv)
    }
    val runAutoGrant = rememberAutoGrantLauncher(
        isTv = isTv,
        onBusyChange = { busy = it },
        onStatusMessage = { statusMsg = it },
        onSnapshotUpdated = { snapshot = it },
        snapshot = snapshot,
        onErrorChange = { autoGrantError = it },
    )

    ShizukuBinderRefreshEffect {
        snapshot = inspectLauncherPermissions(context, isTv)
    }

    DisposableEffect(lifecycleOwner, context, isTv) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = inspectLauncherPermissions(context, isTv)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    FaserfPermissionMatrix(
        snapshot = snapshot,
        packageName = context.packageName,
        isTv = isTv,
        onGrant = requestGrant,
        onRefresh = { snapshot = inspectLauncherPermissions(context, isTv) },
        onAutoGrantAll = {
            if (!busy && autoGrantAvailability.enabled) runAutoGrant()
        },
        autoGrantBusy = busy,
        autoGrantEnabled = autoGrantAvailability.enabled,
        autoGrantDisabledReason = if (isDe) autoGrantAvailability.disabledReasonDe else autoGrantAvailability.disabledReasonEn,
        autoGrantError = autoGrantError,
        statusMessage = statusMsg,
        accessibilityComponent = launcherAccessibilityComponent(context),
        notificationListenerComponent = launcherNotificationListenerComponent(context),
        modifier = modifier,
    )
}
