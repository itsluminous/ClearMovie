package com.itsluminous.clearmovie.capture

import com.itsluminous.clearmovie.data.record.OtherAppState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/**
 * Ends a Record from another app session whose floating button has waited [idleMs] without
 * recording (cm-screen-always-on): while the button shows the screen never turns off by itself,
 * so a session left on its own would otherwise keep the screen, the share and the button on.
 * The wait starts again each time the button is back at Record after a clip. While it records
 * or saves there is no wait. Runs until the session is Off or the caller's scope ends; [end]
 * runs at most once.
 */
suspend fun endWhenIdle(
    state: Flow<OtherAppState>,
    idleMs: Long = IDLE_END_MS,
    end: () -> Unit,
) {
    var ended = false
    state.collectLatest { now ->
        if (now !is OtherAppState.Ready || ended) return@collectLatest
        delay(idleMs)
        ended = true
        end()
    }
}

/** How long the floating button may wait at Record before the session ends by itself: 5 minutes. */
const val IDLE_END_MS = 5 * 60 * 1000L
