package io.github.ibudaoa.ui

import io.github.ibudaoa.AppState
import io.github.ibudaoa.capture.AccountSessionPhase

internal enum class WarmupReason { FIRST_SETUP, LOGIN, LOCATION, MAP_KEY }

/** Loading and recoverable checks never request a dialog. No network or lifecycle side effects. */
internal object WarmupPolicy {
    fun ready(state: AppState): Boolean = state.loaded && !state.preparationStorageFailed && state.accountStorageLoaded && !state.locationStartupPending

    fun needsLogin(state: AppState): Boolean = state.accountSession.phase == AccountSessionPhase.RECONNECT_REQUIRED ||
        state.preparationCompleted && state.accountSession.phase in setOf(
            AccountSessionPhase.EMPTY, AccountSessionPhase.CLEARED, AccountSessionPhase.FAILED)

    fun accountReadReady(state: AppState): Boolean {
        val account = state.accountSession
        return account.phase == AccountSessionPhase.READY &&
            (account.lastRead ?: account.acquisition)?.readAccepted == true
    }

    fun reason(state: AppState): WarmupReason? = when {
        !ready(state) || state.capture.active -> null
        !state.preparationCompleted -> WarmupReason.FIRST_SETUP
        needsLogin(state) -> WarmupReason.LOGIN
        !state.locationGranted || !state.mapConsent -> WarmupReason.LOCATION
        !state.mapKeyAvailable -> WarmupReason.MAP_KEY
        else -> null
    }

    fun recovered(state: AppState): Boolean = ready(state) && state.preparationCompleted &&
        state.locationGranted && state.mapConsent && state.mapKeyAvailable && state.accountSession.phase == AccountSessionPhase.READY
}
