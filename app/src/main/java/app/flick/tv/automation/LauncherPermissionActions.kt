// SPDX-License-Identifier: MIT
package app.flick.tv.automation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.flick.tv.BuildConfig
import app.flick.tv.R
import de.faserf.automation.AutoGrantAvailability
import de.faserf.automation.AutomationPermissionId
import de.faserf.automation.PermissionCapabilityDetector
import de.faserf.automation.PermissionsHealthInspector
import de.faserf.automation.PermissionsHealthSnapshot
import de.faserf.automation.PrivilegeAutoDetector
import de.faserf.hamqtt.AutoGrantRunner
import de.faserf.hamqtt.AutomationDeviceAdminReceiver
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.LoopbackAdbClient
import de.faserf.hamqtt.PrivilegeCommandExecutor
import de.faserf.hamqtt.ShizukuBridgeStatus
import kotlinx.coroutines.launch

internal fun launcherAccessibilityComponent(context: Context): String =
    "${context.packageName}/${LauncherAccessibilityService::class.java.name}"

internal fun launcherNotificationListenerComponent(context: Context): String =
    "${context.packageName}/${LauncherNotificationListenerService::class.java.name}"

internal fun launcherDeviceAdminComponent(context: Context): String =
    "${context.packageName}/${AutomationDeviceAdminReceiver::class.java.name}"

internal fun inspectLauncherPermissions(context: Context, isTv: Boolean): PermissionsHealthSnapshot {
    val priv = PrivilegeAutoDetector.detect(context)
    return PermissionsHealthInspector.inspect(
        context = context,
        isFullFleet = BuildConfig.FULL_FLEET,
        accessibilityComponentName = launcherAccessibilityComponent(context),
        notificationListenerComponentName = launcherNotificationListenerComponent(context),
        deviceAdminComponentName = launcherDeviceAdminComponent(context),
        shizukuAvailable = priv.shizukuReady,
        rootAvailable = priv.rootAvailable,
        isTv = isTv,
        apiLevel = Build.VERSION.SDK_INT,
        autoDetectPrivilege = true,
    )
}

@Composable
internal fun ShizukuBinderRefreshEffect(onChanged: () -> Unit) {
    DisposableEffect(Unit) {
        val unregister = PrivilegeCommandExecutor.registerBinderListeners(onChanged)
        onDispose { unregister() }
    }
}

@Composable
internal fun rememberAutoGrantAvailability(
    snapshot: PermissionsHealthSnapshot,
    isTv: Boolean,
): AutoGrantAvailability {
    val context = LocalContext.current
    var loopbackReachable by remember { mutableStateOf(false) }
    LaunchedEffect(context, snapshot.grantedCount, snapshot.totalCount) {
        val cfg = de.faserf.common.EcosystemConfigStore.get(context).current
        loopbackReachable = AutoGrantRunner.probeLoopbackAdb(
            host = cfg.localAdbHost.ifBlank { "127.0.0.1" },
            port = cfg.localAdbPort.takeIf { it > 0 } ?: 5555,
        )
    }
    val priv = remember(context, snapshot.grantedCount, snapshot.totalCount) {
        PrivilegeAutoDetector.detect(context)
    }
    return remember(snapshot, priv, loopbackReachable) {
        PermissionCapabilityDetector.computeAutoGrantAvailability(
            snapshot = snapshot,
            priv = priv,
            loopbackAdbAvailable = loopbackReachable,
        )
    }
}

@Composable
internal fun rememberAutoGrantLauncher(
    isTv: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    onSnapshotUpdated: (PermissionsHealthSnapshot) -> Unit,
    snapshot: PermissionsHealthSnapshot? = null,
    onErrorChange: (Boolean) -> Unit = {},
): () -> Unit {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val isDe = remember(configuration) { (configuration.locales[0]?.language ?: "").equals("de", ignoreCase = true) }

    suspend fun runGrant() {
        val currentSnap = snapshot ?: inspectLauncherPermissions(context, isTv)
        val missingIds = currentSnap.items.filterNot { it.granted }.mapTo(linkedSetOf()) { it.id }
        val cfg = de.faserf.common.EcosystemConfigStore.get(context).current
        val report = AutoGrantRunner.runMissing(
            context = context,
            missingIds = missingIds,
            isTv = isTv,
            adbClient = LoopbackAdbClient(java.io.File(context.filesDir, "adb")),
            adbHost = cfg.localAdbHost.ifBlank { "127.0.0.1" },
            adbPort = cfg.localAdbPort.takeIf { it > 0 } ?: 5555,
        )
        val msg = when {
            report.total == 0 -> if (isDe) {
                "Auto-Fix: Keine automatisch erteilbaren Rechte fehlen (${report.backendUsed})."
            } else {
                "Auto-Grant: No auto-grantable permissions missing (${report.backendUsed})."
            }
            report.succeeded == 0 -> {
                val reason = report.failureSummary.ifBlank {
                    if (isDe) "Shizuku starten/freigeben, Loopback-ADB oder Root aktivieren."
                    else "Start/authorize Shizuku, enable Loopback ADB, or grant Root."
                }
                "Auto-Grant 0/${report.total} (${report.backendUsed}): $reason"
            }
            else -> "${resources.getString(R.string.perm_wizard_grant_result_fmt, report.succeeded, report.total)} (${report.backendUsed})"
        }
        onErrorChange(report.succeeded == 0)
        onStatusMessage(msg)
        onSnapshotUpdated(inspectLauncherPermissions(context, isTv))
        onBusyChange(false)
    }

    return remember(context, resources, scope, isTv, isDe, snapshot, onBusyChange, onStatusMessage, onSnapshotUpdated, onErrorChange) {
        {
            onBusyChange(true)
            onErrorChange(false)
            when (PrivilegeCommandExecutor.inspectShizukuStatus(context)) {
                ShizukuBridgeStatus.NEEDS_PERMISSION -> {
                    val triggered = PrivilegeCommandExecutor.requestShizukuPermission { granted ->
                        scope.launch {
                            if (granted) {
                                runGrant()
                            } else {
                                onErrorChange(true)
                                onStatusMessage(
                                    if (isDe) "Shizuku-Berechtigung abgelehnt." else "Shizuku permission denied.",
                                )
                                onSnapshotUpdated(inspectLauncherPermissions(context, isTv))
                                onBusyChange(false)
                            }
                        }
                    }
                    if (!triggered) {
                        scope.launch { runGrant() }
                    }
                }
                else -> scope.launch { runGrant() }
            }
        }
    }
}

/**
 * Shared Compose permission launcher routing RoleManager prompts, Device Admin activation,
 * live Shizuku permission/app launch, Root `su`/manager probes, Shizuku/ADB auto-grant for
 * `WRITE_SECURE_SETTINGS`, Android runtime dialogs, and OS Settings deep links.
 */
@Composable
internal fun rememberLauncherPermissionRequester(
    onStatusMessage: ((String) -> Unit)? = null,
    onResult: () -> Unit,
): (AutomationPermissionId) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val isDe = remember(configuration) { (configuration.locales[0]?.language ?: "").equals("de", ignoreCase = true) }
    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onResult()
    }
    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onResult()
    }

    fun reportStatus(en: String, de: String) {
        val msg = if (isDe) de else en
        if (onStatusMessage != null) {
            onStatusMessage(msg)
        } else {
            runCatching { Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
        }
    }

    return remember(context, scope, activityLauncher, runtimeLauncher, onStatusMessage, onResult) {
        { id ->
            val roleIntent = PermissionsHealthInspector.buildRoleRequestIntent(context, id)
            when {
                roleIntent != null -> {
                    runCatching { activityLauncher.launch(roleIntent) }
                        .onFailure { openSettingsFallback(context, id) }
                }
                id == AutomationPermissionId.DEVICE_ADMIN -> {
                    val explanation = if (isDe) {
                        "Ermöglicht sofortige Bildschirmsperre und Sicherheits-Routinen im Smart Home Launcher."
                    } else {
                        "Enables instant screen lock and security automation rules in Smart Home Launcher."
                    }
                    val adminIntent = PermissionsHealthInspector.buildDeviceAdminIntent(
                        packageName = context.packageName,
                        deviceAdminComponentName = launcherDeviceAdminComponent(context),
                        explanation = explanation,
                    )
                    runCatching { activityLauncher.launch(adminIntent) }
                        .onFailure { openSettingsFallback(context, id) }
                }
                id == AutomationPermissionId.SHIZUKU_BRIDGE -> {
                    when (PrivilegeCommandExecutor.inspectShizukuStatus(context)) {
                        ShizukuBridgeStatus.GRANTED -> {
                            reportStatus("Shizuku is already active and authorized.", "Shizuku ist bereits aktiv und freigegeben.")
                            onResult()
                        }
                        ShizukuBridgeStatus.NEEDS_PERMISSION -> {
                            val triggered = PrivilegeCommandExecutor.requestShizukuPermission { granted ->
                                scope.launch {
                                    if (granted) {
                                        reportStatus("Shizuku authorized!", "Shizuku freigegeben!")
                                    } else {
                                        reportStatus("Shizuku permission denied.", "Shizuku-Berechtigung abgelehnt.")
                                    }
                                    onResult()
                                }
                            }
                            if (!triggered) {
                                runCatching { context.startActivity(PermissionsHealthInspector.buildShizukuActionIntent(context)) }
                            }
                        }
                        ShizukuBridgeStatus.INSTALLED_NOT_RUNNING -> {
                            reportStatus(
                                "Opening Shizuku — start the service via Wireless Debugging, then return.",
                                "Shizuku wird geöffnet — Dienst per WLAN-Debugging starten und zurückkehren.",
                            )
                            runCatching { context.startActivity(PermissionsHealthInspector.buildShizukuActionIntent(context)) }
                        }
                        ShizukuBridgeStatus.NOT_INSTALLED -> {
                            reportStatus(
                                "Shizuku is not installed — opening official download page.",
                                "Shizuku ist nicht installiert — offizielle Download-Seite wird geöffnet.",
                            )
                            runCatching { context.startActivity(PermissionsHealthInspector.buildShizukuActionIntent(context)) }
                        }
                    }
                }
                id == AutomationPermissionId.ROOT_SHELL -> {
                    val managerIntent = PermissionsHealthInspector.findRootManagerIntent(context)
                    if (PrivilegeCommandExecutor.isRootAvailable()) {
                        scope.launch {
                            val ok = PrivilegeCommandExecutor.requestRootAccess()
                            if (ok) {
                                reportStatus("Root (su) access verified!", "Root-Zugriff (su) erfolgreich bestätigt!")
                            } else if (managerIntent != null) {
                                reportStatus(
                                    "Opening root manager — allow superuser access for Smart Home Launcher.",
                                    "Root-Manager wird geöffnet — Superuser-Zugriff für Smart Home Launcher erlauben.",
                                )
                                runCatching { context.startActivity(managerIntent) }
                            } else {
                                reportStatus(
                                    "su binary found, but superuser access was denied.",
                                    "su gefunden, aber Superuser-Zugriff wurde verweigert.",
                                )
                            }
                            onResult()
                        }
                    } else if (managerIntent != null) {
                        reportStatus(
                            "Opening root manager to configure superuser access.",
                            "Root-Manager wird geöffnet, um Superuser-Zugriff zu konfigurieren.",
                        )
                        runCatching { context.startActivity(managerIntent) }
                    } else {
                        reportStatus(
                            "Device is not rooted — Root Shell is optional (use Shizuku instead).",
                            "Gerät ist nicht gerootet — Root-Shell ist optional (nutze stattdessen Shizuku).",
                        )
                    }
                }
                id == AutomationPermissionId.WRITE_SECURE_SETTINGS -> {
                    scope.launch {
                        val res = AutomationRuntimeBridge.executePrivilegedCommand(
                            context = context,
                            command = "pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS",
                        )
                        if (res.succeeded) {
                            reportStatus(
                                "WRITE_SECURE_SETTINGS granted via ${res.usedMode.name}!",
                                "WRITE_SECURE_SETTINGS über ${res.usedMode.name} vergeben!",
                            )
                            onResult()
                        } else {
                            reportStatus(
                                "Requires Shizuku, Root, or ADB — expand 'How to grant?' below to copy the ADB command.",
                                "Benötigt Shizuku, Root oder ADB — klappe „Wie vergeben?“ unten auf, um den ADB-Befehl zu kopieren.",
                            )
                        }
                    }
                }
                id == AutomationPermissionId.POST_NOTIFICATIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
                id == AutomationPermissionId.LOCATION_WIFI_SSID -> {
                    runtimeLauncher.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    )
                }
                id == AutomationPermissionId.BACKGROUND_LOCATION && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    val hasFg = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                        PackageManager.PERMISSION_GRANTED
                    if (!hasFg) {
                        runtimeLauncher.launch(
                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                        )
                    } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                        runtimeLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
                    } else {
                        reportStatus(
                            "Open Permissions → Location → 'Allow all the time'.",
                            "Öffne Berechtigungen → Standort → „Immer zulassen“.",
                        )
                        openSettingsFallback(context, id)
                    }
                }
                id == AutomationPermissionId.ACTIVITY_RECOGNITION && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
                }
                id == AutomationPermissionId.BLUETOOTH_CONNECT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
                }
                id == AutomationPermissionId.BLUETOOTH_SCAN && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN))
                }
                id == AutomationPermissionId.CAMERA_TORCH -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                }
                id == AutomationPermissionId.CALENDAR -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR))
                }
                id == AutomationPermissionId.CONTACTS -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                }
                id == AutomationPermissionId.LOCAL_NETWORK && Build.VERSION.SDK_INT >= 36 -> {
                    runtimeLauncher.launch(arrayOf(PermissionsHealthInspector.PERMISSION_ACCESS_LOCAL_NETWORK))
                }
                id == AutomationPermissionId.TELEPHONY_CALL_SMS && BuildConfig.FULL_FLEET -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
                }
                id == AutomationPermissionId.SMS_RECEIVE_SEND && BuildConfig.FULL_FLEET -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS))
                }
                else -> openSettingsFallback(context, id)
            }
        }
    }
}

private fun openSettingsFallback(context: Context, id: AutomationPermissionId) {
    val intent = PermissionsHealthInspector.buildSettingsIntent(id, context.packageName)
    runCatching { context.startActivity(intent) }
}
