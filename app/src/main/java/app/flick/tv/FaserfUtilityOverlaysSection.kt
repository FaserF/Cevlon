// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.flick.tv.automation.RoutineStudioScreen
import app.flick.tv.diagnostics.IssueReporterSettingsScreen
import app.flick.tv.notifications.AiNotificationHubScreen
import app.flick.tv.notifications.NotificationBlockerScreen
import app.flick.tv.notifications.NotificationChannelsScreen
import app.flick.tv.phone.HaHybridAppScreen
import app.flick.tv.settings.HaAppBuilderSheet
import app.flick.tv.updates.AppUpdatedOverlayContent
import app.flick.tv.updates.UpdateAvailableOverlayContent
import app.flick.tv.updates.UpdateController
import app.flick.tv.updates.UpdateState
import app.flick.tv.updates.UpdatesDeepLinkState
import app.flick.tv.updates.UpdatesOverlayContent
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.feature.privatedns.PrivateDnsScreen
import de.faserf.integrations.IntegrationsHubScreen
import app.flick.tv.transit.TransitVirtualAppScreen
import de.faserf.integrations.tailscale.TailscaleScreen
import de.faserf.integrations.virtualandroid.VirtualAndroidScreen
import de.faserf.pwaengine.PwaManagerScreen
import kotlinx.coroutines.CoroutineScope

/**
 * Extracted utility & integration overlay routes keeping `FaserfOverlayHost.kt` compact (`<= 500` lines)
 * and passing unified `isTv` + `onBack` props to every Virtual App shell.
 */
@Composable
internal fun FaserfUtilityOverlayRoute(
    context: Context,
    target: EcosystemOverlay,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    updateController: UpdateController?,
    updateState: UpdateState,
    scope: CoroutineScope,
    dismissOverlay: () -> Unit,
    openAndroid: (Intent) -> Unit,
    openDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
): Boolean {
    when (target) {
        EcosystemOverlay.Updates -> UpdatesOverlayContent(
            ecoCfg = ecoCfg,
            updateController = updateController,
            updateState = updateState,
            scope = scope,
            dismissOverlay = dismissOverlay,
            openAndroid = openAndroid,
            openDocsUrl = openDocsUrl,
            onMessage = onMessage,
        )
        is EcosystemOverlay.AppUpdated -> AppUpdatedOverlayContent(
            previousVersion = target.previousVersion,
            ecoCfg = ecoCfg,
            updateController = updateController,
            scope = scope,
            onMoreDetails = {
                UpdatesDeepLinkState.set("device", "1")
                ecosystem.openOverlay(EcosystemOverlay.Updates)
            },
            onDismiss = dismissOverlay,
        )
        EcosystemOverlay.UpdateAvailable -> UpdateAvailableOverlayContent(
            ecoCfg = ecoCfg,
            updateController = updateController,
            updateState = updateState,
            openAndroid = openAndroid,
            onMoreDetails = {
                UpdatesDeepLinkState.set("device", "1")
                ecosystem.openOverlay(EcosystemOverlay.Updates)
            },
            onOpenFleetUpdates = {
                UpdatesDeepLinkState.set("fleet", "0")
                ecosystem.openOverlay(EcosystemOverlay.Updates)
            },
            onDismiss = dismissOverlay,
        )
        EcosystemOverlay.PrivateDns -> PrivateDnsScreen(
            defaultCustomHostname = ecoCfg.shieldDnsDotHost,
            isTv = isTv,
            onBack = dismissOverlay,
        )
        EcosystemOverlay.NotificationBlocker -> NotificationBlockerScreen(
            onBack = dismissOverlay,
            onOpenAiHub = { ecosystem.openOverlay(EcosystemOverlay.AiNotificationHub()) },
            onOpenChannels = { ecosystem.openOverlay(EcosystemOverlay.NotificationChannels) },
            onMessage = onMessage,
        )
        EcosystemOverlay.NotificationChannels -> NotificationChannelsScreen(
            onBack = dismissOverlay,
            onMessage = onMessage,
        )
        is EcosystemOverlay.AiNotificationHub -> AiNotificationHubScreen(
            onBack = dismissOverlay,
            onOpenBlocker = { ecosystem.openOverlay(EcosystemOverlay.NotificationBlocker) },
            onMessage = onMessage,
            initialClusterKey = target.initialClusterKey,
        )
        EcosystemOverlay.RoutineStudio -> RoutineStudioScreen(onClose = dismissOverlay)
        EcosystemOverlay.IssueReporter -> IssueReporterSettingsScreen(onBack = dismissOverlay, onMessage = onMessage)
        EcosystemOverlay.PwaManager -> PwaManagerScreen(
            onClose = dismissOverlay,
            bottomContentPadding = 16.dp + de.faserf.designsystem.components.LocalBottomBarInsetDp.current,
            onLaunchPwa = { pwa -> PwaLauncherBridge.tryLaunch(context, "${PwaLauncherBridge.PKG_PREFIX}${pwa.id}") },
        )
        is EcosystemOverlay.HaHybridApp -> HaHybridAppScreen(
            appId = target.appId,
            onClose = dismissOverlay,
        )
        EcosystemOverlay.HaAppBuilder -> HaAppBuilderSheet(
            onClose = dismissOverlay,
            onOpenApp = { id -> ecosystem.openOverlay(EcosystemOverlay.HaHybridApp(id)) },
        )
        EcosystemOverlay.IntegrationsHub -> IntegrationsHubScreen(
            configStore = ecosystem.configStore,
            isTv = isTv,
            onBack = dismissOverlay,
            onOpenVirtualAndroid = { ecosystem.openOverlay(EcosystemOverlay.VirtualAndroid()) },
            onConfigureSection = { sec -> ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = sec)) },
        )
        is EcosystemOverlay.VirtualAndroid -> VirtualAndroidScreen(
            configStore = ecosystem.configStore,
            initialPackage = target.initialPackage,
            initialTab = target.initialTab,
            onOpenMailHub = { ecosystem.openOverlay(EcosystemOverlay.HaHybridApp("mail_hub")) },
            onClose = dismissOverlay,
        )
        EcosystemOverlay.Tailscale -> TailscaleScreen(
            apiBaseUrl = ecoCfg.tailscaleApiUrl,
            apiKey = ecoCfg.tailscaleApiKey,
            isTv = isTv,
            onBack = dismissOverlay,
        )
        EcosystemOverlay.DbfDepartures -> TransitVirtualAppScreen(
            configStore = ecosystem.configStore,
            isTv = isTv,
            initialTab = "live",
            onBack = dismissOverlay,
            onOpenPluginSettings = { slug -> ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialPluginSlug = slug)) },
            onOpenUrl = openDocsUrl,
        )
        is EcosystemOverlay.Transit -> TransitVirtualAppScreen(
            configStore = ecosystem.configStore,
            isTv = isTv,
            initialTab = target.initialTab,
            initialStation = target.initialStation,
            initialFrom = target.initialFrom,
            initialTo = target.initialTo,
            onBack = dismissOverlay,
            onOpenPluginSettings = { slug -> ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialPluginSlug = slug)) },
            onOpenUrl = openDocsUrl,
        )
        else -> return false
    }
    return true
}
