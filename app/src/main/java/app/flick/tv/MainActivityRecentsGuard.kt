// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Activity
import android.app.ActivityManager
import android.content.Context

/**
 * Ensures the launcher root task is always excluded from Android Recents across API 21–37,
 * even when brought to the front via an explicit internal intent instead of `CATEGORY_HOME`.
 */
internal fun excludeLauncherTaskFromRecents(activity: Activity) {
    runCatching {
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val tasks = am.appTasks ?: return
        val target = tasks.firstOrNull { task ->
            runCatching { task.taskInfo?.taskId == activity.taskId }.getOrDefault(false)
        } ?: tasks.singleOrNull()
        target?.setExcludeFromRecents(true)
    }
}
