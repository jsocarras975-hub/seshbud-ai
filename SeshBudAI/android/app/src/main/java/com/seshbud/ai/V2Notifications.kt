package com.seshbud.ai

/**
 * 2.0.0 notifications, reminders, widget:
 * - persistent sesh / edible notification with chronometer + Log dose /
 *   End sesh actions (BroadcastReceiver, works with the app closed)
 * - Glance widgets / QS tiles / Wear sync live in Widgets.kt,
 *   Tiles.kt, WearPhoneSync.kt (chunk 3)
 * - hydration / wind-down / check-in reminders via AlarmManager
 * Discreet mode makes every title/text generic ("Daily Notes").
 */

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal const val SESH_NOTIF_ID = 2001
internal const val EDIBLE_NOTIF_ID = 2002
internal const val REMINDER_NOTIF_ID = 2003
internal const val REMINDER_WIND_DOWN_ID = 2004
internal const val REMINDER_CHECKIN_ID = 2005
internal const val REMINDER_EDIBLE_DONE_ID = 2006
private const val CHANNEL_SESH = "seshbud_sesh"
private const val CHANNEL_REMINDERS = "seshbud_reminders"
private val quickHttp = okhttp3.OkHttpClient.Builder()
    .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
    .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
    .writeTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
    .callTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
    .build()

internal fun ensureV2Channels(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    try {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SESH, "Active timer",
                NotificationManager.IMPORTANCE_LOW).apply {
                description = "Ongoing timer notifications"
            })
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, "Reminders",
                NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Scheduled reminders and check-ins"
            })
    } catch (_: Exception) { /* best-effort */ }
}

private fun openAppIntent(context: Context, quickAction: String?, requestCode: Int): PendingIntent {
    // MainActivity stays always enabled even in discreet mode (only launcher
    // aliases swap), so targeting MainActivity directly never breaks.
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        if (quickAction != null) putExtra("quick_action", quickAction)
    }
    return PendingIntent.getActivity(
        context, requestCode, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

private fun receiverIntent(
    context: Context, action: String, requestCode: Int,
    extras: Map<String, String> = emptyMap()
): PendingIntent {
    val intent = Intent(context, SeshActionReceiver::class.java).setAction(action)
    extras.forEach { (key, value) -> intent.putExtra(key, value) }
    return PendingIntent.getBroadcast(
        context, requestCode, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

/**
 * Persistent sesh notification: chronometer counts up from the sesh start,
 * actions log a quick dose or end the sesh without opening the app.
 */
internal fun showSeshNotification(
    context: Context, seshId: String, method: String, strain: String,
    startedAtMs: Long
) {
    try {
        ensureV2Channels(context)
        // Remember the running sesh so the receiver can act on it.
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE).edit()
            .putString("active_sesh_id", seshId)
            .putString("active_sesh_method", method)
            .putString("active_sesh_strain", strain)
            .putLong("active_sesh_started_ms", startedAtMs)
            .apply()
        val discreet = StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(context), DecoyStore.isActive(context))
        val detail = method.replaceFirstChar { it.uppercase() } +
            if (strain.isNotBlank()) " · $strain" else ""
        val notification = NotificationCompat.Builder(context, CHANNEL_SESH)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(V2Logic.notificationTitle(discreet, "🌿 Sesh in progress"))
            .setContentText(V2Logic.notificationText(discreet, detail))
            .setWhen(startedAtMs)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent(context, QuickActionBus.OPEN_SESH, 21))
            .addAction(android.R.drawable.ic_dialog_info, if (discreet) "Log" else "Log dose",
                receiverIntent(context, SeshActionReceiver.ACTION_LOG_DOSE, 22))
            .addAction(android.R.drawable.ic_dialog_info, if (discreet) "Done" else "End sesh",
                receiverIntent(context, SeshActionReceiver.ACTION_END_SESH, 23))
            .build()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        manager.notify(SESH_NOTIF_ID, notification)
        // 2.4.1: hydration nudges only run during an active sesh.
        loadLocalSettings(context)?.let {
            ReminderScheduler.scheduleHydration(context, it)
        }
        // 2.8.0 chunk 3: widgets/tiles/watch follow sesh state.
        WidgetUpdater.refreshAll(context)
    } catch (_: Exception) { /* best-effort */ }
}

internal fun cancelSeshNotification(context: Context) {
    try {
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE).edit()
            .remove("active_sesh_id").remove("active_sesh_method")
            .remove("active_sesh_strain").remove("active_sesh_started_ms")
            .apply()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(SESH_NOTIF_ID)
        ReminderScheduler.cancel(context, ReminderScheduler.KIND_HYDRATION)
        WidgetUpdater.refreshAll(context)
    } catch (_: Exception) { /* best-effort */ }
}

/** Persistent edible-wait notification with a count-down chronometer. */
internal fun showEdibleNotification(context: Context, waitMinutes: Int, doseLabel: String = "") {
    try {
        ensureV2Channels(context)
        val discreet = StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(context), DecoyStore.isActive(context))
        val endMs = System.currentTimeMillis() + waitMinutes.coerceIn(1, 720) * 60_000L
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE).edit()
            .putLong("edible_wait_end_ms", endMs).apply()
        val builder = NotificationCompat.Builder(context, CHANNEL_SESH)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(V2Logic.notificationTitle(discreet, "🍬 Edible wait"))
            .setContentText(V2Logic.notificationText(discreet,
                "Wait before taking more" +
                    if (doseLabel.isNotBlank()) " · $doseLabel" else ""))
            .setWhen(endMs)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent(context, QuickActionBus.OPEN_SESH, 24))
            .addAction(android.R.drawable.ic_dialog_info, if (discreet) "Done" else "End wait",
                receiverIntent(context, SeshActionReceiver.ACTION_END_EDIBLE, 25))
        if (Build.VERSION.SDK_INT >= 24) builder.setChronometerCountDown(true)
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(EDIBLE_NOTIF_ID, builder.build())
        // Also fire the "wait is up" reminder at the end of the window.
        ReminderScheduler.scheduleOnce(
            context, ReminderScheduler.KIND_EDIBLE_DONE, endMs)
    } catch (_: Exception) { /* best-effort */ }
}

internal fun cancelEdibleNotification(context: Context) {
    try {
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE).edit()
            .remove("edible_wait_end_ms").apply()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(EDIBLE_NOTIF_ID)
        ReminderScheduler.cancel(context, ReminderScheduler.KIND_EDIBLE_DONE)
    } catch (_: Exception) { /* best-effort */ }
}

/** Handles notification actions: quick dose, end sesh, end edible wait. */
class SeshActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_LOG_DOSE = "com.seshbud.ai.action.LOG_DOSE"
        const val ACTION_END_SESH = "com.seshbud.ai.action.END_SESH"
        const val ACTION_END_EDIBLE = "com.seshbud.ai.action.END_EDIBLE"
    }

    private fun quickPost(
        path: String, body: JSONObject, token: String,
        idempotencyKey: String? = null
    ) {
        val url = SeshBudLogic.buildApiUrl(BuildConfig.SESHBUD_API_BASE_URL, path)
        val mediaType = "application/json; charset=utf-8".toMediaType()
        fun attempt(payload: JSONObject) {
            val reqBody = payload.toString().toRequestBody(mediaType)
            val builder = okhttp3.Request.Builder().url(url).post(reqBody)
                .header("Authorization", "Bearer $token")
            // 2.7.0: Idempotency-Key header (ignored by live 2.1.0).
            if (!idempotencyKey.isNullOrBlank()) {
                builder.header("Idempotency-Key", idempotencyKey)
            }
            quickHttp.newCall(builder.build()).execute().use { res ->
                if (!res.isSuccessful) {
                    val text = res.body?.string().orEmpty()
                    throw apiHttpException(res.code, text)
                }
            }
        }
        try {
            attempt(body)
        } catch (e: ApiHttpException) {
            // Strict older backend rejecting the field by name:
            // one header-only resend, same key (never double-logs).
            if (StageALogic.idempotencyRetryDecision(
                    e.httpCode, e.message,
                    alreadyRetriedHeaderOnly = false) ==
                StageALogic.IdempotencyRetry.RETRY_HEADER_ONLY) {
                val headerOnly = JSONObject(body.toString())
                headerOnly.remove("idempotencyKey")
                attempt(headerOnly)
            } else throw e
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == ACTION_END_EDIBLE) {
            cancelEdibleNotification(context)
            return
        }
        val prefs = context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
        val discreet = StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(context), DecoyStore.isActive(context))
        val seshId = prefs.getString("active_sesh_id", "") ?: ""
        val method = prefs.getString("active_sesh_method", "flower") ?: "flower"
        val strain = prefs.getString("active_sesh_strain", "") ?: ""
        val token = SecureTokenStore.get(context)
        if (token.isNullOrBlank()) {
            toast(context, if (discreet) "Open app to continue" else "Sign in to log")
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_LOG_DOSE -> {
                        // 2.7.0: one idempotency UUID for the online
                        // attempt and any queued retry of this dose.
                        val doseKey = java.util.UUID.randomUUID().toString()
                        val body = JSONObject().put("method", method)
                            .put("amountLabel", "Quick log")
                            .put("strainName", strain)
                            .put("idempotencyKey", doseKey)
                        if (seshId.isNotBlank()) body.put("sessionId", seshId)
                        try {
                            quickPost("/v1/doses", body, token, doseKey)
                            toast(context, if (discreet) "Logged" else "Dose logged 🌿")
                        } catch (e: Exception) {
                            DiagnosticsLog.record(
                                context, "", "dose",
                                "Notification dose queued offline: " +
                                    e.message)
                            OfflineStore.enqueueDose(
                                context, body, token, doseKey)
                            toast(context, if (discreet) "Queued offline" else "Offline — dose queued ⏳")
                        }
                    }
                    ACTION_END_SESH -> {
                        // 2.4.1: local state clears ONLY on success.
                        // On failure the end is queued for retry on
                        // next launch and the sesh stays visibly on.
                        try {
                            if (seshId.isNotBlank()) {
                                quickPost("/v1/sesh/$seshId/end", JSONObject(), token)
                            }
                            PendingEndSesh.clear(context)
                            cancelSeshNotification(context)
                            toast(context, if (discreet) "Done" else "Sesh ended. Hydrate 💧")
                        } catch (_: Exception) {
                            PendingEndSesh.queue(context, seshId)
                            toast(context, if (discreet)
                                "Couldn't finish — will retry when you open the app"
                                else "Couldn't end sesh — will retry when you open the app.")
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun toast(context: Context, message: String) {
        try {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) { /* best-effort */ }
    }
}

/** AlarmManager reminders: hydration (repeating), wind-down + check-in (daily). */
internal object ReminderScheduler {
    const val KIND_HYDRATION = "hydration"
    const val KIND_WIND_DOWN = "wind_down"
    const val KIND_CHECKIN = "checkin"
    const val KIND_EDIBLE_DONE = "edible_done"

    private fun requestCode(kind: String): Int = when (kind) {
        KIND_HYDRATION -> 31
        KIND_WIND_DOWN -> 32
        KIND_CHECKIN -> 33
        else -> 34
    }

    private fun pendingIntent(context: Context, kind: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction("com.seshbud.ai.reminder.$kind")
            .putExtra("kind", kind)
        return PendingIntent.getBroadcast(
            context, requestCode(kind), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Inexact one-shot (no SCHEDULE_EXACT_ALARM permission needed). */
    fun scheduleOnce(context: Context, kind: String, triggerAtMs: Long) {
        try {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent(context, kind))
        } catch (_: Exception) { /* best-effort */ }
    }

    fun cancel(context: Context, kind: String) {
        try {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.cancel(pendingIntent(context, kind))
        } catch (_: Exception) { /* best-effort */ }
    }

    internal fun nextDailyMs(hour: Int): Long {
        // 3.0.0: wall-clock Calendar arithmetic so DST transition
        // days still fire at the chosen local hour (fixed-ms math
        // drifted an hour on spring-forward/fall-back days).
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now + 60_000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    /**
     * 2.4.1 hydration: one-shot, re-armed by the receiver, and only
     * while a sesh is active. Quiet hours (default 22:00-08:00
     * local) push the next nudge to quiet-hours end.
     */
    fun scheduleHydration(context: Context, settings: SeshSettings) {
        if (!settings.hydrationReminders) {
            cancel(context, KIND_HYDRATION); return
        }
        val prefs = context.getSharedPreferences(
            "seshbud_prefs", Context.MODE_PRIVATE)
        val active = !prefs.getString("active_sesh_id", "").isNullOrBlank()
        if (!active) {
            cancel(context, KIND_HYDRATION); return
        }
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val trigger = if (Hotfix241.isQuietHour(hour,
                settings.hydrationQuietStartHour,
                settings.hydrationQuietEndHour)) {
            // Next quiet-hours end (today if still ahead, else tomorrow).
            val end = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, settings.hydrationQuietEndHour)
                set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (end.timeInMillis <= now) {
                end.add(Calendar.DAY_OF_YEAR, 1)
            }
            end.timeInMillis
        } else now + 2 * 3_600_000L
        scheduleOnce(context, KIND_HYDRATION, trigger)
    }

    /** (Re)schedule everything from settings; disabled kinds are cancelled. */
    fun scheduleAll(context: Context, settings: SeshSettings) {
        try {
            scheduleHydration(context, settings)
            if (settings.windDownReminders) {
                scheduleOnce(context, KIND_WIND_DOWN, nextDailyMs(settings.windDownHour))
            } else cancel(context, KIND_WIND_DOWN)
            if (settings.checkinReminders) {
                scheduleOnce(context, KIND_CHECKIN, nextDailyMs(settings.checkinPromptHour))
            } else cancel(context, KIND_CHECKIN)
        } catch (_: Exception) { /* best-effort */ }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val kind = intent?.getStringExtra("kind") ?: return
        try {
            ensureV2Channels(context)
            val discreet = StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(context), DecoyStore.isActive(context))
            // 2.4.1: hydration fires only during an active sesh and
            // outside quiet hours; otherwise it silently re-arms
            // (or stops when the sesh is over).
            if (kind == ReminderScheduler.KIND_HYDRATION) {
                val settings = loadLocalSettings(context)
                val prefs = context.getSharedPreferences(
                    "seshbud_prefs", Context.MODE_PRIVATE)
                val active = !prefs.getString("active_sesh_id", "")
                    .isNullOrBlank()
                val hour = Calendar.getInstance()
                    .get(Calendar.HOUR_OF_DAY)
                if (settings == null || !Hotfix241.shouldShowHydration(
                        settings.hydrationReminders, active, hour,
                        settings.hydrationQuietStartHour,
                        settings.hydrationQuietEndHour)) {
                    if (settings != null && active) {
                        ReminderScheduler.scheduleHydration(context, settings)
                    }
                    return
                }
                ReminderScheduler.scheduleHydration(context, settings)
            }
            val (title, text, notifId, reqCode) = when (kind) {
                ReminderScheduler.KIND_HYDRATION ->
                    ReminderPayload("💧 Hydration check", "Water break, friend. Cottonmouth is real.", REMINDER_NOTIF_ID, 41)
                ReminderScheduler.KIND_WIND_DOWN ->
                    ReminderPayload("🌙 Wind-down time", "Lights low, pace slow. Box breathing in the Toolkit?", REMINDER_WIND_DOWN_ID, 42)
                ReminderScheduler.KIND_CHECKIN ->
                    ReminderPayload("💚 Daily check-in", "Mood, sleep, pain — 20 seconds in the Sesh tab.", REMINDER_CHECKIN_ID, 43)
                ReminderScheduler.KIND_EDIBLE_DONE -> {
                    cancelEdibleNotification(context)
                    ReminderPayload("🍬 Edible wait is up", "Check in with yourself before taking more.", REMINDER_EDIBLE_DONE_ID, 44)
                }
                else -> return
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(V2Logic.notificationTitle(discreet, title))
                .setContentText(V2Logic.notificationText(discreet, text))
                .setAutoCancel(true)
                .setContentIntent(openAppIntent(
                    context,
                    if (kind == ReminderScheduler.KIND_CHECKIN)
                        QuickActionBus.OPEN_SESH else null,
                    reqCode))
                .build()
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(notifId, notification)
            // Daily kinds re-arm using nextDailyMs to avoid DST/Doze drift.
            val settings = loadLocalSettings(context)
            if (settings != null) {
                when (kind) {
                    ReminderScheduler.KIND_WIND_DOWN -> if (settings.windDownReminders) {
                        ReminderScheduler.scheduleOnce(context, kind,
                            ReminderScheduler.nextDailyMs(settings.windDownHour))
                    }
                    ReminderScheduler.KIND_CHECKIN -> if (settings.checkinReminders) {
                        ReminderScheduler.scheduleOnce(context, kind,
                            ReminderScheduler.nextDailyMs(settings.checkinPromptHour))
                    }
                }
            }
        } catch (_: Exception) { /* best-effort */ }
    }

    private data class ReminderPayload(val title: String, val text: String, val notifId: Int, val reqCode: Int)
}

/** Re-arm reminders + restore active sesh / edible notifications after reboot. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            loadLocalSettings(context)?.let { ReminderScheduler.scheduleAll(context, it) }
            val prefs = context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            val seshId = prefs.getString("active_sesh_id", "") ?: ""
            if (seshId.isNotBlank()) {
                showSeshNotification(
                    context, seshId,
                    prefs.getString("active_sesh_method", "flower") ?: "flower",
                    prefs.getString("active_sesh_strain", "") ?: "",
                    prefs.getLong("active_sesh_started_ms", System.currentTimeMillis()))
            }
            val edibleEndMs = prefs.getLong("edible_wait_end_ms", 0L)
            val now = System.currentTimeMillis()
            if (edibleEndMs > now) {
                val minsLeft = ((edibleEndMs - now) / 60_000L).toInt().coerceAtLeast(1)
                showEdibleNotification(context, minsLeft)
            }
        } catch (_: Exception) { /* best-effort */ }
    }
}
