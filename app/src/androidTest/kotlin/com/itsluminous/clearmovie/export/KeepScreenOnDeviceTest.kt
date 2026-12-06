package com.itsluminous.clearmovie.export

import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.ScreenHold
import com.itsluminous.clearmovie.ui.editor.EDITOR_EXPORT_TAG
import com.itsluminous.clearmovie.ui.editor.PLAY_TAG
import com.itsluminous.clearmovie.ui.export.EXPORT_CLOSE_TAG
import com.itsluminous.clearmovie.ui.export.EXPORT_SAVE_TAG
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import com.itsluminous.clearmovie.ui.home.presetEditTag
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * cm-screen-always-on: the activity window carries FLAG_KEEP_SCREEN_ON on
 * every screen while ClearMovie shows, idle or not (Home, the editor paused
 * or playing, a sheet open over it, made again), and Android holds the screen on for it.
 * In the background Android no longer holds the screen for it, and back on
 * screen it does again. Each step is also logged under the tag KeepScreenOnTest.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class KeepScreenOnDeviceTest {
    private companion object {
        const val TAG = "KeepScreenOnTest"
        const val HOLD_MS = 1_500L
        const val NO_NODE = "could not find any node"
    }

    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
    }

    @After
    fun tearDown() = h.cleanUp()

    /** How many nodes match; a lookup in the moment a window comes or goes can find no hierarchy, then -1. */
    private fun count(matcher: SemanticsMatcher): Int =
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().size
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            -1
        }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeoutMs: Long = 20_000,
    ) = compose.waitUntil(timeoutMs) { count(matcher) > 0 }

    private fun flag(scenario: ActivityScenario<MainActivity>): Boolean {
        var on = false
        scenario.onActivity { on = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0 }
        return on
    }

    /** The window flag stays set for [HOLD_MS]: nothing clears it a moment later. */
    private fun holdsFlag(
        scenario: ActivityScenario<MainActivity>,
        step: String,
    ) {
        val end = System.currentTimeMillis() + HOLD_MS
        compose.waitUntil(HOLD_MS + 10_000) {
            assertWithMessage(step).that(flag(scenario)).isTrue()
            System.currentTimeMillis() >= end
        }
        Log.i(TAG, "$step: FLAG_KEEP_SCREEN_ON=set for $HOLD_MS ms")
    }

    /** Android holds the screen on for ClearMovie's own activity window ([ours]) or not, as the system reports it. */
    private fun expectHeld(
        ours: Boolean,
        step: String,
    ) {
        val activity = "${h.context.packageName}/${MainActivity::class.java.name}"
        val uid = h.context.applicationInfo.uid
        // Read again until it agrees: the system applies a window change on its next layout pass.
        runCatching { compose.waitUntil(10_000) { ScreenHold.heldFor(activity, uid) == ours } }
        val now = ScreenHold.describe()
        Log.i(TAG, "$step: $now")
        assertWithMessage("$step: $now").that(ScreenHold.heldFor(activity, uid)).isEqualTo(ours)
    }

    private fun openFromMyVideos(name: String) {
        waitFor(hasTestTag(HOME_LIST_TAG))
        waitFor(hasTestTag(presetEditTag(h.presetId)))
        val card = hasText(name) and hasClickAction()
        var missed: AssertionError? = null
        try {
            compose.waitUntil(10_000) {
                try {
                    compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(card)
                    compose.onNode(card).performClick()
                    true
                } catch (e: AssertionError) {
                    if (e.message?.contains(NO_NODE) != true) throw e
                    missed = e
                    false
                }
            }
        } catch (e: ComposeTimeoutException) {
            throw missed ?: e
        }
        waitFor(hasTestTag(EDITOR_EXPORT_TAG))
    }

    @Test
    fun theScreenStaysOnOnEveryScreenWhileTheAppShows() {
        h.project(h.typicalItems(), "Keep it on", inEditor = false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Home, with nothing playing or saving.
            waitFor(hasTestTag(HOME_LIST_TAG))
            holdsFlag(scenario, step = "Home, idle")
            expectHeld(ours = true, step = "Home, idle")

            // The editor, paused.
            openFromMyVideos("Keep it on")
            waitFor(hasTestTag(PLAY_TAG) and isEnabled(), timeoutMs = 30_000)
            holdsFlag(scenario, step = "editor open, paused")
            expectHeld(ours = true, step = "editor open, paused")

            // Playing, then paused again: on all along.
            compose.onNodeWithTag(PLAY_TAG).performClick()
            holdsFlag(scenario, step = "editor preview playing")
            compose.onNodeWithTag(PLAY_TAG).performClick()
            holdsFlag(scenario, step = "editor preview paused")
            expectHeld(ours = true, step = "editor preview paused")

            // A sheet in a window of its own over the editor does not take the hold away.
            compose.onNodeWithTag(EDITOR_EXPORT_TAG).performClick()
            waitFor(hasTestTag(EXPORT_SAVE_TAG))
            holdsFlag(scenario, step = "export sheet open")
            expectHeld(ours = true, step = "export sheet open")
            compose.onNodeWithTag(EXPORT_CLOSE_TAG).performClick()
            compose.waitUntil(10_000) { count(hasTestTag(EXPORT_SAVE_TAG)) == 0 }
            waitFor(hasTestTag(EDITOR_EXPORT_TAG))

            // Back on Home.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitFor(hasTestTag(HOME_LIST_TAG))
            holdsFlag(scenario, step = "back on Home")

            // Made again (as when the phone turns, or the language changes): still on.
            scenario.recreate()
            waitFor(hasTestTag(HOME_LIST_TAG))
            holdsFlag(scenario, step = "activity made again")
            expectHeld(ours = true, step = "activity made again")

            // In the background the window is not shown, so Android no longer holds the screen on for it.
            scenario.moveToState(Lifecycle.State.CREATED)
            expectHeld(ours = false, step = "app in the background")
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitFor(hasTestTag(HOME_LIST_TAG))
            holdsFlag(scenario, step = "back from the background")
            expectHeld(ours = true, step = "back from the background")
        }
    }
}
