package com.seshbud.ai

/**
 * 2.0.0 notifications, reminders, widget:
 * - persistent sesh / edible notification with chronometer + Log dose /
 *   End sesh actions (BroadcastReceiver, works with the app closed)
 * - Quick-Log home-screen widget (AppWidgetProvider + RemoteViews)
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
import org.json.JSONObject

internal const val SESH_NOTIF_ID = 2001
internal const val EDIBLE_NOTIF_ID = 2002
internal const val REMINDER_NOTIF_ID = 2003
private const val CHANNEL_SESH = "seshbud_sesh"
private const val CHANNEL_REMINDERS = "seshbud_reminders"

internal fun ensureV2Channels(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    try {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SESH, "Active sesh",
                NotificationManager.IMPORTANCE_LOW).apply {
                description = "Ongoing sesh and edible wait timers"
            })
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, "Reminders",
                NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Hydration, wind-down and check-in reminders"
            })
    } catch (_: Exception) { /* best-effort */ }
}

private fun openAppIntent(context: Context, quickAction: String?, requestCode: Int): PendingIntent {
    // In discreet mode MainActivity's component is disabled; the neutral
    // alias is the launchable entry point.
    val component = android.content.ComponentName(
        context.packageName,
        if (DiscreetMode.isDiscreet(context)) "com.seshbud.ai.DiscreetAlias"
        else "com.seshbud.ai.MainActivity")
    val intent = Intent().setComponent(component).apply {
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
        val discreet = DiscreetMode.isDiscreet(context)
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
    } catch (_: Exception) { /* best-effort */ }
}

/** Persistent edible-wait notification with a count-down chronometer. */
internal fun showEdibleNotification(context: Context, waitMinutes: Int, doseLabel: String = "") {
    try {
        ensureV2Channels(context)
        val discreet = DiscreetMode.isDiscreet(context)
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

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == ACTION_END_EDIBLE) {
            cancelEdibleNotification(context)
            return
        }
        val prefs = context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
        val seshId = prefs.getString("active_sesh_id", "") ?: ""
        val method = prefs.getString("active_sesh_method", "flower") ?: "flower"
        val strain = prefs.getString("active_sesh_strain", "") ?: ""
        val token = SecureTokenStore.get(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_LOG_DOSE -> {
                        val body = JSONObject().put("method", method)
                            .put("amountLabel", "Quick log")
                            .put("strainName", strain)
                        if (seshId.isNotBlank()) body.put("sessionId", seshId)
                        try {
                            if (token == null) throw IllegalStateException("signed out")
                            api("/v1/doses", body, token)
                            toast(context, "Dose logged 🌿")
                        } catch (_: Exception) {
                            OfflineStore.enqueueDose(context, body, token)
                            toast(context, "Offline — dose queued ⏳")
                        }
                    }
                    ACTION_END_SESH -> {
                        try {
                            if (token != null && seshId.isNotBlank()) {
                                api("/v1/sesh/$seshId/end", JSONObject(), token)
                            }
                            toast(context, "Sesh ended. Hydrate 💧")
                        } catch (_: Exception) {
                            toast(context, "Couldn't end sesh — open the app to retry.")
                        }
                        cancelSeshNotification(context)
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

    private fun nextDailyMs(hour: Int): Long {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return V2Logic.nextDailyTriggerMs(cal.timeInMillis, now, hour)
    }

    /** (Re)schedule everything from settings; disabled kinds are cancelled. */
    fun scheduleAll(context: Context, settings: SeshSettings) {
        try {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (settings.hydrationReminders) {
                alarm.setInexactRepeating(
                    AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + 2 * 3_600_000L,
                    2 * 3_600_000L,
                    pendingIntent(context, KIND_HYDRATION))
            } else cancel(context, KIND_HYDRATION)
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
            val discreet = DiscreetMode.isDiscreet(context)
            val (title, text) = when (kind) {
                ReminderScheduler.KIND_HYDRATION ->
                    "💧 Hydration check" to "Water break, friend. Cottonmouth is real."
                ReminderScheduler.KIND_WIND_DOWN ->
                    "🌙 Wind-down time" to "Lights low, pace slow. Box breathing in the Toolkit?"
                ReminderScheduler.KIND_CHECKIN ->
                    "💚 Daily check-in" to "Mood, sleep, pain — 20 seconds in the Sesh tab."
                ReminderScheduler.KIND_EDIBLE_DONE -> {
                    cancelEdibleNotification(context)
                    "🍬 Edible wait is up" to
                        "Check in with yourself before taking more."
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
                    41))
                .build()
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(REMINDER_NOTIF_ID, notification)
            // Daily kinds re-arm for tomorrow; hydration repeats on its own.
            val settings = loadLocalSettings(context)
            if (settings != null) {
                when (kind) {
                    ReminderScheduler.KIND_WIND_DOWN -> if (settings.windDownReminders) {
                        ReminderScheduler.scheduleOnce(context, kind,
                            System.currentTimeMillis() + 86_400_000L)
                    }
                    ReminderScheduler.KIND_CHECKIN -> if (settings.checkinReminders) {
                        ReminderScheduler.scheduleOnce(context, kind,
                            System.currentTimeMillis() + 86_400_000L)
                    }
                }
            }
        } catch (_: Exception) { /* best-effort */ }
    }
}

/** Re-arm reminders + restore the sesh notification after reboot. */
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
        } catch (_: Exception) { /* best-effort */ }
    }
}

/** Quick-Log home-screen widget: tap to quick-log a dose or open the sesh. */
class QuickLogWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context, manager: AppWidgetManager, ids: IntArray
    ) {
        ids.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
    }

    private fun buildViews(context: Context): RemoteViews {
        val discreet = DiscreetMode.isDiscreet(context)
        val views = RemoteViews(context.packageName, R.layout.widget_quick_log)
        views.setTextViewText(R.id.widget_title,
            if (discreet) "Daily Notes" else "🌿 SeshBud")
        views.setTextViewText(R.id.widget_log,
            if (discreet) "＋ Log" else "＋ Log dose")
        views.setTextViewText(R.id.widget_open,
            if (discreet) "Open" else "Sesh")
        views.setOnClickPendingIntent(
            R.id.widget_log,
            openAppIntent(context, QuickActionBus.LOG_DOSE, 51))
        views.setOnClickPendingIntent(
            R.id.widget_open,
            openAppIntent(context, QuickActionBus.OPEN_SESH, 52))
        views.setOnClickPendingIntent(
            R.id.widget_title, openAppIntent(context, null, 53))
        return views
    }
}
