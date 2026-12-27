// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Dual-Context Smart Entry mode for Android 18 Beta phones:
 * - [SYSTEM_HOME]: launched via CATEGORY_HOME or active default home role -> clean wallpaper + dock + drawer + live status pill.
 * - [APP_HUB]: launched as a regular app from another launcher -> opens directly into the 4-tab Hub (`Home · Media · Control · Apps`).
 */
enum class PhoneEntryMode {
    SYSTEM_HOME,
    APP_HUB,
}

fun resolvePhoneEntryMode(
    launchedAsHomeCategory: Boolean,
    isDefaultHomeRoleHeld: Boolean,
): PhoneEntryMode =
    if (launchedAsHomeCategory || isDefaultHomeRoleHeld) {
        PhoneEntryMode.SYSTEM_HOME
    } else {
        PhoneEntryMode.APP_HUB
    }

fun detectPhoneEntryMode(context: Context, intent: Intent?): PhoneEntryMode {
    val launchedAsHome = intent?.hasCategory(Intent.CATEGORY_HOME) == true
    val isDefaultHome = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roleManager = context.getSystemService(RoleManager::class.java)
        roleManager?.isRoleHeld(RoleManager.ROLE_HOME) == true
    } else {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        resolved?.activityInfo?.packageName == context.packageName
    }
    return resolvePhoneEntryMode(launchedAsHome, isDefaultHome)
}
