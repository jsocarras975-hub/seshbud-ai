package com.seshbud.ai

/**
 * 2.7.0 Stage A Settings sections: sync status, passkeys +
 * sessions, and diagnostics share. Rendered inside the existing
 * Privacy, Security & Data section so search/small-screen behavior
 * stays exactly as it was. Emerald/gold/cream palette only — every
 * color comes from the accent/palette tokens, no framework defaults
 * that could smuggle in blue/purple.
 */

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun StageASyncStatusSection(
    accent: Color,
    scale: Float,
    lines: List<String>,
    retryEnabled: Boolean,
    onRetrySync: () -> Unit
) {
    HorizontalDivider(color = GlassBorder)
    Text(
        "Sync status", color = ConceptText,
        fontSize = (14f * scale).sp, fontWeight = FontWeight.Bold)
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(10.dp)) {
            lines.forEach { line ->
                Text(
                    line, color = ConceptMuted,
                    fontSize = (11f * scale).sp, lineHeight = 16.sp)
            }
        }
    }
    OutlinedButton(onClick = onRetrySync, enabled = retryEnabled) {
        Text("Retry sync now", color = accent)
    }
    Text(
        "Retries the offline dose queue and any pending settings " +
            "sync. Anything that still can't sync stays on this " +
            "phone and is named above.",
        color = ConceptMuted, fontSize = (11f * scale).sp)
}

@Composable
internal fun StageAPasskeysSessionsSection(
    accent: Color,
    scale: Float,
    busy: Boolean,
    status: String,
    passkeys: List<StageALogic.PasskeyInfo>,
    sessions: List<StageALogic.SessionInfo>,
    loaded: Boolean,
    onCreatePasskey: () -> Unit,
    onRefresh: () -> Unit,
    onRevokePasskey: (StageALogic.PasskeyInfo) -> Unit,
    onRevokeSession: (StageALogic.SessionInfo) -> Unit,
    onRevokeOtherSessions: () -> Unit
) {
    HorizontalDivider(color = GlassBorder)
    Text(
        "Passkeys & sessions", color = ConceptText,
        fontSize = (14f * scale).sp, fontWeight = FontWeight.Bold)
    Text(
        "A passkey signs you in with this phone's fingerprint, " +
            "face, or screen lock — no password to type. Your " +
            "password keeps working as a backup.",
        color = ConceptMuted, fontSize = (11f * scale).sp)
    Button(
        onClick = onCreatePasskey, enabled = !busy,
        colors = ButtonDefaults.buttonColors(
            containerColor = accent,
            contentColor = Color(0xFF07130B))
    ) {
        Text(if (busy) "Working…" else "Create a passkey on this phone")
    }
    OutlinedButton(onClick = onRefresh, enabled = !busy) {
        Text("Refresh passkeys & sessions", color = accent)
    }
    if (status.isNotBlank()) {
        Text(
            status, color = accent, fontSize = (11f * scale).sp,
            lineHeight = 16.sp)
    }
    if (loaded && passkeys.isEmpty()) {
        Text(
            "No passkeys on this account yet.",
            color = ConceptMuted, fontSize = (11f * scale).sp)
    }
    passkeys.forEach { passkey ->
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "🔑 ${passkey.label}", color = ConceptText,
                    fontSize = (12f * scale).sp,
                    fontWeight = FontWeight.Bold)
                val detail = listOf(
                    passkey.createdAt.takeIf { it.isNotBlank() }
                        ?.let { "created $it" },
                    passkey.lastUsedAt.takeIf { it.isNotBlank() }
                        ?.let { "last used $it" }
                ).filterNotNull().joinToString(" · ")
                if (detail.isNotBlank()) {
                    Text(
                        detail, color = ConceptMuted,
                        fontSize = (10f * scale).sp)
                }
            }
            TextButton(
                onClick = { onRevokePasskey(passkey) },
                enabled = !busy
            ) {
                Text(
                    "Remove", color = Color(0xFFFF9C9C),
                    fontSize = (11f * scale).sp)
            }
        }
    }
    if (loaded && sessions.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text(
            "Signed-in sessions", color = ConceptText,
            fontSize = (12f * scale).sp, fontWeight = FontWeight.Bold)
    }
    sessions.forEach { session ->
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    session.label +
                        if (session.current) " (this phone)" else "",
                    color = ConceptText,
                    fontSize = (12f * scale).sp,
                    fontWeight = FontWeight.Bold)
                val detail = listOf(
                    session.createdAt.takeIf { it.isNotBlank() }
                        ?.let { "since $it" },
                    session.lastSeenAt.takeIf { it.isNotBlank() }
                        ?.let { "last seen $it" }
                ).filterNotNull().joinToString(" · ")
                if (detail.isNotBlank()) {
                    Text(
                        detail, color = ConceptMuted,
                        fontSize = (10f * scale).sp)
                }
            }
            if (!session.current) {
                TextButton(
                    onClick = { onRevokeSession(session) },
                    enabled = !busy
                ) {
                    Text(
                        "Sign out", color = Color(0xFFFF9C9C),
                        fontSize = (11f * scale).sp)
                }
            }
        }
    }
    if (loaded && sessions.isNotEmpty()) {
        // Stateless tokens: other devices are not listed
        // individually (contracts/session-list.json); revoking
        // others signs out every older session and keeps this
        // phone signed in with a fresh token.
        if (sessions.none { !it.current }) {
            Text(
                "Other devices aren't listed individually. " +
                    "Signing out others revokes every older " +
                    "session; this phone stays signed in.",
                color = ConceptMuted, fontSize = (11f * scale).sp)
        }
        OutlinedButton(
            onClick = onRevokeOtherSessions, enabled = !busy
        ) {
            Text("Sign out all other sessions", color = accent)
        }
    }
}

@Composable
internal fun StageADiagnosticsShareSection(
    accent: Color,
    scale: Float,
    entryCount: Int,
    onShare: () -> Unit
) {
    OutlinedButton(onClick = onShare) {
        Text("Share diagnostics", color = accent)
    }
    Text(
        "Opens the share sheet with the app version, this phone's " +
            "model/Android version, and the last $entryCount " +
            "recorded error" + (if (entryCount == 1) "" else "s") +
            " (secrets redacted). Nothing is sent unless you " +
            "choose where it goes.",
        color = ConceptMuted, fontSize = (11f * scale).sp)
}
