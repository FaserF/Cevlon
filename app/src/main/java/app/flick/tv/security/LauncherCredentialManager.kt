// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.security

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPasswordOption
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

sealed interface CredentialSignInResult {
    data class Success(val displayName: String, val token: String? = null) : CredentialSignInResult
    data object Cancelled : CredentialSignInResult
    data class Unavailable(val reason: String) : CredentialSignInResult
    data class Failure(val reason: String) : CredentialSignInResult
}

/**
 * Android Credential Manager wrapper supporting Passkeys (WebAuthn `GetPublicKeyCredentialOption`)
 * and saved passwords against the Hub OIDC/WebAuthn endpoints.
 */
object LauncherCredentialManager {
    private const val TAG = "LauncherCredentialMgr"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    suspend fun signInWithPasskey(
        context: Context,
        configStore: EcosystemConfigStore,
    ): CredentialSignInResult {
        val cfg = configStore.current
        val hubBase = cfg.mediaHubPublicUrl.ifBlank { cfg.mediaHubUrl }.trim().trimEnd('/')
        if (hubBase.isBlank()) {
            return CredentialSignInResult.Unavailable("Configure Hub URL first")
        }
        val lower = hubBase.lowercase()
        val isLoopback = lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost")
        if (!lower.startsWith("https://") && !isLoopback) {
            return CredentialSignInResult.Unavailable("Passkey sign-in requires an HTTPS Hub URL")
        }
        val challengeJson = fetchWebAuthnOptions(hubBase)
            ?: return CredentialSignInResult.Unavailable("Passkey endpoint unavailable on $hubBase")

        val options = buildList {
            add(GetPublicKeyCredentialOption(requestJson = challengeJson))
            add(GetPasswordOption())
        }
        val request = GetCredentialRequest(options)
        val manager = CredentialManager.create(context)
        val response = try {
            manager.getCredential(context = context, request = request)
        } catch (_: GetCredentialCancellationException) {
            return CredentialSignInResult.Cancelled
        } catch (_: NoCredentialException) {
            return CredentialSignInResult.Unavailable("No passkey or saved credential found")
        } catch (err: GetCredentialException) {
            FaserfLogger.w(TAG, "Credential Manager getCredential failed", err)
            return CredentialSignInResult.Failure(err.message ?: "Passkey sign-in failed")
        } catch (err: Exception) {
            FaserfLogger.w(TAG, "Unexpected Credential Manager failure", err)
            return CredentialSignInResult.Failure(err.message ?: "Passkey sign-in failed")
        }

        return when (val cred = response.credential) {
            is PublicKeyCredential -> verifyPasskeyAssertion(hubBase, cred.authenticationResponseJson, configStore)
            is PasswordCredential -> exchangePasswordCredential(hubBase, cred.id, cred.password, configStore)
            is CustomCredential -> CredentialSignInResult.Unavailable("Unsupported credential type: ${cred.type}")
            else -> CredentialSignInResult.Unavailable("Unsupported credential response")
        }
    }

    private suspend fun fetchWebAuthnOptions(hubBase: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$hubBase/api/auth/webauthn/options")
                .post("{}".toRequestBody(JSON_MEDIA))
                .build()
            FaserfHttpPool.client(connectTimeoutMs = 5_000L, readTimeoutMs = 8_000L)
                .newCall(req)
                .execute()
                .use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    body.takeIf { it.isNotBlank() && it.trimStart().startsWith("{") }
                }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "WebAuthn options fetch failed: ${err.message}")
        }.getOrNull()
    }

    private suspend fun verifyPasskeyAssertion(
        hubBase: String,
        assertionJson: String,
        configStore: EcosystemConfigStore,
    ): CredentialSignInResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$hubBase/api/auth/webauthn/verify")
                .post(assertionJson.toRequestBody(JSON_MEDIA))
                .build()
            FaserfHttpPool.client(connectTimeoutMs = 5_000L, readTimeoutMs = 10_000L)
                .newCall(req)
                .execute()
                .use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@use CredentialSignInResult.Failure("Passkey verification rejected (HTTP ${resp.code})")
                    }
                    val obj = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                    val token = obj.optString("token").ifBlank { obj.optString("access_token") }.ifBlank { null }
                    val user = obj.optString("display_name").ifBlank { obj.optString("user", "Passkey User") }
                    if (token != null) {
                        configStore.update { cur -> cur.copy(mediaHubToken = token) }
                    }
                    CredentialSignInResult.Success(displayName = user, token = token)
                }
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Passkey verify request failed", err)
            CredentialSignInResult.Failure(err.message ?: "Passkey verification failed")
        }
    }

    private suspend fun exchangePasswordCredential(
        hubBase: String,
        username: String,
        password: String,
        configStore: EcosystemConfigStore,
    ): CredentialSignInResult = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("username", username)
                .put("password", password)
                .toString()
            val req = Request.Builder()
                .url("$hubBase/api/auth/login")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()
            FaserfHttpPool.client(connectTimeoutMs = 5_000L, readTimeoutMs = 10_000L)
                .newCall(req)
                .execute()
                .use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@use CredentialSignInResult.Failure("Credential sign-in rejected (HTTP ${resp.code})")
                    }
                    val obj = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                    val token = obj.optString("token").ifBlank { obj.optString("access_token") }.ifBlank { null }
                    val user = obj.optString("display_name").ifBlank { username }
                    if (token != null) {
                        configStore.update { cur -> cur.copy(mediaHubToken = token) }
                    }
                    CredentialSignInResult.Success(displayName = user, token = token)
                }
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Password credential login failed", err)
            CredentialSignInResult.Failure(err.message ?: "Credential sign-in failed")
        }
    }
}
