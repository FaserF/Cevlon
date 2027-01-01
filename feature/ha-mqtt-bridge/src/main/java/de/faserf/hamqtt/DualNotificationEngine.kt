package de.faserf.hamqtt

import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.NotificationChannelRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dual Notification Engine (Smart TV-HUD + Android Notification Center):
 * Supports D-Pad quick-action ack syncing back to Hub (`/api/v1/chats/threads/{id}/actions`)
 * and MQTT/Telegram, expandable details toggle, and coalesced `×N` badge counts.
 */
class DualNotificationEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onActionCallback: (noticeId: String, actionId: String) -> Unit,
    private val hubBaseUrlProvider: () -> String = { "" },
    private val hubAuthTokenProvider: () -> String = { "" },
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val http = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
    private var activeOverlay: View? = null
    private var activeOverlayId: String = ""
    private var dismissRunnable: Runnable? = null

    init {
        FaserfNotificationChannelRegistry.registerAll(context, isGerman = NotificationUxHelpers.isGermanLocale())
    }

    fun dispatch(payload: JSONObject) {
        val dismissId = payload.optString("dismiss_id").trim()
        if (dismissId.isNotBlank()) {
            dismissById(dismissId)
            de.faserf.common.notify.LauncherNotificationHub.dismiss(dismissId, origin = de.faserf.notify.inbox.UnifiedNotificationInbox.ORIGIN_HUB)
            if (payload.optString("title").isBlank() && payload.optString("message").isBlank()) return
        }
        val id = payload.optString("replace_tag")
            .ifBlank { payload.optString("tag") }
            .ifBlank { payload.optString("id") }
            .ifBlank { "notice_${System.currentTimeMillis()}" }
        val threadId = payload.optString("thread_id").ifBlank { "sp_default_${payload.optString("topic").ifBlank { "smarthome" }}" }
        val title = payload.optString("title", "Hermes")
        val message = payload.optString("message", "")
        val details = payload.optString("expandable_details", "").trim()
        val occurrenceCount = payload.optInt("occurrence_count", 1).coerceAtLeast(1)
        val badge = payload.optString("badge").ifBlank { payload.optString("source_label") }.trim()
        val accentHex = payload.optString("accent_hex", if (payload.optString("triage_tier") == "urgent") "#F97316" else "#38BDF8").trim()
        val durationMs = (payload.optInt("duration_s", 8).coerceIn(2, 60)) * 1000L
        val position = payload.optString("position", "top_end")
        val mediaUrl = payload.optString("media_url").trim()
        val postSystem = payload.optBoolean("post_system_notification", true)
        de.faserf.common.notify.LauncherNotificationHub.ensureInitialized(context)
        val env = de.faserf.notify.NotificationEnvelope.fromJson(payload)
        de.faserf.common.notify.LauncherNotificationHub.upsert(env, origin = de.faserf.notify.inbox.UnifiedNotificationInbox.ORIGIN_HUB)
        val allowOverlay = de.faserf.common.notify.LauncherNotificationHub.shouldShowOverlay(env)
        val isDe = NotificationUxHelpers.isGermanLocale()
        val actions = parseActions(payload.optJSONArray("actions")).ifEmpty {
            listOf("fb:up" to "👍 OK", "fb:snooze_2h" to "⏰ 2h", "dismiss" to if (isDe) "Schließen" else "Dismiss")
        }

        val isTv = de.faserf.common.DeviceModeHelper.isTvHardware(context)
        val isCritical = env.triageTier == de.faserf.notify.TriageTier.CRITICAL || env.escalation?.requireAck == true
        val isUrgent = isCritical || env.triageTier == de.faserf.notify.TriageTier.URGENT
        val platform = if (isTv) {
            de.faserf.notify.NotificationSurfacePlatform.ANDROID_TV
        } else {
            de.faserf.notify.NotificationSurfacePlatform.ANDROID_MOBILE
        }
        val nativeDelivered = if (postSystem && (allowOverlay || !isTv)) {
            postSystemNotification(id, title, message, details, badge, env, payload.optString("channel"), actions)
        } else {
            false
        }
        val showCustom = allowOverlay &&
            Settings.canDrawOverlays(context) &&
            de.faserf.notify.NotificationSurfacePolicy.shouldUseCustomOverlay(
                platform = platform,
                nativeDelivered = nativeDelivered,
                isCriticalEscalation = isCritical,
            )
        if (showCustom) {
            showOverlay(id, threadId, title, message, details, occurrenceCount, badge, accentHex, mediaUrl, position, durationMs, actions, isTv = isTv, isUrgent = isUrgent)
        }
    }

    fun dismissById(noticeId: String) {
        if (noticeId.isBlank()) return
        runCatching {
            val activeGroup = nm.activeNotifications.firstOrNull { it.id == noticeId.hashCode() }?.notification?.group
            nm.cancel(noticeId.hashCode())
            if (!activeGroup.isNullOrBlank()) {
                de.faserf.notify.android.Android18StyleBuilder.cancelGroupSummaryIfOrphaned(context, activeGroup)
            }
            de.faserf.notify.android.Android18StyleBuilder.cancelGroupSummaryIfOrphaned(context, "hub_home_alerts")
            de.faserf.notify.android.Android18StyleBuilder.cancelGroupSummaryIfOrphaned(context, "hub_system_network")
        }
        mainHandler.post { if (activeOverlayId == noticeId) dismissOverlay() }
    }

    private fun parseAccentColor(hex: String): Int =
        runCatching { Color.parseColor(hex) }.getOrDefault(Color.parseColor("#38BDF8"))

    private fun postSystemNotification(
        noticeId: String,
        title: String,
        message: String,
        details: String,
        badge: String,
        envelope: de.faserf.notify.NotificationEnvelope,
        explicitChannel: String,
        actions: List<Pair<String, String>>,
    ): Boolean {
        val isDe = NotificationUxHelpers.isGermanLocale()
        val ch = FaserfNotificationChannelRegistry.ensureChannel(
            context,
            NotificationChannelRouter.resolve(envelope, explicitChannel),
            isGerman = isDe,
        )
        val groupKey = "hub_$ch"
        val groupTitle = NotificationChannelRouter.groupTitleForChannel(ch, isGerman = isDe)
        val priority = when (FaserfNotificationChannelRegistry.specFor(ch)?.importance) {
            NotificationManager.IMPORTANCE_HIGH -> NotificationCompat.PRIORITY_HIGH
            NotificationManager.IMPORTANCE_LOW -> NotificationCompat.PRIORITY_LOW
            NotificationManager.IMPORTANCE_MIN -> NotificationCompat.PRIORITY_MIN
            else -> NotificationCompat.PRIORITY_DEFAULT
        }
        val body = message.ifBlank { details }
        val expanded = if (details.isNotBlank() && details != message) "$body\n\n$details".trim() else body
        val baseReqCode = noticeId.hashCode()
        val openPi = NotificationUxHelpers.deepLinkIntent(context, "faserf-app://ai-notifications", baseReqCode)
        val builder = NotificationCompat.Builder(context, ch)
            .setSmallIcon(NotificationUxHelpers.resolveCategoryIcon(context, envelope.topic.ifBlank { ch }))
            .setContentTitle(title.ifBlank { badge.ifBlank { "Smart Home" } })
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .setContentIntent(openPi)
            .setGroup(groupKey)
            .setPriority(priority)
            .setAutoCancel(true)
        if (badge.isNotBlank()) builder.setSubText(badge)
        var addedActions = 0
        if (envelope.cameraEntityId.isNotBlank()) {
            val camUri = "faserf-app://camera?entity=${android.net.Uri.encode(envelope.cameraEntityId)}"
            builder.addAction(0, if (isDe) "Kamera" else "Live Camera", NotificationUxHelpers.deepLinkIntent(context, camUri, baseReqCode + 1))
            addedActions++
        }
        actions.asSequence()
            .filter { (actId, _) -> actId.isNotBlank() && !actId.equals("dismiss", ignoreCase = true) }
            .take((2 - addedActions).coerceAtLeast(0))
            .forEachIndexed { idx, (actId, label) ->
                val uri = "faserf-app://ai-notifications?notice_id=${android.net.Uri.encode(noticeId)}&action=${android.net.Uri.encode(actId)}"
                builder.addAction(0, label.ifBlank { actId }, NotificationUxHelpers.deepLinkIntent(context, uri, baseReqCode + 2 + idx))
            }
        val posted = runCatching {
            nm.notify(noticeId.hashCode(), builder.build())
            val activeChildren = nm.activeNotifications.count { sbn ->
                sbn.notification.group == groupKey &&
                    (sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) == 0
            }
            if (activeChildren >= 2) {
                de.faserf.notify.android.Android18StyleBuilder.postGroupSummary(context, ch, groupKey, groupTitle)
            }
            true
        }.getOrDefault(false)
        return posted
    }

    private fun syncActionToHub(threadId: String, noticeId: String, actionId: String) {
        val base = hubBaseUrlProvider().trimEnd('/')
        if (base.isBlank() || actionId == "dismiss") return
        scope.launch(Dispatchers.IO) {
            val body = JSONObject()
                .put("message_id", noticeId)
                .put("action_id", actionId)
                .put("resolved_by", "android-tv-hud")
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val reqBuilder = Request.Builder()
                .url("$base/api/v1/chats/threads/${android.net.Uri.encode(threadId)}/actions")
                .post(body)
            val token = hubAuthTokenProvider().trim()
            if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
            runCatching { http.newCall(reqBuilder.build()).execute().close() }
        }
    }

    private fun isTextInputActive(): Boolean {
        if (LauncherAccessibilityService.isInputFocused) return true
        if (LauncherAccessibilityService.instance != null) return false
        return runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.isAcceptingText == true
        }.getOrDefault(false)
    }

    private fun showOverlay(
        id: String,
        threadId: String,
        title: String,
        message: String,
        details: String,
        occurrenceCount: Int,
        badge: String,
        accentHex: String,
        mediaUrl: String,
        position: String,
        durationMs: Long,
        actions: List<Pair<String, String>>,
        isTv: Boolean,
        isUrgent: Boolean,
    ) {
        val accentColor = parseAccentColor(accentHex)
        val borderColor = Color.argb(175, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        val inputFocused = isTextInputActive()
        val suppressFocus = shouldSuppressFocusSteal(isTv = isTv, inputFocused = inputFocused, isUrgent = isUrgent)
        mainHandler.post {
            dismissOverlay()
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(28, 22, 28, 22)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#EB0B1220"))
                    cornerRadius = 24f
                    setStroke(3, borderColor)
                }
            }
            val headerRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            if (badge.isNotBlank()) {
                headerRow.addView(buildPill(badge.uppercase(), accentColor))
            }
            if (occurrenceCount > 1) {
                headerRow.addView(buildPill("×$occurrenceCount", Color.parseColor("#FBBF24")))
            }
            if (headerRow.childCount > 0) card.addView(headerRow)

            card.addView(TextView(context).apply { text = title; setTextColor(Color.WHITE); textSize = 18f })
            if (message.isNotBlank()) {
                card.addView(TextView(context).apply { text = message; setTextColor(Color.parseColor("#CBD5E1")); textSize = 14f; setPadding(0, 6, 0, 0) })
            }
            if (details.isNotBlank()) {
                val detailView = TextView(context).apply {
                    text = details
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 12f
                    visibility = View.GONE
                    setPadding(0, 8, 0, 0)
                }
                val toggleBtn = Button(context).apply {
                    text = "Details anzeigen"
                    isFocusable = true
                    isAllCaps = false
                    setTextColor(accentColor)
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener {
                        detailView.visibility = if (detailView.visibility == View.GONE) View.VISIBLE else View.GONE
                        text = if (detailView.visibility == View.VISIBLE) "Details ausblenden" else "Details anzeigen"
                    }
                }
                card.addView(toggleBtn)
                card.addView(detailView)
            }
            if (mediaUrl.isNotBlank() && (mediaUrl.startsWith("http://") || mediaUrl.startsWith("https://"))) {
                val img = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(420, 236).apply { topMargin = 14 }
                }
                card.addView(img)
                loadSnapshotInto(mediaUrl, img, id)
            }
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = 14 }
            }
            actions.take(3).forEachIndexed { idx, (actionId, label) ->
                val btn = Button(context).apply {
                    text = label
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    setPadding(24, 8, 24, 8)
                    background = GradientDrawable().apply {
                        setColor(Color.argb(64, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                        cornerRadius = 99f
                        setStroke(2, borderColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 12 }
                    setOnClickListener {
                        onActionCallback(id, actionId)
                        syncActionToHub(threadId, id, actionId)
                        dismissOverlay()
                    }
                }
                btnRow.addView(btn)
                if (idx == 0 && !suppressFocus) btn.requestFocus()
            }
            card.addView(btnRow)

            val gravity = when (position.lowercase()) {
                "top_start" -> Gravity.TOP or Gravity.START
                "bottom_end" -> Gravity.BOTTOM or Gravity.END
                "bottom_start" -> Gravity.BOTTOM or Gravity.START
                "center" -> Gravity.CENTER
                else -> Gravity.TOP or Gravity.END
            }
            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                resolveOverlayFlags(isTv = isTv, inputFocused = inputFocused, isUrgent = isUrgent),
                PixelFormat.TRANSLUCENT,
            ).apply { this.gravity = gravity; x = 40; y = 40 }
            runCatching {
                wm.addView(card, lp)
                activeOverlay = card
                activeOverlayId = id
                dismissRunnable = Runnable { dismissOverlay() }.also { mainHandler.postDelayed(it, durationMs) }
            }
        }
    }

    private fun buildPill(label: String, color: Int): TextView = TextView(context).apply {
        text = label
        setTextColor(color)
        textSize = 11f
        setPadding(16, 4, 16, 4)
        background = GradientDrawable().apply {
            setColor(Color.argb(46, Color.red(color), Color.green(color), Color.blue(color)))
            cornerRadius = 99f
        }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = 8; rightMargin = 8 }
    }

    private fun loadSnapshotInto(url: String, target: ImageView, noticeId: String) {
        scope.launch(Dispatchers.IO) {
            if (activeOverlayId != noticeId) return@launch
            val bmp: Bitmap? = runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val stream = resp.body?.byteStream() ?: return@use null
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = stream.read(chunk)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_SNAPSHOT_BYTES) return@use null
                        buf.write(chunk, 0, n)
                    }
                    val bytes = buf.toByteArray()
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    var sample = 1
                    while (opts.outWidth / sample > 840 || opts.outHeight / sample > 472) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main) {
                if (activeOverlayId == noticeId && target.isAttachedToWindow) target.setImageBitmap(bmp)
                else bmp.recycle()
            }
        }
    }

    private fun parseActions(arr: JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { obj.optString("action") }
                val label = obj.optString("label").ifBlank { obj.optString("title").ifBlank { id } }
                if (id.isNotBlank()) add(id to label)
            }
        }
    }

    fun dismissOverlay() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        activeOverlay?.let { view -> runCatching { wm.removeViewImmediate(view) } }
        activeOverlay = null
        activeOverlayId = ""
    }

    companion object {
        private const val MAX_SNAPSHOT_BYTES = 4 * 1024 * 1024
        const val CHANNEL_ALERTS = FaserfNotificationChannelRegistry.CH_HA_ALERTS
        const val CHANNEL_UPDATES = FaserfNotificationChannelRegistry.CH_SYS_UPDATES

        fun shouldSuppressFocusSteal(
            isTv: Boolean,
            inputFocused: Boolean,
            isUrgent: Boolean,
        ): Boolean = !isTv || inputFocused || !isUrgent

        fun resolveOverlayFlags(
            isTv: Boolean,
            inputFocused: Boolean,
            isUrgent: Boolean,
        ): Int {
            var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (shouldSuppressFocusSteal(isTv = isTv, inputFocused = inputFocused, isUrgent = isUrgent)) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            return flags
        }
    }
}
