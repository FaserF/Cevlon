// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.wifi.WifiManager
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.ha.HaAssistClient
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.pixelai.DetectedSmartEntity
import de.faserf.pixelai.PixelTextClassifierBridge
import de.faserf.search.UserContextClassifier
import de.faserf.search.UserContextMode
import de.faserf.search.UserContextSignals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

data class InlineHaAssistUiState(
    val visible: Boolean = false,
    val transcript: String = "",
    val replyText: String? = null,
    val isProcessing: Boolean = false,
    val errorText: String? = null,
    val affectedEntities: List<String> = emptyList(),
    val conversationId: String? = null,
    val ttsEnabled: Boolean = false,
)

/**
 * Coordinates zero-battery passive [UserContextMode] detection, native inline Home Assistant
 * Assist execution (primary self-hosted voice/command interface), and Pixel TextClassifier hints.
 */
class PhoneContextAndAssistCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ecoCfgProvider: () -> FaserfRuntimeConfig,
) {
    var assistState by mutableStateOf(InlineHaAssistUiState())
        private set

    var detectedEntities by mutableStateOf<List<DetectedSmartEntity>>(emptyList())
        private set

    private val assistClient = HaAssistClient(
        baseUrlProvider = { ecoCfgProvider().haUrl },
        tokenProvider = { ecoCfgProvider().haToken },
    )

    fun detectCurrentContext(haEntities: List<HaLiveEntity> = emptyList()): UserContextMode {
        val tm = runCatching { context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull()
        val roaming = runCatching { tm?.isNetworkRoaming == true }.getOrDefault(false)
        val btMgr = runCatching { context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager }.getOrNull()
        val btNames = runCatching {
            @Suppress("MissingPermission")
            btMgr?.adapter?.bondedDevices?.mapNotNull { it.name }?.toSet().orEmpty()
        }.getOrDefault(emptySet())
        val wifiMgr = runCatching { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager }.getOrNull()
        val ssid = runCatching {
            @Suppress("DEPRECATION")
            wifiMgr?.connectionInfo?.ssid?.trim('"').orEmpty().takeUnless { it == "<unknown ssid>" }.orEmpty()
        }.getOrDefault("")
        val personZone = haEntities.firstOrNull { it.domain == "person" }?.state.orEmpty()
        return UserContextClassifier.classify(
            UserContextSignals(
                wifiSsid = ssid,
                haPersonZone = personZone,
                connectedBtNames = btNames,
                isRoaming = roaming,
                hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
            ),
        )
    }

    fun runHaAssist(text: String, german: Boolean = true) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!assistClient.isConfigured()) {
            assistState = InlineHaAssistUiState(
                visible = true,
                transcript = clean,
                errorText = if (german) "Home Assistant ist nicht konfiguriert." else "Home Assistant is not configured.",
            )
            return
        }
        val prevConv = assistState.conversationId
        assistState = assistState.copy(
            visible = true,
            transcript = clean,
            replyText = null,
            errorText = null,
            isProcessing = true,
            affectedEntities = emptyList(),
        )
        scope.launch {
            val reply = assistClient.runConversation(
                text = clean,
                conversationId = prevConv,
                language = if (german) "de" else "en",
            )
            assistState = assistState.copy(
                visible = true,
                isProcessing = false,
                replyText = if (reply.success) reply.speech.ifBlank { if (german) "Erledigt." else "Done." } else null,
                errorText = if (!reply.success) reply.error ?: (if (german) "Assist Fehler" else "Assist error") else null,
                affectedEntities = reply.affectedEntities,
                conversationId = reply.conversationId ?: prevConv,
            )
        }
    }

    fun toggleTts() {
        assistState = assistState.copy(ttsEnabled = !assistState.ttsEnabled)
    }

    fun dismissAssist() {
        assistState = InlineHaAssistUiState(ttsEnabled = assistState.ttsEnabled)
    }

    fun refreshSmartEntities(query: String) {
        if (query.trim().length < 4) {
            detectedEntities = emptyList()
            return
        }
        scope.launch {
            val found = withContext(Dispatchers.Default) {
                PixelTextClassifierBridge.classify(context, query)
            }
            detectedEntities = found
        }
    }
}
