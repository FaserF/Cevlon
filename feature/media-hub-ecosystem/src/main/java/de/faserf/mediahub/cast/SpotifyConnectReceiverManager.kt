// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.cast

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import com.spotify.connectstate.Connect
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.MusicCredentialVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.gianlu.librespot.ZeroconfServer
import xyz.gianlu.librespot.audio.MetadataWrapper
import xyz.gianlu.librespot.audio.decoders.AudioQuality
import xyz.gianlu.librespot.core.Session
import xyz.gianlu.librespot.metadata.PlayableId
import xyz.gianlu.librespot.player.Player
import xyz.gianlu.librespot.player.PlayerConfiguration
import java.io.File
import java.security.SecureRandom

/** Live state exposed by the embedded on-device Spotify Connect receiver. */
data class SpotifyConnectState(
    val enabled: Boolean = true,
    val running: Boolean = false,
    val deviceName: String = "",
    val deviceType: String = "TV",
    val connectedUser: String = "",
    val isPlaying: Boolean = false,
    val trackTitle: String = "",
    val trackArtist: String = "",
    val trackAlbum: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val disabledByFreeTier: Boolean = false,
    val lastError: String = "",
)

/**
 * Hardened on-device Spotify Connect receiver (`librespot-java`):
 * - Migrates & securely overwrites/deletes any legacy plaintext `spotify-connect-creds.json`.
 * - Seals credentials inside Keystore-encrypted [MusicCredentialVault].
 * - Automatically stays disabled when [FreeTierContentPolicy] detects a Spotify Free account.
 * - Mirrors live track metadata & play/pause state from [Player.EventsListener].
 */
class SpotifyConnectReceiverManager(
    private val context: Context,
    private val deviceNameProvider: () -> String,
    private val vaultProvider: () -> MusicCredentialVault = { MusicCredentialVault.forContext(context) },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyCredsFile = File(context.applicationContext.filesDir, "spotify-connect-creds.json")
    private var activeTempCredsFile: File? = null

    private val _state = MutableStateFlow(
        SpotifyConnectState(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            deviceName = resolveDeviceName(),
            deviceType = resolveDeviceType().name,
        ),
    )
    val state: StateFlow<SpotifyConnectState> = _state.asStateFlow()

    @Volatile private var server: ZeroconfServer? = null
    @Volatile private var player: Player? = null

    init {
        migrateLegacyPlaintextCreds()
    }

    /** Migrates legacy plaintext credentials into [MusicCredentialVault] and securely wipes disk file. */
    internal fun migrateLegacyPlaintextCreds(): Boolean {
        if (!legacyCredsFile.isFile) return false
        return runCatching {
            val raw = legacyCredsFile.readText(Charsets.UTF_8).trim()
            if (raw.isNotEmpty() && vaultProvider().readLibrespotCredsBlob().isNullOrBlank()) {
                vaultProvider().saveLibrespotCredsBlob(raw)
            }
            secureDelete(legacyCredsFile)
            true
        }.onFailure { FaserfLogger.w(TAG, "Legacy Spotify Connect creds migration failed", it) }.getOrDefault(false)
    }

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _state.value = _state.value.copy(enabled = enabled)
        if (enabled) start() else stop()
    }

    fun start() {
        if (!isEnabled() || server != null) return
        val vault = vaultProvider()
        val spSession = vault.readSpotify()
        if (spSession != null && !FreeTierContentPolicy.shouldEnableSpotifyConnectReceiver(spSession.effectiveTier)) {
            if (spSession.effectiveTier == de.faserf.mediacore.auth.AccountTier.FREE) {
                _state.value = _state.value.copy(running = false, disabledByFreeTier = true, lastError = "")
                FaserfLogger.i(TAG, "Spotify Connect receiver skipped: Spotify Free tier detected")
                return
            }
        }
        scope.launch {
            runCatching {
                migrateLegacyPlaintextCreds()
                val devName = resolveDeviceName()
                val devType = resolveDeviceType()
                val tempFile = createEphemeralCredsFile(vault.readLibrespotCredsBlob())
                activeTempCredsFile = tempFile

                val sessionCfg = Session.Configuration.Builder()
                    .setStoreCredentials(true)
                    .setStoredCredentialsFile(tempFile)
                    .setCacheEnabled(false)
                    .build()
                val playerCfg = PlayerConfiguration.Builder()
                    .setOutput(PlayerConfiguration.AudioOutput.CUSTOM)
                    .setOutputClass(AndroidAudioTrackSink::class.java.name)
                    .setPreferredQuality(AudioQuality.VERY_HIGH)
                    .setEnableNormalisation(true)
                    .setVolumeSteps(64)
                    .build()

                val zc = ZeroconfServer.Builder(sessionCfg)
                    .setDeviceName(devName)
                    .setDeviceType(devType)
                    .setPreferredLocale("en")
                    .create()

                zc.addSessionListener(object : ZeroconfServer.SessionListener {
                    override fun sessionClosing(session: Session) {
                        sealAndWipeTempCreds(vault)
                        player?.close()
                        player = null
                        _state.value = _state.value.copy(connectedUser = "", isPlaying = false)
                    }

                    override fun sessionChanged(session: Session) {
                        sealAndWipeTempCreds(vault)
                        val newPlayer = runCatching { Player(playerCfg, session) }.getOrNull()
                        newPlayer?.addEventsListener(createPlayerEventsListener())
                        player?.close()
                        player = newPlayer
                        _state.value = _state.value.copy(
                            connectedUser = session.username().orEmpty(),
                            disabledByFreeTier = false,
                            lastError = "",
                        )
                    }
                })

                server = zc
                _state.value = _state.value.copy(
                    enabled = true,
                    running = true,
                    disabledByFreeTier = false,
                    deviceName = devName,
                    deviceType = devType.name,
                )
                FaserfLogger.i(TAG, "Spotify Connect receiver started as '$devName' (${devType.name})")
            }.onFailure { ex ->
                sealAndWipeTempCreds(vault)
                FaserfLogger.w(TAG, "Spotify Connect receiver failed to start", ex)
                _state.value = _state.value.copy(running = false, lastError = ex.message.orEmpty())
            }
        }
    }

    private fun createPlayerEventsListener() = object : Player.EventsListener {
        override fun onContextChanged(player: Player, newUri: String) = Unit
        override fun onTrackChanged(player: Player, id: PlayableId, metadata: MetadataWrapper?, userInitiated: Boolean) {
            updateMetadata(metadata)
        }
        override fun onMetadataAvailable(player: Player, metadata: MetadataWrapper) {
            updateMetadata(metadata)
        }
        override fun onPlaybackEnded(player: Player) {
            _state.value = _state.value.copy(isPlaying = false, positionMs = _state.value.durationMs)
        }
        override fun onPlaybackPaused(player: Player, trackTime: Long) {
            _state.value = _state.value.copy(isPlaying = false, positionMs = trackTime.coerceAtLeast(0L))
        }
        override fun onPlaybackResumed(player: Player, trackTime: Long) {
            _state.value = _state.value.copy(isPlaying = true, positionMs = trackTime.coerceAtLeast(0L))
        }
        override fun onTrackSeeked(player: Player, trackTime: Long) {
            _state.value = _state.value.copy(positionMs = trackTime.coerceAtLeast(0L))
        }
        override fun onPlaybackFailed(player: Player, e: Exception) {
            _state.value = _state.value.copy(isPlaying = false, lastError = e.message.orEmpty())
        }
        override fun onPlaybackHaltStateChanged(player: Player, halted: Boolean, trackTime: Long) {
            _state.value = _state.value.copy(isPlaying = !halted, positionMs = trackTime.coerceAtLeast(0L))
        }
        override fun onInactiveSession(player: Player, timeout: Boolean) {
            _state.value = _state.value.copy(isPlaying = false)
        }
        override fun onVolumeChanged(player: Player, volume: Float) = Unit
        override fun onPanicState(player: Player) {
            _state.value = _state.value.copy(isPlaying = false, lastError = "Spotify Connect panic state")
        }
        override fun onStartedLoading(player: Player) = Unit
        override fun onFinishedLoading(player: Player) = Unit
    }

    private fun updateMetadata(metadata: MetadataWrapper?) {
        if (metadata == null) return
        _state.value = _state.value.copy(
            trackTitle = metadata.name.orEmpty(),
            trackArtist = metadata.artist.orEmpty(),
            trackAlbum = metadata.albumName.orEmpty(),
            durationMs = metadata.duration().toLong().coerceAtLeast(0L),
        )
    }

    private fun createEphemeralCredsFile(existingBlob: String?): File {
        val f = File.createTempFile("sc_ephemeral_", ".json", context.applicationContext.cacheDir)
        f.setReadable(false, false); f.setReadable(true, true)
        f.setWritable(false, false); f.setWritable(true, true)
        if (!existingBlob.isNullOrBlank()) f.writeText(existingBlob, Charsets.UTF_8)
        return f
    }

    private fun sealAndWipeTempCreds(vault: MusicCredentialVault) {
        val f = activeTempCredsFile ?: return
        runCatching {
            if (f.isFile) {
                val raw = f.readText(Charsets.UTF_8).trim()
                if (raw.isNotEmpty()) vault.saveLibrespotCredsBlob(raw)
                secureDelete(f)
            }
        }
        activeTempCredsFile = null
    }

    private fun secureDelete(file: File) {
        runCatching {
            if (!file.exists()) return
            val len = file.length().toInt().coerceIn(0, 64 * 1024)
            if (len > 0) {
                val noise = ByteArray(len).also { SecureRandom().nextBytes(it) }
                file.writeBytes(noise)
            }
            file.delete()
        }
    }

    fun stop() {
        val oldPlayer = player
        val oldServer = server
        player = null
        server = null
        scope.launch {
            sealAndWipeTempCreds(vaultProvider())
            runCatching { oldPlayer?.close() }
            runCatching { oldServer?.close() }
            _state.value = _state.value.copy(running = false, connectedUser = "", isPlaying = false)
        }
    }

    fun disconnectSession() {
        scope.launch {
            runCatching { player?.close() }
            player = null
            vaultProvider().clearLibrespotCredsBlob()
            activeTempCredsFile?.let(::secureDelete)
            activeTempCredsFile = null
            if (legacyCredsFile.isFile) secureDelete(legacyCredsFile)
            _state.value = _state.value.copy(connectedUser = "", isPlaying = false, trackTitle = "", trackArtist = "")
        }
    }

    internal fun resolveDeviceName(): String =
        deviceNameProvider().trim().ifBlank { de.faserf.common.ProjectIdentityDefaults.DISPLAY_NAME }

    internal fun resolveDeviceType(): Connect.DeviceType {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
            Connect.DeviceType.TV
        } else {
            Connect.DeviceType.SMARTPHONE
        }
    }

    companion object {
        private const val TAG = "SpotifyConnect"
        private const val PREFS_NAME = "faserf_spotify_connect_prefs"
        private const val KEY_ENABLED = "spotify_connect_enabled"

        @Volatile private var shared: SpotifyConnectReceiverManager? = null

        fun get(
            context: Context,
            deviceNameProvider: () -> String = { de.faserf.common.ProjectIdentityDefaults.DISPLAY_NAME },
        ): SpotifyConnectReceiverManager = shared ?: synchronized(this) {
            shared ?: SpotifyConnectReceiverManager(context.applicationContext, deviceNameProvider).also { shared = it }
        }
    }
}
