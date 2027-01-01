// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import de.faserf.shorts.ShortProvider
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed encrypted session cookie vault for optional Instagram Reels and TikTok logins.
 * Falls back to an ephemeral in-memory AES-256-GCM store (never writes plaintext cookies to disk)
 * when Android Keystore is unavailable.
 */
class EncryptedProviderSessionVault(
    context: Context?,
    prefsOverride: SharedPreferences? = null,
) {
    private val prefs: SharedPreferences? = prefsOverride ?: requireNotNull(context).let { ctx ->
        runCatching {
            val masterKey = MasterKey.Builder(ctx.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                ctx.applicationContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "EncryptedSharedPreferences unavailable; using ephemeral in-memory AES-GCM vault: ${err.message}", err)
        }.getOrNull()
    }

    val isDegradedVault: Boolean = prefs == null

    fun saveCookies(provider: ShortProvider, cookieHeader: String) {
        if (provider == ShortProvider.YOUTUBE) return
        val k = keyFor(provider)
        val trimmed = cookieHeader.trim()
        if (prefs != null) {
            prefs.edit().putString(k, trimmed).apply()
        } else if (trimmed.isEmpty()) {
            memStore.remove(k)
        } else {
            memStore[k] = encryptInMemory(trimmed)
        }
    }

    fun getCookieHeader(provider: ShortProvider): String {
        if (provider == ShortProvider.YOUTUBE) return ""
        val k = keyFor(provider)
        if (prefs != null) return prefs.getString(k, "").orEmpty().trim()
        val packed = memStore[k] ?: return ""
        return decryptInMemory(packed).orEmpty().trim()
    }

    fun isAuthenticated(provider: ShortProvider): Boolean =
        getCookieHeader(provider).isNotBlank()

    fun clearProvider(provider: ShortProvider) {
        val k = keyFor(provider)
        if (prefs != null) {
            prefs.edit().remove(k).apply()
        } else {
            memStore.remove(k)
        }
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
        if (packed.size <= GCM_IV_BYTES + GCM_TAG_BITS / 8) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, memKey, GCMParameterSpec(GCM_TAG_BITS, packed, 0, GCM_IV_BYTES))
            String(cipher.doFinal(packed, GCM_IV_BYTES, packed.size - GCM_IV_BYTES), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            FaserfLogger.w(TAG, "Failed decrypting in-memory session cookie", e)
            null
        }
    }

    private fun keyFor(provider: ShortProvider): String = "cookies_${provider.id}"

    companion object {
        private const val TAG = "ShortsSessionVault"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val PREFS_NAME = "faserf_shorts_session_vault_enc"
        private val memStore = ConcurrentHashMap<String, ByteArray>()
        private val memRandom by lazy { SecureRandom() }
        private val memKey: SecretKey by lazy {
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        }
    }
}
