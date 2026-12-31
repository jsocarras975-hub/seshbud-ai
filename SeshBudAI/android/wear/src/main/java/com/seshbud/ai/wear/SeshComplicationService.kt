package com.seshbud.ai.wear

/**
 * Watch-face complication: sesh elapsed (or "No sesh"), from the
 * phone-published status cache. Detail arrives pre-stripped from
 * the phone in discreet/decoy mode, so the complication can never
 * reveal method/strain the phone chose to hide. Tap opens the app.
 */

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

class SeshComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildData(type, WearProtocol.SeshStatus(
            active = true, startedAtMs = System.currentTimeMillis() - 42 * 60_000L,
            detail = "", updatedAtMs = System.currentTimeMillis()))

    override suspend fun onComplicationRequest(
        request: ComplicationRequest
    ): ComplicationData? =
        buildData(request.complicationType, WearStore.status(this))

    private fun buildData(
        type: ComplicationType, status: WearProtocol.SeshStatus
    ): ComplicationData? {
        val now = System.currentTimeMillis()
        val (text, title) = WearProtocol.complicationText(status, now)
        val description = when {
            status.active && status.detail.isNotBlank() ->
                "Sesh in progress, ${status.detail}, " +
                    WearProtocol.elapsedLabel(status.startedAtMs, now)
            status.active ->
                "Timer running, " +
                    WearProtocol.elapsedLabel(status.startedAtMs, now)
            else -> "No active sesh"
        }
        val tap = PendingIntent.getActivity(
            this, 71,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE)
        return when (type) {
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(
                    text = PlainComplicationText.Builder(text).build(),
                    contentDescription = PlainComplicationText
                        .Builder(description).build())
                    .setTitle(
                        PlainComplicationText.Builder(title).build())
                    .setTapAction(tap)
                    .build()
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(
                    text = PlainComplicationText.Builder(
                        if (status.active && status.detail.isNotBlank())
                            "$title $text · ${status.detail}"
                        else "$title $text").build(),
                    contentDescription = PlainComplicationText
                        .Builder(description).build())
                    .setTapAction(tap)
                    .build()
            else -> null
        }
    }
}
