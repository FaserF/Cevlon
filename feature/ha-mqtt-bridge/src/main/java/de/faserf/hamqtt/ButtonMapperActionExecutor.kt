// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger

/**
 * Dispatches resolved [ButtonAction] payloads from [LauncherAccessibilityService]
 * (both live hardware/OEM intercepts and Settings UI test invocations).
 */
object ButtonMapperActionExecutor {
    fun execute(
        service: LauncherAccessibilityService,
        action: ButtonAction,
        engine: ButtonMapperEngine = LauncherAccessibilityService.buttonMapperEngine,
        onButtonActionRequested: ((ButtonAction) -> Unit)? = LauncherAccessibilityService.onButtonActionRequested,
    ): Boolean = when (action.kind) {
        ButtonActionKind.LAUNCH_CHAIN -> executeLaunchChain(service, action, engine)
        ButtonActionKind.SYSTEM_ACTION -> {
            val ok = service.performGlobalKey(action.systemAction)
            FaserfLogger.i("ButtonMapper", "SYSTEM_ACTION '${action.systemAction}' -> ok=$ok")
            ok
        }
        ButtonActionKind.CUSTOM_INTENT -> {
            if (action.intentUri.isBlank()) {
                false
            } else {
                runCatching {
                    val intent = Intent.parseUri(action.intentUri, Intent.URI_INTENT_SCHEME).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    service.startActivity(intent)
                }.onSuccess {
                    FaserfLogger.i("ButtonMapper", "CUSTOM_INTENT '${action.intentUri}' dispatched")
                }.onFailure { err ->
                    FaserfLogger.w("ButtonMapper", "CUSTOM_INTENT '${action.intentUri}' failed: ${err.message}")
                }.isSuccess
            }
        }
        ButtonActionKind.HA_SERVICE,
        ButtonActionKind.REMAP_KEY,
        -> {
            val cb = onButtonActionRequested
            if (cb == null) {
                FaserfLogger.w("ButtonMapper", "${action.kind} skipped: no action callback registered")
                false
            } else {
                cb.invoke(action)
                FaserfLogger.i("ButtonMapper", "${action.kind} dispatched (key=${action.targetKeyCode}, ha=${action.haService})")
                true
            }
        }
    }

    private fun executeLaunchChain(
        service: LauncherAccessibilityService,
        action: ButtonAction,
        engine: ButtonMapperEngine,
    ): Boolean {
        val pm = service.packageManager
        val target = ButtonMapperEngine.resolveLaunchTarget(action.launchTargets) { pkg ->
            pm.getLeanbackLaunchIntentForPackage(pkg) != null ||
                pm.getLaunchIntentForPackage(pkg) != null
        } ?: run {
            FaserfLogger.w("ButtonMapper", "No resolvable launch target in ${action.launchTargets}")
            return false
        }

        if (target.startsWith("virtual:")) {
            val overlayKey = target.removePrefix("virtual:")
            val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://$overlayKey")).apply {
                setPackage(service.packageName)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            }
            return runCatching {
                service.startActivity(deepLink)
            }.onSuccess {
                FaserfLogger.i("ButtonMapper", "Launched virtual target '$overlayKey'")
            }.onFailure { err ->
                FaserfLogger.w("ButtonMapper", "Failed to launch virtual target '$overlayKey': ${err.message}")
            }.isSuccess
        }

        if (target.startsWith("package:")) {
            val pkg = target.removePrefix("package:")
            engine.allowPackageTemporarily(pkg, System.currentTimeMillis(), 15_000L)
            val launch = pm.getLeanbackLaunchIntentForPackage(pkg)
                ?: pm.getLaunchIntentForPackage(pkg)
            if (launch == null) {
                FaserfLogger.w("ButtonMapper", "No launch intent for package '$pkg'")
                return false
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                service.startActivity(launch)
            }.onSuccess {
                FaserfLogger.i("ButtonMapper", "Launched package '$pkg'")
            }.onFailure { err ->
                FaserfLogger.w("ButtonMapper", "Failed to launch package '$pkg': ${err.message}")
            }.isSuccess
        }

        return false
    }
}
