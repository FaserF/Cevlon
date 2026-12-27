// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.virtualapps.VirtualAppRegistry
import org.json.JSONArray
import org.json.JSONObject

/** Lists and launches built-in Virtual Apps via the `:8765` TV Companion server. */
internal object TvCompanionVirtualApps {
    fun appendVirtualApps(target: JSONArray) {
        VirtualAppRegistry.allApps.forEach { vapp ->
            target.put(
                JSONObject()
                    .put("package", vapp.virtualPackage)
                    .put("label", vapp.title)
                    .put("system", false)
                    .put("virtual", true)
                    .put("appId", vapp.id)
                    .put("deepLink", "faserf-app://${vapp.id}")
                    .put("version", "builtin"),
            )
        }
    }

    fun tryLaunchVirtualApp(context: Context, cleanPkg: String): JSONObject? {
        if (!cleanPkg.startsWith("de.faserf.virtual.") && !cleanPkg.startsWith("faserf-app://")) {
            return null
        }
        val uri = if (cleanPkg.startsWith("faserf-app://")) {
            cleanPkg
        } else {
            VirtualAppRegistry.allApps
                .firstOrNull { it.virtualPackage == cleanPkg }
                ?.let { "faserf-app://${it.id}" }
        } ?: return null

        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                .setPackage(context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            JSONObject().put("ok", true).put("package", cleanPkg).put("deepLink", uri)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", it.message ?: "Virtual app launch failed")
        }
    }
}
