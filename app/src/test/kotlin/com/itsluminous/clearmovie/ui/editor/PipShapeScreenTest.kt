package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.PipOrientation
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A picture in picture's shape (cm-pip-shapes): the Shape button opens a
 * panel of four choices, each applied at once as one undo step, keeping the
 * item's place and size; a drag on the preview keeps the shape.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipShapeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val pip = ClipId("pip1")

    private val project: Project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1"), Fixtures.video("v2", 4000), Fixtures.photo("p3"), Fixtures.photo("p4")))
            .addTimedClip(
                Fixtures.photo("pip1", 3000, pip = PipPlacement(Corner.BOTTOM_LEFT, 0.3)).withStartMs(5_000),
                ids = SequentialIds("k"),
            )

    private fun show(
        size: ScreenSize = ScreenSize.COMPACT,
        fontScale: Float = 1f,
    ): EditorHarness {
        val h = EditorHarness(project, Fixtures.preset)
        compose.setContent { h.At(size, fontScale) }
        compose.waitForIdle()
        h.playheadUs = 6_000_000
        h.state!!.selected = pip
        compose.waitForIdle()
        return h
    }

    private fun EditorHarness.placement(): PipPlacement = (project.clip(pip) as MediaClip).pip!!

    @Test
    fun `Shape opens four choices, each shown at once and kept as one undo step`() {
        val h = show()
        val before = h.placement()
        tapBar(EditAction.SHAPE)
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.PIP_SHAPE)
        // The labels say what each is, in words.
        for (label in listOf("Landscape", "Portrait", "Circle", "Cloud")) compose.onNodeWithText(label).assertExists()
        panel(pipShapeTag(PipShapeChoice.LANDSCAPE)).assertIsSelected()
        panel(pipShapeTag(PipShapeChoice.CIRCLE)).performClick()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before.copy(shape = PipShape.CIRCLE))
        panel(pipShapeTag(PipShapeChoice.CIRCLE)).assertIsSelected()
        panel(pipShapeTag(PipShapeChoice.LANDSCAPE)).assertIsNotSelected()
        panel(pipShapeTag(PipShapeChoice.PORTRAIT)).performClick()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before.copy(orientation = PipOrientation.PORTRAIT))
        panel(pipShapeTag(PipShapeChoice.CLOUD)).performClick()
        compose.waitForIdle()
        // A cloud keeps the rectangle's way for when the rectangle is chosen again.
        assertThat(h.placement()).isEqualTo(before.copy(shape = PipShape.CLOUD, orientation = PipOrientation.PORTRAIT))
        // A tap on the shape it already has changes nothing.
        panel(pipShapeTag(PipShapeChoice.CLOUD)).performClick()
        compose.waitForIdle()
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.state!!.panel).isNull()
        // Each choice was its own step: three undos go back to the landscape rectangle, in its corner at its size.
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before.copy(orientation = PipOrientation.PORTRAIT))
        h.actions.undo()
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before)
        assertThat(h.canUndo).isFalse()
    }

    @Test
    fun `a circle dragged on the preview stays a circle`() {
        val h = show()
        tapBar(EditAction.SHAPE)
        panel(pipShapeTag(PipShapeChoice.CIRCLE)).performClick()
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        val t = PipTouch.targetsAt(h.project, Fixtures.preset, 6_000).single { it.clipId == pip }
        // Its box is square on the screen.
        val aspect = h.project.shape.aspect
        assertThat(t.rect.w * aspect / t.rect.h).isWithin(1e-9).of(1.0)
        val size =
            compose
                .onNodeWithTag(PIP_TOUCH_TAG)
                .fetchSemanticsNode()
                .size
                .toSize()
        val from = Offset(((t.rect.x + t.rect.w / 2) * size.width).toFloat(), ((t.rect.y + t.rect.h / 2) * size.height).toFloat())
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(from)
            for (i in 1..10) moveTo(from + Offset(size.width * 0.03f * i, -size.height * 0.02f * i))
            up()
        }
        compose.waitForIdle()
        val after = h.placement()
        assertThat(after.inCorner).isFalse()
        assertThat(after.shape).isEqualTo(PipShape.CIRCLE)
    }

    @Test
    fun `on a very narrow window at twice the text size the four choices go in two rows of two, each name whole`() {
        val tops = narrowAndLarge("en")
        assertThat(tops[0]).isEqualTo(tops[1])
        assertThat(tops[2]).isEqualTo(tops[3])
        assertThat(tops[2]).isGreaterThan(tops[0])
        for (label in listOf("Landscape", "Portrait", "Circle", "Cloud")) compose.onNodeWithText(label).assertExists()
    }

    @Test
    fun `in Hindi too, on a very narrow window at twice the text size, every name is whole on one line`() {
        val tops = narrowAndLarge("hi")
        // Four across only when every name fits on its line there; else two rows of two.
        assertThat(tops.toSet().size == 1 || (tops[0] == tops[1] && tops[2] == tops[3] && tops[2] > tops[0])).isTrue()
        for (label in listOf("लैंडस्केप", "पोर्ट्रेट", "गोल", "बादल")) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose
                .onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertThat(layouts.single().lineCount).isEqualTo(1)
            assertThat(layouts.single().hasVisualOverflow).isFalse()
        }
    }

    private fun narrowAndLarge(language: String): List<Float> {
        val h = EditorHarness(project, Fixtures.preset)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(300.dp, 800.dp)) then DeviceConfigurationOverride.FontScale(2f) then
                    DeviceConfigurationOverride.Locales(LocaleList(language)),
            ) { ClearMovieTheme(dynamicColor = false) { h.Content() } }
        }
        compose.waitForIdle()
        h.playheadUs = 6_000_000
        h.state!!.selected = pip
        compose.waitForIdle()
        tapBar(EditAction.SHAPE)
        return PipShapeChoice.entries.map { panel(pipShapeTag(it)).fetchSemanticsNode().boundsInRoot.top }
    }

    @Test
    fun `on a phone, even at twice the text size, the four choices are side by side`() {
        // The names shrink to fit before the tiles ever wrap (at the usual size they fit whole, as the panel test shows).
        show(fontScale = 2f)
        tapBar(EditAction.SHAPE)
        val tops = PipShapeChoice.entries.map { panel(pipShapeTag(it)).fetchSemanticsNode().boundsInRoot.top }
        assertThat(tops.toSet()).hasSize(1)
    }

    private fun tapBar(action: EditAction) {
        val scroller = compose.onAllNodes(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)))
        if (scroller.fetchSemanticsNodes().isNotEmpty()) scroller.onFirst().performScrollToNode(hasTestTag(barActionTag(action)))
        compose.onNodeWithTag(barActionTag(action)).performClick()
        compose.waitForIdle()
    }

    private fun panel(tag: String): SemanticsNodeInteraction {
        val node = compose.onNodeWithTag(tag)
        val inScroll = compose.onAllNodes(hasTestTag(tag) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        return if (inScroll) node.performScrollTo() else node
    }
}
