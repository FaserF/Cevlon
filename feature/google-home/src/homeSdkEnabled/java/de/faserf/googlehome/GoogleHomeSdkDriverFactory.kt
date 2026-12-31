// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException

/**
 * Enabled-SDK factory used when building with `-Pcevlon.enableGoogleHomeSdk=true`.
 * Supplies the live GMS `HomeClient` adapter backed by Google Home APIs reflection binding
 * alongside AppWidget & Matter commissioning support.
 */
object GoogleHomeSdkDriverFactory {
    const val IS_SDK_ENABLED = true

    fun create(
        context: Context,
        oauthClientId: String = "",
        sdkAdapter: GoogleHomeSdkAdapter? = LiveHomeClientAdapterBridge(
            context = context.applicationContext ?: context,
            oauthClientId = oauthClientId,
        ),
    ): AndroidGoogleHomeSdkDriver {
        FaserfLogger.i(
            "GoogleHomeSdk",
            "Initializing Google Home SDK driver (oauthConfigured=${oauthClientId.isNotBlank()}, sdkAvailable=${sdkAdapter?.isAvailable == true})",
        )
        return AndroidGoogleHomeSdkDriver(
            context = context,
            oauthClientId = oauthClientId,
            sdkAdapter = sdkAdapter,
        )
    }
}

/**
 * Runtime contract for invoking Google Home `HomeClient` operations.
 * Separated so unit tests can verify snapshot mapping, command dispatch, and automation creation
 * without requiring the private `play-services-home-types` AAR on the classpath.
 */
internal interface HomeClientInvoker {
    val isClientPresent: Boolean
    suspend fun fetchStructures(): List<GoogleHomeStructure>
    suspend fun dispatchTraitCommand(command: GoogleHomeCommand): GoogleHomeCommandResult
    suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation>
}

/**
 * Adapter bridge isolating optional GMS `HomeClient` / `play-services-home-types` calls.
 * Fails loudly when OAuth 2.0 credentials or the Home SDK runtime are missing.
 */
internal class LiveHomeClientAdapterBridge(
    private val context: Context?,
    private val oauthClientId: String,
    private val invoker: HomeClientInvoker = ReflectiveHomeClientInvoker(context),
) : GoogleHomeSdkAdapter {
    override val isAvailable: Boolean
        get() = oauthClientId.isNotBlank() && invoker.isClientPresent

    override suspend fun fetchSnapshot(): Result<GoogleHomeSnapshot> {
        if (oauthClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google OAuth 2.0 client ID not configured"))
        }
        if (!invoker.isClientPresent) {
            return Result.failure(
                IllegalStateException("GMS HomeClient runtime library is not available in this build"),
            )
        }
        return try {
            val structures = invoker.fetchStructures()
            Result.success(
                GoogleHomeSnapshot(
                    structures = structures,
                    updatedAtMs = System.currentTimeMillis(),
                    sourceDeviceId = "gms-home-sdk",
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            FaserfLogger.w("GoogleHomeSdk", "HomeClient snapshot fetch failed", err)
            Result.failure(err)
        }
    }

    override suspend fun dispatchCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
        if (oauthClientId.isBlank()) {
            return GoogleHomeCommandResult(
                success = false,
                message = "Google OAuth 2.0 client ID required",
                deviceId = command.deviceId,
                requestId = command.requestId,
            )
        }
        if (!invoker.isClientPresent) {
            return GoogleHomeCommandResult(
                success = false,
                message = "GMS HomeClient runtime library is not available in this build",
                deviceId = command.deviceId,
                requestId = command.requestId,
            )
        }
        return try {
            invoker.dispatchTraitCommand(command)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            FaserfLogger.w("GoogleHomeSdk", "HomeClient command dispatch failed for ${command.deviceId}", err)
            GoogleHomeCommandResult(
                success = false,
                message = err.message ?: "HomeClient command failed",
                deviceId = command.deviceId,
                requestId = command.requestId,
            )
        }
    }

    override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
        if (oauthClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google OAuth 2.0 client ID not configured"))
        }
        if (!invoker.isClientPresent) {
            return Result.failure(
                IllegalStateException("GMS HomeClient runtime library is not available in this build"),
            )
        }
        if (!draft.isValid) {
            return Result.failure(IllegalArgumentException("Automation draft requires a name and at least one action"))
        }
        return try {
            invoker.createAutomation(draft)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            FaserfLogger.w("GoogleHomeSdk", "HomeClient automation creation failed", err)
            Result.failure(err)
        }
    }
}
