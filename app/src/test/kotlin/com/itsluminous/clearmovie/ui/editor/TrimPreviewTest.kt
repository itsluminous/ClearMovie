package com.itsluminous.clearmovie.ui.editor

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildAt
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MainClip
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Trim panel's small preview shows the picture at the trim point while a handle moves (cm-trim-panel-preview).
 * A picture is decoded by a call that a cancel does not stop, as the app's loader's is: before, each step of a
 * moving handle started a decode of its own and dropped the one before, so the box stayed black until every
 * step's decode had run.
 */
@RunWith(RobolectricTestRunner::class)
class TrimPreviewTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** One decode each: its file time, and the gate that ends it. */
    private val decodes = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()
    private var running = 0
    private var mostAtOnce = 0

    /** File times whose picture can't be read. */
    private val unreadable = mutableSetOf<Long>()

    private suspend fun load(
        clip: MainClip,
        ms: Long,
    ): Bitmap? {
        val gate = CompletableDeferred<Unit>()
        decodes += ms to gate
        running++
        mostAtOnce = maxOf(mostAtOnce, running)
        try {
            // Like a frame decode: a cancelled caller waits for it all the same, and gets nothing from it.
            withContext(NonCancellable) { gate.await() }
        } finally {
            running--
        }
        currentCoroutineContext().ensureActive()
        return if (ms in unreadable) null else Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
    }

    private fun shown(): Long? =
        compose
            .onNodeWithTag(FRAME_PREVIEW_TAG, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(FramePreviewShownKey) { null }

    private fun finishNext() {
        compose.runOnIdle { decodes.first { !it.second.isCompleted }.second.complete(Unit) }
        compose.waitForIdle()
    }

    private fun open() {
        val project =
            ProjectFactory
                .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
                .addToMain(listOf(Fixtures.video("v", 30_000)))
        val h = EditorHarness(project, Fixtures.preset)
        compose.setContent {
            ClearMovieTheme {
                // The panel's own pictures, apart from the timeline's (which give none here).
                EditPanel(
                    OpenPanel(Panel.TRIM, ClipId("v")),
                    h.project,
                    0,
                    { _, _ -> null },
                    h.actions,
                    panelFrame = ::load,
                    onPanel = {},
                    onDeleted = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun thumb(i: Int) = compose.onNodeWithContentDescription(context.getString(R.string.trim_title)).onChildAt(i)

    @Test
    fun `the preview follows a moving trim start instead of staying black`() {
        open()
        assertThat(decodes.map { it.first }).containsExactly(0L)
        // The start moves on, step by step, while the first picture is still being decoded.
        val start = thumb(0)
        for (ms in listOf(1_000f, 2_000f, 3_000f, 4_000f, 5_000f)) {
            start.performSemanticsAction(SemanticsActions.SetProgress) { it(ms) }
            compose.waitForIdle()
        }
        assertWithMessage("decodes at once").that(mostAtOnce).isEqualTo(1)
        // The first decode ends: its picture shows at once, and the next is for where the start is now.
        finishNext()
        assertThat(shown()).isEqualTo(0L)
        assertThat(decodes.map { it.first }).containsExactly(0L, 5_000L).inOrder()
        finishNext()
        assertThat(shown()).isEqualTo(5_000L)
        assertThat(mostAtOnce).isEqualTo(1)
    }

    @Test
    fun `the preview shows the end while the end moves, and the start again when it moves`() {
        open()
        finishNext()
        assertThat(shown()).isEqualTo(0L)
        thumb(1).performSemanticsAction(SemanticsActions.SetProgress) { it(20_000f) }
        compose.waitForIdle()
        // The last moment before the end, so the picture is one the trimmed video still plays.
        assertThat(decodes.last().first).isEqualTo(19_999L)
        // The start's picture stays while the end's is decoded: never a black box between them.
        assertThat(shown()).isEqualTo(0L)
        finishNext()
        assertThat(shown()).isEqualTo(19_999L)
        thumb(0).performSemanticsAction(SemanticsActions.SetProgress) { it(6_000f) }
        compose.waitForIdle()
        assertThat(decodes.last().first).isEqualTo(6_000L)
        finishNext()
        assertThat(shown()).isEqualTo(6_000L)
    }

    @Test
    fun `a picture that can't be read shows the warning sign, never a picture from another time`() {
        open()
        // Before the first picture, once it takes a moment: a small spinner, not a bare box. A quick one never shows it.
        compose.onNodeWithTag(FRAME_PREVIEW_LOADING_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag(FRAME_PREVIEW_LOADING_TAG, useUnmergedTree = true).assertExists()
        finishNext()
        assertThat(shown()).isEqualTo(0L)
        compose.onNodeWithTag(FRAME_PREVIEW_LOADING_TAG, useUnmergedTree = true).assertDoesNotExist()
        unreadable += 8_000L
        thumb(0).performSemanticsAction(SemanticsActions.SetProgress) { it(8_000f) }
        compose.waitForIdle()
        assertThat(decodes.last().first).isEqualTo(8_000L)
        finishNext()
        assertThat(shown()).isNull()
        compose.onNodeWithTag(FRAME_PREVIEW_MISSING_TAG, useUnmergedTree = true).assertExists()
        // TalkBack says so too: the times beside it read on as before.
        compose
            .onNodeWithTag(FRAME_PREVIEW_TAG, useUnmergedTree = true)
            .assertContentDescriptionEquals(context.getString(R.string.panel_preview_missing))
        // A time it can read again shows its picture.
        thumb(0).performSemanticsAction(SemanticsActions.SetProgress) { it(9_000f) }
        compose.waitForIdle()
        finishNext()
        assertThat(shown()).isEqualTo(9_000L)
        compose.onNodeWithTag(FRAME_PREVIEW_MISSING_TAG, useUnmergedTree = true).assertDoesNotExist()
    }
}
