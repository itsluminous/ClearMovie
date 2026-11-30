package com.itsluminous.clearmovie.ui.editor

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.EndingClip
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.closingMessage
import com.itsluminous.clearmovie.domain.model.moveClip
import com.itsluminous.clearmovie.domain.model.totalDurationMs
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.ClipActions
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.SelectionKind
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TRIM_END_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TRIM_START_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TimedFacts
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The closing message in the editor (cm-ending-audio): a preset's spoken ending is an item on its voice row, named
 * the Ending, over the last photos and videos. Selected, it has the ending's Play, Replace and Skip with its sound's
 * Volume, Trim and Fade, and nothing that moves it from the end: no handles, no Earlier or Later, no Split, and a
 * drag leaves it where it is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class ClosingMessageScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The preset project (intro 6.5 s, spoken ending 6 s) with a photo, a video and a photo: 16.5 s. */
    private val project: Project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1"), Fixtures.video("v2", 4000), Fixtures.photo("p3")))

    private val closing = requireNotNull(project.closingMessage())

    private fun show(): EditorHarness {
        val h = EditorHarness(project, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.EXPANDED, 1f) }
        compose.waitForIdle()
        return h
    }

    private fun select(h: EditorHarness) {
        compose.runOnIdle {
            h.state!!.selectedRow = null
            h.state!!.selected = closing.id
            h.state!!.zoom = ZoomState(msPerDp = 20.0, scrollMs = closing.startMs - 75 * 20.0, fitAll = false)
        }
        compose.waitForIdle()
    }

    private fun onBar(action: EditAction): Boolean =
        compose.onAllNodesWithTag(barActionTag(action), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun barButton(action: EditAction): androidx.compose.ui.test.SemanticsNodeInteraction {
        compose
            .onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)))
            .performScrollToNode(hasTestTag(barActionTag(action)))
        return compose.onNodeWithTag(barActionTag(action))
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun `it sits on its voice row, named the Ending, and the photos and videos row ends with the last item`() {
        val h = show()
        assertThat(h.project.mainClips.none { it is EndingClip }).isTrue()
        assertThat(h.project.trackOf(closing.id)!!.presetRole).isEqualTo(PresetRole.CLOSING_MESSAGE)
        assertThat(closing.endMs).isEqualTo(h.project.totalDurationMs())
        select(h)
        val description =
            compose
                .onNodeWithTag(clipTag(closing.id), useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription]
                .single()
        val ending = context.getString(R.string.preset_slot_ending)
        assertThat(description).contains(ending)
        assertThat(description).contains(context.getString(R.string.timeline_row_voice))
    }

    @Test
    fun `selected, it has Play, Volume, Trim, Fade, Replace and Skip, and nothing that moves it`() {
        val h = show()
        select(h)
        val offered = listOf(EditAction.PLAY, EditAction.VOLUME, EditAction.TRIM, EditAction.FADE, EditAction.REPLACE, EditAction.SKIP)
        for (action in offered) assertThat(onBar(action)).isTrue()
        val never =
            listOf(
                EditAction.MOVE_EARLIER,
                EditAction.MOVE_LATER,
                EditAction.MOVE_TO_ROW,
                EditAction.SPLIT,
                EditAction.DELETE,
                EditAction.CHANGE_VOICE,
            )
        for (action in never) assertThat(onBar(action)).isFalse()
        // No handles to drag it from the end.
        assertThat(compose.onAllNodesWithTag(TRIM_START_TAG, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithTag(TRIM_END_TAG, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        barButton(EditAction.PLAY).performClick()
        barButton(EditAction.REPLACE).performClick()
        assertThat(h.calls).containsAtLeast("playPart:${closing.id.value}", "replace:${closing.id.value}")
    }

    @Test
    fun `a hold and drag leaves it at the end of the video`() {
        val h = show()
        select(h)
        val density = context.resources.displayMetrics.density
        val at = bounds(clipTag(closing.id)).center - bounds(TIMELINE_TAG).topLeft
        compose.onNodeWithTag(TIMELINE_TAG).performTouchInput {
            down(at)
            advanceEventTime(700)
            moveTo(at - Offset(40f * density, 0f))
            moveTo(at - Offset(120f * density, 0f))
            up()
        }
        compose.waitForIdle()
        assertThat(h.project.closingMessage()).isEqualTo(closing)
        // Asked to move it all the same (the timeline's own drop), the edit is refused and nothing changes.
        var moved = true
        compose.runOnIdle { moved = h.actions.edit { moveClip(closing.id, 0) } }
        assertThat(moved).isFalse()
        assertThat(h.project.closingMessage()).isEqualTo(closing)
    }

    @Test
    fun `a closing message whose file is gone puts Replace first`() {
        val facts = TimedFacts(canMoveEarlier = false, canMoveLater = false, fixed = true, missing = true)
        assertThat(ClipActions.forTimed(SelectionKind.ENDING, facts).first().action).isEqualTo(EditAction.REPLACE)
        assertThat(timedBar(project, closing, missing = setOf(closing.id)).first().action).isEqualTo(EditAction.REPLACE)
        assertThat(timedBar(project, closing).first().action).isEqualTo(EditAction.PLAY)
    }

    @Test
    fun `Skip leaves the ending out, the video keeps its length, and Undo brings it back`() {
        val h = show()
        select(h)
        barButton(EditAction.SKIP).performClick()
        compose.waitForIdle()
        assertThat(h.project.closingMessage()).isNull()
        assertThat(h.project.tracks.none { it.presetRole == PresetRole.CLOSING_MESSAGE }).isTrue()
        assertThat(h.project.totalDurationMs()).isEqualTo(project.totalDurationMs())
        compose
            .onNodeWithText(context.getString(R.string.editor_part_skipped, context.getString(R.string.preset_slot_ending)))
            .assertIsDisplayed()
        compose.runOnIdle { h.actions.undo() }
        compose.waitForIdle()
        assertThat(h.project.closingMessage()).isEqualTo(closing)
        assertThat(h.project.trackOf(ClipId(closing.id.value))!!.presetRole).isEqualTo(PresetRole.CLOSING_MESSAGE)
    }
}
