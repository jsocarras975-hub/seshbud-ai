package com.seshbud.ai

/**
 * 2.7.0 Stage A architecture layer: the first ViewModels, extracted
 * from the SeshBudApp composable / Toolkit host without behavior
 * change. Each owns a slice of state that used to live in
 * `remember { mutableStateOf(...) }` and exposes it as StateFlow;
 * MainActivity / WebPort collect the flows and call the same
 * transitions they used to inline.
 *
 * Scope of this stage (deliberately bounded): session/auth status +
 * account scope, settings-sync status/pending, and toolkit
 * pins/recents/search/category/active tool. Chat/sesh/stash stay in
 * the composable until a later stage can move them cleanly.
 */

import androidx.lifecycle.ViewModel
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// --- session ---------------------------------------------------------------

/**
 * Auth/session status + account scope. The token itself is mirrored
 * here (the composable reads it from the flow); persistence stays in
 * SecureTokenStore via the save/clear callbacks MainActivity passes
 * in, exactly as before.
 */
internal class SessionViewModel : ViewModel() {

    data class State(
        val token: String? = null,
        val accountScope: String = "",
        val busy: Boolean = false,
        val error: String = "",
        /** True once a stored token was restored at cold start. */
        val restoredSession: Boolean = false
    ) {
        val signedIn: Boolean get() = token != null
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Cold start: adopt the stored token (or null) exactly once. */
    fun restoreInitialToken(token: String?) {
        if (_state.value.restoredSession) return
        _state.update {
            it.copy(token = token, restoredSession = true)
        }
    }

    fun onSignedIn(token: String) {
        _state.update { it.copy(token = token, error = "") }
    }

    /** Token rotation (password change / sign-out-all / reset). */
    fun onTokenRefreshed(token: String) {
        _state.update { it.copy(token = token) }
    }

    fun onSignedOut() {
        _state.update {
            it.copy(token = null, accountScope = "", busy = false)
        }
    }

    fun onSessionExpired() {
        _state.update {
            it.copy(
                token = null, accountScope = "", busy = false,
                error = "Session expired — sign in again.")
        }
    }

    fun setAccountScope(scope: String) {
        _state.update { it.copy(accountScope = scope) }
    }

    fun clearAccountScope() = setAccountScope("")

    fun setBusy(busy: Boolean) {
        _state.update { it.copy(busy = busy) }
    }

    fun setError(error: String) {
        _state.update { it.copy(error = error) }
    }

    fun clearError() = setError("")
}

// --- settings sync -----------------------------------------------------------

/**
 * Settings-sync status: the plain status line, whether a sync is
 * pending retry, and the debounce job handle ownership moves here
 * (the job itself is still launched by the composable's scope so
 * cancellation semantics are unchanged).
 */
internal class SettingsViewModel : ViewModel() {

    data class State(
        val syncStatus: String = "",
        val syncPending: Boolean = false,
        val syncInFlight: Boolean = false,
        val lastSyncMs: Long = 0L,
        val lastFailure: String = ""
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** A debounced sync was scheduled (supersedes any in-flight one). */
    fun onSyncScheduled() {
        _state.update { it.copy(syncInFlight = true) }
    }

    /**
     * Both the full and the live-2.1.0-subset payload failed: the
     * change is saved locally and pending retry. Returns the plain
     * status line to surface where the change was made.
     */
    fun onSyncFailedLocalOnly(message: String): String {
        _state.update {
            it.copy(
                syncStatus = message,
                syncPending = true,
                syncInFlight = false,
                lastFailure = message)
        }
        return message
    }

    /** Full or subset payload accepted by the server. */
    fun onSyncSucceeded(nowMs: Long) {
        _state.update {
            it.copy(
                syncStatus = "",
                syncPending = false,
                syncInFlight = false,
                lastSyncMs = nowMs)
        }
    }

    /** Startup found a pending flag from a previous failed sync. */
    fun onPendingRetryFound(message: String) {
        _state.update {
            it.copy(syncStatus = message, syncPending = true)
        }
    }

    fun setSyncStatus(status: String) {
        _state.update { it.copy(syncStatus = status) }
    }

    /** Sign-out / wipe: no sync state leaks into the next account. */
    fun reset() {
        _state.value = State()
    }
}

// --- toolkit -----------------------------------------------------------------

/**
 * Toolkit organization state: pins, recents, search query, category
 * filter, and the active (open) tool. Persistence stays with the
 * account-scoped prefs in the host; this ViewModel owns the
 * transitions (toggle/record/filter) via ToolkitLogic, unchanged.
 */
internal class ToolkitViewModel : ViewModel() {

    data class State(
        val pinnedIds: List<String> = emptyList(),
        val recentIds: List<String> = emptyList(),
        val query: String = "",
        val category: String? = null,
        val activeToolId: String? = null,
        val loadedForScope: String? = null
    ) {
        val browsingAll: Boolean get() = query.isBlank() && category == null
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Load one account's pins/recents (decoded by the host). */
    fun loadForScope(scope: String, pins: List<String>, recents: List<String>) {
        _state.update {
            it.copy(
                pinnedIds = pins, recentIds = recents,
                loadedForScope = scope)
        }
    }

    /** Signed out / unknown account exposes nothing. */
    fun clearForSignedOut() {
        _state.update {
            it.copy(
                pinnedIds = emptyList(), recentIds = emptyList(),
                activeToolId = null, loadedForScope = null)
        }
    }

    /**
     * Toggle a pin. Returns the new pin list for persistence and
     * whether the tool is now pinned (for the plain status line).
     */
    fun togglePin(toolId: String): Pair<List<String>, Boolean> {
        val next = ToolkitLogic.togglePin(_state.value.pinnedIds, toolId)
        _state.update { it.copy(pinnedIds = next) }
        return next to (toolId in next)
    }

    /** Record a tool open in Recents; returns the list to persist. */
    fun recordRecent(toolId: String): List<String> {
        val next = ToolkitLogic.recordRecent(_state.value.recentIds, toolId)
        _state.update { it.copy(recentIds = next, activeToolId = toolId) }
        return next
    }

    fun setActiveTool(toolId: String?) {
        _state.update { it.copy(activeToolId = toolId) }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun setCategory(category: String?) {
        _state.update { it.copy(category = category) }
    }

    fun clearSearchAndCategory() {
        _state.update { it.copy(query = "", category = null) }
    }

    /** Tools visible under the current search/category. */
    fun visibleTools(): List<ToolkitLogic.ToolDef> =
        ToolkitLogic.filterTools(_state.value.query, _state.value.category)

    /** Pinned section rows (browsing-all view only, as before). */
    fun pinnedVisible(): List<ToolkitLogic.ToolDef> =
        if (_state.value.browsingAll) {
            ToolkitLogic.pinnedTools(_state.value.pinnedIds)
        } else emptyList()
}

/**
 * Delegate adapter letting existing composable code keep its
 * `var x by ...` shape while the ViewModel's StateFlow genuinely
 * owns the value. The host collects the flow, so every ViewModel
 * update recomposes and delegate reads see the fresh value.
 */
internal class StateFlowVar<T>(
    private val getter: () -> T,
    private val setter: (T) -> Unit
) : ReadWriteProperty<Any?, T> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): T =
        getter()

    override fun setValue(
        thisRef: Any?, property: KProperty<*>, value: T
    ) = setter(value)
}
