package de.faserf.pluginstore

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import de.faserf.plugin.PluginSecretVault
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android [PluginSecretVault] backed by `EncryptedSharedPreferences` (`AES256_SIV` / `AES256_GCM`).
 * When Android Keystore is unavailable, degrades to an ephemeral in-memory AES-256-GCM store
 * (never writes plaintext secrets to disk) and sets [isDegradedVault] to `true`.
 */
class AndroidPluginSecretVault private constructor(
    private val prefs: SharedPreferences?,
    val isDegradedVault: Boolean,
) : PluginSecretVault {
    private val memStore = ConcurrentHashMap<String, ByteArray>()
    private val memRandom by lazy { SecureRandom() }
    private val memKey: SecretKey by lazy {
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    constructor(prefs: SharedPreferences) : this(prefs = prefs, isDegradedVault = false)

    constructor(
        context: Context,
        prefsName: String = DEFAULT_PREFS_NAME,
    ) : this(createEncryptedPrefsOrNull(context.applicationContext, prefsName), marker = Unit)

    private constructor(encrypted: SharedPreferences?, @Suppress("UNUSED_PARAMETER") marker: Unit) : this(
        prefs = encrypted,
        isDegradedVault = encrypted == null,
    )

    override fun getSecret(slug: String, key: String): String? {
        val sk = storageKey(slug, key)
        if (prefs != null) return prefs.getString(sk, null)?.takeIf { it.isNotEmpty() }
        val packed = memStore[sk] ?: return null
        return decryptInMemory(packed)?.takeIf { it.isNotEmpty() }
    }

    override fun putSecret(slug: String, key: String, value: String) {
        if (value.isEmpty()) {
            removeSecret(slug, key)
            return
        }
        val sk = storageKey(slug, key)
        if (prefs != null) {
            prefs.edit().putString(sk, value).apply()
        } else {
            memStore[sk] = encryptInMemory(value)
        }
    }

    override fun removeSecret(slug: String, key: String) {
        val sk = storageKey(slug, key)
        if (prefs != null) {
            prefs.edit().remove(sk).apply()
        } else {
            memStore.remove(sk)
        }
    }

    override fun listSecretKeys(slug: String): Set<String> {
        val prefix = "${slug.trim()}::"
        val keys = prefs?.all?.keys ?: memStore.keys
        return keys
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .toSet()
    }

    private fun encryptInMemory(plaintext: String): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES).also { memRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, memKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return ByteArray(iv.size + ct.size).also { out ->
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ct, 0, out, iv.size, ct.size)
        }
    }

    private fun decryptInMemory(packed: ByteArray): String? {
        if (packed.size <= GCM_IV_BYTES) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, memKey, GCMParameterSpec(GCM_TAG_BITS, packed, 0, GCM_IV_BYTES))
            String(cipher.doFinal(packed, GCM_IV_BYTES, packed.size - GCM_IV_BYTES), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            FaserfLogger.w(TAG, "Failed decrypting in-memory vault entry", e)
            null
        }
    }

    private fun storageKey(slug: String, key: String): String = "${slug.trim()}::${key.trim()}"

    companion object {
        private const val TAG = "PluginSecretVault"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        const val DEFAULT_PREFS_NAME = "faserf_plugin_secrets_secure"

        private fun createEncryptedPrefsOrNull(context: Context, prefsName: String): SharedPreferences? {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    prefsName,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            } catch (e: GeneralSecurityException) {
                logDegraded(e)
            } catch (e: IOException) {
                logDegraded(e)
            } catch (e: RuntimeException) {
                logDegraded(e)
            }
        }

        private fun logDegraded(cause: Throwable): SharedPreferences? {
            FaserfLogger.w(TAG, "EncryptedSharedPreferences unavailable; using ephemeral in-memory AES-GCM vault", cause)
            return null
        }
    }
}
