package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.setShape
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.UNDO_TAG
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rotate on a video on the photos-and-videos row in the real app (cm-rotate-video): the button is on the
 * video's bar, whole on screen as the bar opens; each tap turns the video a quarter clockwise, round to
 * upright again, and each Undo takes back one tap.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class RotateVideoDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private lateinit var clip: VideoClip
    private val video: ClipId get() = clip.id

    @Before
    fun setUp() {
        h.setUp()
        clip = h.video("fixtures/clip_light.mp4")
        project =
            runBlocking {
                val p =
                    ProjectFactory
                        .blank(ProjectId(RandomIds.next()))
                        .addToMain(listOf(clip))
                        .setShape(CanvasShape.PORTRAIT)
                assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
                p
            }
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    /** The video's turn in the project the editor has open. */
    private fun turn(): Rotation? {
        val open = h.app.projectRepository.open.value ?: return null
        return (open.clip(video) as? VideoClip)?.rotation
    }

    @Test
    fun eachTapOnRotateTurnsTheVideoAQuarterClockwiseAndEachUndoTakesOneBack() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(video)) } }
            // Selected once: a tap tried again only while the video's bar has not come up.
            val end = System.currentTimeMillis() + TIMEOUT_MS
            while (!notYetIfBusy { exists(barActionTag(EditAction.ROTATE)) }) {
                check(System.currentTimeMillis() < end) { "the video's bar never came up" }
                runCatching { node(clipTag(video)).performClick() }
                val settle = System.currentTimeMillis() + SETTLE_MS
                while (!notYetIfBusy { exists(barActionTag(EditAction.ROTATE)) } && System.currentTimeMillis() < settle) Thread.sleep(100)
            }
            // On the bar as it opens, whole: no scrolling to find it.
            read {
                val bar = bounds(BAR_TAG)
                val rotate = bounds(barActionTag(EditAction.ROTATE))
                assertWithMessage("Rotate ${rotate.left}..${rotate.right} in the bar ${bar.left}..${bar.right}")
                    .that(rotate.left >= bar.left && rotate.right <= bar.right)
                    .isTrue()
                // Trim, Split, Add caption, Rotate, then Fill or fit (cm-split-all-audio-video).
                val caption = bounds(barActionTag(EditAction.ADD_CAPTION))
                assertWithMessage("Add caption before Rotate").that(caption.right <= rotate.left).isTrue()
                val fit = bounds(barActionTag(EditAction.FIT))
                assertWithMessage("Fill or fit after Rotate").that(fit.left >= rotate.right).isTrue()
            }
            assertThat(turn()).isEqualTo(Rotation.R0)
            for (want in listOf(Rotation.R90, Rotation.R180, Rotation.R270, Rotation.R0)) {
                tapOnce(barActionTag(EditAction.ROTATE), want)
            }
            for (want in listOf(Rotation.R270, Rotation.R180, Rotation.R90, Rotation.R0)) {
                tapOnce(UNDO_TAG, want)
            }
        }
    }

    /**
     * Taps [tag] and waits for the video's turn to be [want]: one step, never two. A tap that failed while
     * Compose was busy is tried again only while nothing has changed, so it is never a second tap.
     */
    private fun tapOnce(
        tag: String,
        want: Rotation,
    ) {
        val before = turn()
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (turn() == before) {
            try {
                node(tag).performClick()
                break
            } catch (e: ComposeNotIdleException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: ComposeTimeoutException) {
                if (System.currentTimeMillis() > end) throw e
            }
            // The click may have gone in before Compose gave up waiting: give it time to land before another.
            val settle = System.currentTimeMillis() + SETTLE_MS
            while (turn() == before && System.currentTimeMillis() < settle) Thread.sleep(100)
        }
        compose.waitUntil(TIMEOUT_MS) { turn() != before }
        assertWithMessage("after a tap on $tag, from $before").that(turn()).isEqualTo(want)
    }

    private fun upright(scenario: ActivityScenario<MainActivity>) {
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        compose.waitUntil(LAUNCH_TIMEOUT_MS) {
            var turned = false
            runCatching {
                scenario.onActivity {
                    turned = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                }
            }
            turned
        }
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun bounds(tag: String): DpRect = node(tag).getUnclippedBoundsInRoot()

    private fun exists(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** [block], tried again while Compose is busy (the preview's players post frames on a software-GPU emulator). */
    private fun <T> read(block: () -> T): T {
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (true) {
            try {
                return block()
            } catch (e: ComposeNotIdleException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: ComposeTimeoutException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: AssertionError) {
                if (System.currentTimeMillis() > end) throw e
            }
            Thread.sleep(200)
        }
    }

    private fun notYetIfBusy(check: () -> Boolean): Boolean =
        try {
            check()
        } catch (e: ComposeNotIdleException) {
            false
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        } catch (e: AssertionError) {
            false
        }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L

        /** How long a tap is given to land before it is tried again. */
        const val SETTLE_MS = 3_000L
    }
}
