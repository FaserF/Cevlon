// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import de.faserf.common.FaserfLogger

/**
 * Enabled-SDK factory used when building with `-Pcevlon.enableGoogleHomeSdk=true`.
 * Supplies the live GMS `HomeClient` adapter hook alongside AppWidget & Matter commissioning support.
 */
object GoogleHomeSdkDriverFactory {
    const val IS_SDK_ENABLED = true

    fun create(
        context: Context,
        oauthClientId: String = "",
        sdkAdapter: GoogleHomeSdkAdapter? = null,
        gateway: GmsHomeClientGateway? = null,
    ): AndroidGoogleHomeSdkDriver {
        val resolvedAdapter = sdkAdapter ?: LiveHomeClientAdapterBridge(
            oauthClientId = oauthClientId,
            gateway = gateway ?: ReflectiveGmsHomeClientGateway(context),
        )
        FaserfLogger.i(
            "GoogleHomeSdk",
            "Initializing Google Home SDK driver (oauthConfigured=${oauthClientId.isNotBlank()}, sdkAvailable=${resolvedAdapter.isAvailable})",
        )
        return AndroidGoogleHomeSdkDriver(
            context = context,
            oauthClientId = oauthClientId,
            sdkAdapter = resolvedAdapter,
        )
    }
}

/**
 * Adapter bridge delegating to [GmsHomeClientGateway] (`Home.getClient` / `HomeClient`)
 * once the user configures an OAuth 2.0 client ID in Plugin Store and GMS Home APIs are available.
 */
internal class LiveHomeClientAdapterBridge(
    private val oauthClientId: String,
    private val gateway: GmsHomeClientGateway,
) : GoogleHomeSdkAdapter {
    override val isAvailable: Boolean
        get() = oauthClientId.isNotBlank() && gateway.isAvailable

    override suspend fun fetchSnapshot(): Result<GoogleHomeSnapshot> {
        if (oauthClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google OAuth 2.0 client ID not configured"))
        }
        if (!gateway.isAvailable) {
            return Result.failure(IllegalStateException("GMS HomeClient SDK is not available on this device"))
        }
        FaserfLogger.d("GoogleHomeSdk", "Requesting live HomeClient snapshot")
        return gateway.fetchSnapshot()
    }

    override suspend fun dispatchCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
        if (oauthClientId.isBlank()) {
            return GoogleHomeCommandResult(false, "Google OAuth 2.0 client ID required", command.deviceId, command.requestId)
        }
        if (!gateway.isAvailable) {
            return GoogleHomeCommandResult(false, "GMS HomeClient SDK unavailable", command.deviceId, command.requestId)
        }
        FaserfLogger.d("GoogleHomeSdk", "Dispatching HomeClient command ${command.traitName}.${command.command} -> ${command.deviceId}")
        return gateway.dispatchCommand(command)
    }

    override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
        if (oauthClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google OAuth 2.0 client ID not configured"))
        }
        if (!gateway.isAvailable) {
            return Result.failure(IllegalStateException("GMS HomeClient SDK unavailable"))
        }
        return gateway.createAutomation(draft)
    }
}
