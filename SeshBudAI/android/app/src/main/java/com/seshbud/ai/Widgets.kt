package com.seshbud.ai

/**
 * 2.8.0 Stage B chunk 3 — Glance home-screen widgets.
 *
 * [QuickLogWidgetProvider] keeps its exact component name from the
 * RemoteViews era, so already-placed Quick Log widgets survive the
 * upgrade in place (same receiver, new Glance rendering).
 *
 * Widgets read only on-device state: the active-sesh prefs the
 * persistent notification maintains, discreet/decoy flags, and the
 * account-scoped cure jars (Room via CureStore, keyed by the
 * signed-in account's hashed scope — a signed-out phone shows the
 * plain empty state, never another account's jars). Stash runway
 * grams/days are computed server-side and not stored locally, so
 * the stash widget shows the local next-burp and says runway lives
 * in the app rather than inventing a number.
 *
 * Refresh: [WidgetUpdater.refreshAll] is called when sesh state or
 * discreet/decoy state changes (show/cancel sesh notification,
 * discreet toggle, decoy enter/exit), plus the 30-minute
 * updatePeriodMillis floor in each widget-info XML (the platform
 * minimum) so elapsed/burp labels never go stale for long.
 *
 * Palette is explicit emerald/gold/cream on every surface — no
 * blue, no purple, no dynamic-color surprises.
 */

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Explicit widget palette (matches ConceptUi: deep emerald bg,
// cream text, gold + leaf accents). Never blue/purple.
internal val WidgetBg = Color(0xFF141A15)
internal val WidgetPanel = Color(0xFF1E241B)
internal val WidgetCream = Color(0xFFF3EAD3)
internal val WidgetMuted = Color(0xFFC9C2A8)
internal val WidgetGold = Color(0xFFC9A227)
internal val WidgetLeaf = Color(0xFF1B6B4A)
internal val WidgetDeepText = Color(0xFF141A15)

/** Snapshot of everything a widget/tile/watch surface may show. */
internal data class SurfaceState(
    val hideRealContent: Boolean,
    val seshActive: Boolean,
    val seshStartedAtMs: Long,
    val seshDetail: String,
    val nextBurpDueMs: Long?,
    val signedIn: Boolean
)

internal object SurfaceStateReader {
    fun read(context: Context): SurfaceState {
        val hide = StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(context), DecoyStore.isActive(context))
        val prefs = context.getSharedPreferences(
            "seshbud_prefs", Context.MODE_PRIVATE)
        val seshId = prefs.getString("active_sesh_id", "") ?: ""
        val active = seshId.isNotBlank()
        val method = prefs.getString("active_sesh_method", "") ?: ""
        val strain = prefs.getString("active_sesh_strain", "") ?: ""
        val detail = listOf(
            method.trim().replaceFirstChar { it.uppercase() },
            strain.trim()
        ).filter { it.isNotBlank() }.joinToString(" · ")
        // Account-scoped cure jars: only the signed-in account's.
        val token = try { SecureTokenStore.get(context) }
            catch (_: Exception) { null }
        val scope = OfflineStore.accountScope(token)
        val nextBurp = if (hide || scope.isBlank()) null else try {
            val settings = loadLocalSettings(context)
            val quietStart = settings?.hydrationQuietStartHour ?: 22
            val quietEnd = settings?.hydrationQuietEndHour ?: 8
            WearSyncLogic.earliestBurpDueMs(
                CureStore.load(context, scope).map { entry ->
                    Wave3Logic.nextBurpDueMs(entry, quietStart, quietEnd)
                })
        } catch (_: Exception) { null }
        return SurfaceState(
            hideRealContent = hide,
            seshActive = active,
            seshStartedAtMs = prefs.getLong("active_sesh_started_ms", 0L),
            seshDetail = if (hide) "" else detail,
            nextBurpDueMs = nextBurp,
            signedIn = !token.isNullOrBlank())
    }
}

/** Deep-link intent into MainActivity with a QuickActionBus action. */
internal fun quickActionIntent(context: Context, action: String?): Intent =
    Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        if (action != null) putExtra("quick_action", action)
    }

/**
 * Refresh every widget + ask the system to re-listen to both QS
 * tiles + republish the watch sesh status. Fire-and-forget from
 * receivers; failures are recorded, never silently swallowed into
 * a fake "updated" claim (nothing here claims success to the user).
 */
internal object WidgetUpdater {
    fun refreshAll(context: Context) {
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                QuickLogWidget().updateAll(appContext)
                SeshStatusWidget().updateAll(appContext)
                GroundMeWidget().updateAll(appContext)
                StashBurpWidget().updateAll(appContext)
            } catch (e: Exception) {
                DiagnosticsLog.record(
                    appContext, "", "widget",
                    "Widget refresh failed: ${e.message}")
            }
            try {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, SeshTileService::class.java))
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, GroundMeTileService::class.java))
            } catch (_: Exception) { /* tiles re-listen on panel open */ }
            WearStatusPublisher.publish(appContext)
        }
    }
}

@Composable
private fun WidgetShell(content: @Composable () -> Unit) {
    Box(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(WidgetBg))
            .cornerRadius(20.dp)
            .padding(14.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) { content() }
    }
}

@Composable
private fun WidgetTitle(text: String) {
    Text(
        text = text,
        style = TextStyle(
            color = ColorProvider(WidgetCream),
            fontSize = 17.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center),
        maxLines = 1)
}

@Composable
private fun WidgetSubtitle(text: String) {
    Text(
        text = text,
        style = TextStyle(
            color = ColorProvider(WidgetMuted),
            fontSize = 13.sp, textAlign = TextAlign.Center),
        maxLines = 2)
}

@Composable
private fun WidgetButton(
    label: String, gold: Boolean, intent: Intent,
    modifier: GlanceModifier = GlanceModifier
) {
    Box(
        modifier = modifier
            .background(ColorProvider(if (gold) WidgetGold else WidgetPanel))
            .cornerRadius(14.dp)
            .clickable(actionStartActivity(intent))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = TextStyle(
                color = ColorProvider(
                    if (gold) WidgetDeepText else WidgetCream),
                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center),
            maxLines = 1)
    }
}

/** Quick Log — the upgraded placed widget (same provider name). */
class QuickLogWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = SurfaceStateReader.read(context)
        val labels = StageBLogic.discreetLabels(
            state.hideRealContent, state.seshActive)
        provideContent {
            WidgetShell {
                WidgetTitle(labels.title)
                Spacer(GlanceModifier.height(4.dp))
                WidgetSubtitle(
                    StageBLogic.seshStatusLabel(
                        state.seshActive, state.hideRealContent,
                        state.seshDetail))
                Spacer(GlanceModifier.height(10.dp))
                Row(modifier = GlanceModifier.fillMaxWidth()) {
                    WidgetButton(
                        labels.logLabel, gold = true,
                        intent = quickActionIntent(
                            context, QuickActionBus.LOG_DOSE),
                        modifier = GlanceModifier.defaultWeight())
                    Spacer(GlanceModifier.width(8.dp))
                    WidgetButton(
                        labels.openLabel, gold = false,
                        intent = quickActionIntent(
                            context, QuickActionBus.OPEN_SESH),
                        modifier = GlanceModifier.defaultWeight())
                }
            }
        }
    }
}

class QuickLogWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickLogWidget()
}

/** Sesh status / timer. */
class SeshStatusWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = SurfaceStateReader.read(context)
        val now = System.currentTimeMillis()
        val title = when {
            state.hideRealContent -> "Daily Notes"
            state.seshActive -> "🌿 Sesh on"
            else -> "🌿 No active sesh"
        }
        val subtitle = when {
            state.seshActive ->
                "${WearSyncLogic.elapsedLabel(state.seshStartedAtMs, now)}" +
                    if (state.seshDetail.isNotBlank() &&
                        !state.hideRealContent)
                        " · ${state.seshDetail}" else ""
            state.hideRealContent -> "Tap to open"
            else -> "Tap to start one"
        }
        provideContent {
            WidgetShell {
                WidgetTitle(title)
                Spacer(GlanceModifier.height(4.dp))
                WidgetSubtitle(subtitle)
                Spacer(GlanceModifier.height(10.dp))
                WidgetButton(
                    if (state.hideRealContent) "Open"
                    else if (state.seshActive) "Open sesh" else "Start sesh",
                    gold = true,
                    intent = quickActionIntent(
                        context, QuickActionBus.OPEN_SESH),
                    modifier = GlanceModifier.fillMaxWidth())
            }
        }
    }
}

class SeshStatusWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SeshStatusWidget()
}

/** Ground Me shortcut — breathing/grounding, one tap away. */
class GroundMeWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = SurfaceStateReader.read(context)
        provideContent {
            WidgetShell {
                WidgetTitle(
                    if (state.hideRealContent) "Daily Notes"
                    else "🫁 Ground Me")
                Spacer(GlanceModifier.height(4.dp))
                WidgetSubtitle(
                    if (state.hideRealContent) "Breathe"
                    else "Breathe & settle")
                Spacer(GlanceModifier.height(10.dp))
                WidgetButton(
                    if (state.hideRealContent) "Open" else "Start breathing",
                    gold = true,
                    intent = quickActionIntent(
                        context, QuickActionBus.GROUND_ME),
                    modifier = GlanceModifier.fillMaxWidth())
            }
        }
    }
}

class GroundMeWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GroundMeWidget()
}

/**
 * Stash runway / next burp. Next burp is real local data (cure
 * jars); runway grams/days are server-computed and not stored on
 * the phone, so the empty state says that plainly.
 */
class StashBurpWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = SurfaceStateReader.read(context)
        val now = System.currentTimeMillis()
        val title = if (state.hideRealContent) "Daily Notes"
            else "🌸 Stash & cure"
        val subtitle = when {
            state.hideRealContent -> "Tap to open"
            !state.signedIn -> "Sign in to see your jars"
            else -> WearSyncLogic.burpWidgetLabel(
                state.nextBurpDueMs, hideRealContent = false, nowMs = now)
        }
        provideContent {
            WidgetShell {
                WidgetTitle(title)
                Spacer(GlanceModifier.height(4.dp))
                WidgetSubtitle(subtitle)
                Spacer(GlanceModifier.height(10.dp))
                WidgetButton(
                    if (state.hideRealContent) "Open" else "Open stash",
                    gold = false,
                    intent = quickActionIntent(
                        context, QuickActionBus.OPEN_STASH),
                    modifier = GlanceModifier.fillMaxWidth())
            }
        }
    }
}

class StashBurpWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StashBurpWidget()
}
