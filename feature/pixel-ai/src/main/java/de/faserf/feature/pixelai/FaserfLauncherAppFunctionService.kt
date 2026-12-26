// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import android.app.Service
import android.app.appfunctions.AppFunctionException
import android.app.appfunctions.AppFunctionService
import android.app.appfunctions.ExecuteAppFunctionRequest
import android.app.appfunctions.ExecuteAppFunctionResponse
import android.app.appsearch.GenericDocument
import android.content.Intent
import android.content.pm.SigningInfo
import android.os.Binder
import android.os.CancellationSignal
import android.os.IBinder
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Android 16–18 native `AppFunctionService` invoked by the Default Digital Assistant /
 * OS Automation subsystem (`android.permission.BIND_APP_FUNCTION_SERVICE`).
 */
@RequiresApi(36)
class FaserfSystemAppFunctionService : AppFunctionService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onExecuteFunction(
        request: ExecuteAppFunctionRequest,
        callingPackage: String,
        callingPackageSigningInfo: SigningInfo,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException>,
    ) {
        val functionId = request.functionIdentifier
        val argsJson = genericDocumentToJson(request.parameters)
        val confirmed = request.extras.getBoolean(FaserfLauncherAppFunctionService.EXTRA_CONFIRMED, false)
        val job = serviceScope.launch {
            val result = LauncherAppFunctionsBridge.executeFunction(functionId, argsJson, confirmed)
            result.onSuccess { payload ->
                val doc = GenericDocument.Builder<GenericDocument.Builder<*>>(
                    "faserf_appfunctions",
                    functionId,
                    "AppFunctionResult",
                ).setPropertyString(ExecuteAppFunctionResponse.PROPERTY_RETURN_VALUE, payload).build()
                callback.onResult(ExecuteAppFunctionResponse(doc))
            }.onFailure { err ->
                val code = when (err) {
                    is NoSuchElementException -> AppFunctionException.ERROR_FUNCTION_NOT_FOUND
                    is IllegalArgumentException -> AppFunctionException.ERROR_INVALID_ARGUMENT
                    is SecurityException -> AppFunctionException.ERROR_DENIED
                    else -> AppFunctionException.ERROR_APP_UNKNOWN_ERROR
                }
                callback.onError(AppFunctionException(code, err.message ?: "AppFunction failed"))
            }
        }
        cancellationSignal.setOnCancelListener {
            job.cancel()
            callback.onError(AppFunctionException(AppFunctionException.ERROR_CANCELLED, "Cancelled"))
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun genericDocumentToJson(doc: GenericDocument): String {
        val out = JSONObject()
        for (name in doc.propertyNames) {
            when {
                doc.getPropertyString(name) != null -> out.put(name, doc.getPropertyString(name))
                doc.getPropertyBooleanArray(name)?.isNotEmpty() == true -> out.put(name, doc.getPropertyBoolean(name))
                doc.getPropertyLongArray(name)?.isNotEmpty() == true -> out.put(name, doc.getPropertyLong(name))
                doc.getPropertyDoubleArray(name)?.isNotEmpty() == true -> out.put(name, doc.getPropertyDouble(name))
            }
        }
        return out.toString()
    }
}

/**
 * In-process / intent-based bridge host kept for internal launcher actions and legacy callers
 * on API < 36.
 */
class FaserfLauncherAppFunctionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val binder = LocalBinder()

    inner class LocalBinder : Binder() {
        fun service(): FaserfLauncherAppFunctionService = this@FaserfLauncherAppFunctionService
        fun manifestJson(): String = LauncherAppFunctionsBridge.capabilityManifestJson()
        suspend fun execute(
            functionId: String,
            argsJson: String = "{}",
            confirmed: Boolean = false,
        ): Result<String> = LauncherAppFunctionsBridge.executeFunction(functionId, argsJson, confirmed)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXECUTE_FUNCTION) {
            val functionId = intent.getStringExtra(EXTRA_FUNCTION_ID).orEmpty()
            val argsJson = intent.getStringExtra(EXTRA_ARGS_JSON).orEmpty().ifBlank { "{}" }
            val confirmed = intent.getBooleanExtra(EXTRA_CONFIRMED, false)
            if (functionId.isNotBlank()) {
                serviceScope.launch {
                    val result = LauncherAppFunctionsBridge.executeFunction(functionId, argsJson, confirmed)
                    sendBroadcast(
                        Intent(ACTION_FUNCTION_RESULT).apply {
                            setPackage(packageName)
                            putExtra(EXTRA_FUNCTION_ID, functionId)
                            putExtra(EXTRA_OK, result.isSuccess)
                            putExtra(EXTRA_PAYLOAD, result.getOrElse { it.message ?: "AppFunction failed" })
                        },
                    )
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SERVICE = "android.app.appfunctions.AppFunctionService"
        const val ACTION_EXECUTE_FUNCTION = "de.faserf.pixelai.ACTION_EXECUTE_APP_FUNCTION"
        const val ACTION_FUNCTION_RESULT = "de.faserf.pixelai.ACTION_APP_FUNCTION_RESULT"
        const val EXTRA_FUNCTION_ID = "function_id"
        const val EXTRA_ARGS_JSON = "args_json"
        const val EXTRA_CONFIRMED = "confirmed"
        const val EXTRA_OK = "ok"
        const val EXTRA_PAYLOAD = "payload"

        fun manifestJson(): String = LauncherAppFunctionsBridge.capabilityManifestJson()

        suspend fun executeFromSystem(
            functionId: String,
            argsJson: String = "{}",
            confirmed: Boolean = false,
        ): Result<String> = LauncherAppFunctionsBridge.executeFunction(functionId, argsJson, confirmed)
    }
}
