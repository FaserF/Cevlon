// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import app.flick.tv.settings.PixelOsLiveStatusProvider
import de.faserf.feature.privatedns.PrivateDnsTileController
import de.faserf.hamqtt.dnd.CevlonDndCoordinator
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsMode

enum class PhoneQuickToggleId {
    WIFI,
    BLUETOOTH,
    TORCH,
    DND,
    AUTO_ROTATE,
    PRIVATE_DNS,
    SYSTEM,
}

data class PhoneQuickToggleState(
    val wifiEnabled: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val flashlightOn: Boolean = false,
    val dndActive: Boolean = false,
    val autoRotateEnabled: Boolean = false,
    val privateDnsActive: Boolean = false,
)

data class PhoneQuickToggleResult(
    val state: PhoneQuickToggleState,
    val message: String = "",
)

/**
 * Reliable Android smartphone Quick Toggle controller.
 * - Single tap performs the real toggle (or opens Android's inline Panel where Android Q+ forbids direct mutation).
 * - Press-and-hold navigates directly to the corresponding Android System Settings screen.
 */
object PhoneQuickToggleController {
    private const val ACTION_ZEN_MODE_SETTINGS = "android.settings.ZEN_MODE_SETTINGS"
    private const val ACTION_CONNECTED_DEVICES = "android.settings.CONNECTED_DEVICES"
    private const val KEY_PRIVATE_DNS_MODE = "private_dns_mode"

    /** Pure prioritized Android Settings intent actions for press-and-hold (unit-testable). */
    fun resolveAndroidSettingsIntents(id: PhoneQuickToggleId): List<String> = when (id) {
        PhoneQuickToggleId.WIFI -> listOf(
            Settings.ACTION_WIFI_SETTINGS,
            Settings.ACTION_WIRELESS_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        PhoneQuickToggleId.BLUETOOTH -> listOf(
            Settings.ACTION_BLUETOOTH_SETTINGS,
            ACTION_CONNECTED_DEVICES,
            Settings.ACTION_SETTINGS,
        )
        PhoneQuickToggleId.TORCH -> listOf(
            Settings.ACTION_DISPLAY_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        PhoneQuickToggleId.DND -> listOf(
            ACTION_ZEN_MODE_SETTINGS,
            Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS,
            Settings.ACTION_SOUND_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        PhoneQuickToggleId.AUTO_ROTATE -> listOf(
            Settings.ACTION_DISPLAY_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        PhoneQuickToggleId.PRIVATE_DNS -> listOf(
            Settings.ACTION_WIRELESS_SETTINGS,
            Settings.ACTION_WIFI_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        PhoneQuickToggleId.SYSTEM -> listOf(Settings.ACTION_SETTINGS)
    }

    fun openAndroidSettings(context: Context, id: PhoneQuickToggleId): Boolean {
        val actions = resolveAndroidSettingsIntents(id)
        for (action in actions) {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launchIfResolvable(context, intent)) return true
        }
        return false
    }

    fun readLiveState(context: Context, currentTorchOn: Boolean = false): PhoneQuickToggleState {
        val cr = context.contentResolver
        val wifiOn = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.isWifiEnabled == true
        }.getOrDefault(false)
        val btOn = runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.isEnabled == true
        }.getOrDefault(false)
        val dndOn = runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
            filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }.getOrDefault(false)
        val autoRotate = runCatching {
            Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        }.getOrDefault(false)
        val dnsActive = runCatching {
            val mode = Settings.Global.getString(cr, KEY_PRIVATE_DNS_MODE).orEmpty()
            mode.isNotBlank() && !mode.equals("off", ignoreCase = true)
        }.getOrDefault(false)
        return PhoneQuickToggleState(
            wifiEnabled = wifiOn,
            bluetoothEnabled = btOn,
            flashlightOn = currentTorchOn,
            dndActive = dndOn,
            autoRotateEnabled = autoRotate,
            privateDnsActive = dnsActive,
        )
    }

    fun toggle(context: Context, id: PhoneQuickToggleId, current: PhoneQuickToggleState, german: Boolean): PhoneQuickToggleResult {
        val msg = when (id) {
            PhoneQuickToggleId.TORCH -> {
                val next = toggleTorch(context, current.flashlightOn)
                val label = if (next == current.flashlightOn) {
                    if (german) "Taschenlampe nicht verfügbar" else "Flashlight unavailable"
                } else ""
                return PhoneQuickToggleResult(readLiveState(context, next), label)
            }
            PhoneQuickToggleId.WIFI -> {
                val panel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                } else {
                    Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (!launchIfResolvable(context, panel)) openAndroidSettings(context, PhoneQuickToggleId.WIFI)
                ""
            }
            PhoneQuickToggleId.BLUETOOTH -> {
                if (!current.bluetoothEnabled) {
                    val enableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (!launchIfResolvable(context, enableIntent)) openAndroidSettings(context, PhoneQuickToggleId.BLUETOOTH)
                } else {
                    openAndroidSettings(context, PhoneQuickToggleId.BLUETOOTH)
                }
                ""
            }
            PhoneQuickToggleId.DND -> toggleDnd(context, current.dndActive, german)
            PhoneQuickToggleId.AUTO_ROTATE -> toggleAutoRotate(context, german)
            PhoneQuickToggleId.PRIVATE_DNS -> togglePrivateDns(context, german)
            PhoneQuickToggleId.SYSTEM -> {
                openAndroidSettings(context, PhoneQuickToggleId.SYSTEM)
                ""
            }
        }
        return PhoneQuickToggleResult(readLiveState(context, current.flashlightOn), msg)
    }

    private fun toggleTorch(context: Context, currentlyOn: Boolean): Boolean = runCatching {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return currentlyOn
        val camId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return currentlyOn
        cm.setTorchMode(camId, !currentlyOn)
        !currentlyOn
    }.getOrDefault(currentlyOn)

    private fun toggleDnd(context: Context, currentlyOn: Boolean, german: Boolean): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return if (german) "Nicht stören nicht verfügbar" else "DND unavailable"
        if (!nm.isNotificationPolicyAccessGranted) {
            launchIfResolvable(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                || openAndroidSettings(context, PhoneQuickToggleId.DND)
            return if (german) "Bitte einmalig 'Nicht stören'-Zugriff erlauben" else "Grant Do Not Disturb access once"
        }
        return runCatching {
            val next = if (currentlyOn) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY
            nm.setInterruptionFilter(next)
            if (CevlonDndCoordinator.isEnabled()) {
                CevlonDndCoordinator.applyOverride(if (currentlyOn) "off" else "on", originDeviceId = "quick_toggle")
            }
            ""
        }.getOrElse {
            openAndroidSettings(context, PhoneQuickToggleId.DND)
            if (german) "Nicht stören konnte nicht umgeschaltet werden" else "Could not toggle DND"
        }
    }

    private fun toggleAutoRotate(context: Context, german: Boolean): String {
        if (!Settings.System.canWrite(context)) {
            val manage = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!launchIfResolvable(context, manage)) openAndroidSettings(context, PhoneQuickToggleId.AUTO_ROTATE)
            return if (german) "Bitte 'Systemeinstellungen ändern' erlauben" else "Grant 'Modify system settings' once"
        }
        val ok = PixelOsLiveStatusProvider.toggleAutoRotate(context)
        return if (ok) "" else if (german) "Drehen konnte nicht umgeschaltet werden" else "Could not toggle auto-rotate"
    }

    private fun togglePrivateDns(context: Context, german: Boolean): String {
        val ctrl = PrivateDnsTileController.create(context)
        return when (val res = ctrl.toggleNext()) {
            is PrivateDnsApplyResult.Success -> {
                val modeLabel = when (res.state.mode) {
                    PrivateDnsMode.OFF -> if (german) "Aus" else "Off"
                    PrivateDnsMode.OPPORTUNISTIC -> "Auto"
                    PrivateDnsMode.HOSTNAME -> res.state.hostname.ifBlank { "On" }
                }
                "Private DNS: $modeLabel"
            }
            is PrivateDnsApplyResult.ElevationRequired -> {
                openAndroidSettings(context, PhoneQuickToggleId.PRIVATE_DNS)
                if (german) "Netzwerk-Einstellungen geöffnet (WRITE_SECURE_SETTINGS für 1-Tap)" else "Opened Network settings (grant WRITE_SECURE_SETTINGS for 1-tap)"
            }
            is PrivateDnsApplyResult.Failure -> res.error
        }
    }

    private fun launchIfResolvable(context: Context, intent: Intent): Boolean = runCatching {
        if (intent.resolveActivity(context.packageManager) == null) return false
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun showToastIfNotBlank(context: Context, msg: String) {
        if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
}
