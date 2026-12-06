package com.itsluminous.clearmovie.capture

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.TrackId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** cm-screen-always-on: a session whose floating button waits 5 minutes without recording ends by itself. */
@OptIn(ExperimentalCoroutinesApi::class)
class IdleSessionEndTest {
    private val target = OtherAppTarget(ProjectId("p"), TrackId("v"), 0)
    private val ready = OtherAppState.Ready(target)
    private val minute = 60_000L

    private fun TestScope.watch(state: MutableStateFlow<OtherAppState>): () -> Int {
        var ends = 0
        backgroundScope.launch { endWhenIdle(state) { ends++ } }
        runCurrent()
        return { ends }
    }

    @Test
    fun `waiting at Record for 5 minutes ends the session, and only once`() =
        runTest {
            val state = MutableStateFlow<OtherAppState>(ready)
            val ends = watch(state)
            advanceTimeBy(5 * minute - 1)
            assertThat(ends()).isEqualTo(0)
            advanceTimeBy(2)
            assertThat(ends()).isEqualTo(1)
            // Ended, it never ends it again, whatever the state does afterwards.
            state.value = OtherAppState.Off
            runCurrent()
            state.value = ready
            advanceTimeBy(20 * minute)
            assertThat(ends()).isEqualTo(1)
        }

    @Test
    fun `no wait while it records or saves, however long`() =
        runTest {
            val state = MutableStateFlow<OtherAppState>(ready)
            val ends = watch(state)
            advanceTimeBy(4 * minute)
            state.value = OtherAppState.Recording(target, 0)
            advanceTimeBy(30 * minute)
            state.value = OtherAppState.Saving(target)
            advanceTimeBy(10 * minute)
            assertThat(ends()).isEqualTo(0)
        }

    @Test
    fun `the wait starts again when it is back at Record after a clip`() =
        runTest {
            val state = MutableStateFlow<OtherAppState>(ready)
            val ends = watch(state)
            advanceTimeBy(4 * minute)
            state.value = OtherAppState.Recording(target, 0)
            advanceTimeBy(minute)
            state.value = OtherAppState.Saving(target)
            runCurrent()
            state.value = ready
            // 4 minutes before the clip do not count: a full 5 from now.
            advanceTimeBy(5 * minute - 1)
            assertThat(ends()).isEqualTo(0)
            advanceTimeBy(2)
            assertThat(ends()).isEqualTo(1)
        }

    @Test
    fun `a session that ended another way is not ended again`() =
        runTest {
            val state = MutableStateFlow<OtherAppState>(ready)
            val ends = watch(state)
            advanceTimeBy(2 * minute)
            state.value = OtherAppState.Off
            advanceTimeBy(20 * minute)
            assertThat(ends()).isEqualTo(0)
        }
}
