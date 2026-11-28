package com.itsluminous.clearmovie.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.ThumbPlan
import com.itsluminous.clearmovie.ui.editor.timeline.ThumbPlanKey
import com.itsluminous.clearmovie.ui.editor.timeline.TimelineZoom
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.plusTag
import com.itsluminous.clearmovie.ui.editor.timeline.thumbTag
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The zoom the editor opens with (cm-timeline-default-zoom): a video with a
 * long clip used to open at fit all, squeezing its photos to slivers. It now
 * opens at a normal scale from 0:00, a photo of the default 3 s one whole
 * thumbnail wide, and scrolls for the rest; Zoom out and Fit all still show
 * the whole video.
 */
@RunWith(RobolectricTestRunner::class)
// A screen larger than every size tried, so the forced sizes keep the screen's density (dp measured here are the timeline's).
@Config(qualifiers = "w1300dp-h1300dp")
class OpeningZoomScreenTest {
    @get:Rule
    val compose = createComposeRule()

    /** Four photos around a 5-minute video, without a preset, as kupraki's report describes. */
    private val media =
        listOf(
            Fixtures.photo("p1"),
            Fixtures.photo("p2"),
            Fixtures.video("long", 5 * 60_000),
            Fixtures.photo("p3"),
            Fixtures.photo("p4"),
        )
    private val longVideo: Project = Fixtures.blankWith(*media.toTypedArray())

    private var size by mutableStateOf(DpSize(411.dp, 891.dp))

    private fun show(
        h: EditorHarness,
        tester: StateRestorationTester? = null,
    ): EditorHarness {
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                ClearMovieTheme(dynamicColor = false) { h.Content() }
            }
        }
        if (tester != null) tester.setContent(content) else compose.setContent(content)
        compose.waitForIdle()
        return h
    }

    /** The laid-out width of [id]'s item on the timeline, in dp, not clipped by the screen. */
    private fun widthOf(id: String): Double =
        compose
            .onNodeWithTag(clipTag(ClipId(id)), useUnmergedTree = true)
            .fetchSemanticsNode()
            .size.width / compose.density.density.toDouble()

    private fun leftOf(id: String): Float =
        compose
            .onNodeWithTag(clipTag(ClipId(id)), useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot.left / compose.density.density

    private fun bar(action: EditAction) =
        compose
            .onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)))
            .performScrollToNode(hasTestTag(barActionTag(action)))
            .let { compose.onNodeWithTag(barActionTag(action)) }

    private fun assertOpening(h: EditorHarness) {
        val z = h.state!!.zoom!!
        assertThat(z.opening).isTrue()
        assertThat(z.fitAll).isFalse()
        assertThat(1000 / z.msPerDp).isWithin(1e-6).of(TimelineZoom.OPENING_DP_PER_SECOND)
        // Each photo is one whole thumbnail wide (96 dp), not the 3 dp sliver of fit all.
        for (p in listOf("p1", "p2")) assertThat(widthOf(p)).isWithin(1.0).of(96.0)
    }

    @Test
    fun `a long video opens at the normal scale from 0_00, with its photos a thumbnail wide`() {
        // A phone held upright, held sideways, and a tablet: one composition, a new editor (and harness) per size.
        var current by mutableStateOf<EditorHarness?>(null)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                ClearMovieTheme(dynamicColor = false) { current?.let { h -> key(h) { h.Content() } } }
            }
        }
        for (s in listOf(DpSize(411.dp, 891.dp), DpSize(891.dp, 411.dp), DpSize(1280.dp, 800.dp))) {
            size = s
            val h = EditorHarness(longVideo, null)
            current = h
            compose.waitForIdle()
            assertOpening(h)
            assertThat(h.state!!.zoom!!.scrollMs).isEqualTo(0.0)
            // The first photo starts at the timeline's start, right after the row icons.
            val timeline =
                compose
                    .onNodeWithTag(TIMELINE_TAG)
                    .fetchSemanticsNode()
                    .boundsInRoot.left / compose.density.density
            assertThat(leftOf("p1") - timeline).isWithin(16f).of(48f)
            // Zoom out and Fit all are there, and Fit all shows the whole video as before.
            bar(EditAction.ZOOM_OUT).assertIsEnabled()
            bar(EditAction.FIT_ALL).assertIsEnabled().performClick()
            compose.waitForIdle()
            assertThat(h.state!!.zoom!!.fitAll).isTrue()
            // At fit all the photo is a sliver again (3 to 5 dp), as it opened before.
            assertThat(widthOf("p1")).isWithin(1.0).of(3_000 / h.state!!.zoom!!.msPerDp)
            assertThat(widthOf("p1")).isLessThan(8.0)
            bar(EditAction.ZOOM_OUT).assertIsNotEnabled()
        }
    }

    @Test
    fun `zoom out from the opening zoom reaches fit all`() {
        val h = show(EditorHarness(longVideo, null))
        repeat(20) {
            val out = bar(EditAction.ZOOM_OUT)
            if (h.state!!.zoom!!.fitAll) return@repeat
            out.performClick()
            compose.waitForIdle()
        }
        assertThat(h.state!!.zoom!!.fitAll).isTrue()
        assertThat(h.state!!.zoom!!.opening).isFalse()
    }

    @Test
    fun `a new video that gets a long clip after it opens stays at the normal scale`() {
        // A new video opens empty, then its photos and video arrive (the gallery pick is taken in after the editor
        // shows): the opening zoom is worked out again for the new length instead of staying fit all.
        val h = show(EditorHarness(ProjectFactory.blank(Fixtures.PROJECT_ID), null))
        assertThat(h.state!!.zoom!!.opening).isTrue()
        compose.runOnIdle { h.actions.edit { addToMain(media) } }
        compose.waitForIdle()
        assertOpening(h)
    }

    @Test
    fun `a short video that fits opens at fit all`() {
        val short = Fixtures.blankWith(Fixtures.photo("p1"), Fixtures.photo("p2"), Fixtures.photo("p3"))
        val h = show(EditorHarness(short, null))
        val z = h.state!!.zoom!!
        assertThat(z.fitAll).isTrue()
        assertThat(z.msPerDp).isWithin(1e-6).of(TimelineZoom.fitAllMsPerDp(9_000, h.state!!.spanWidth!!))
        bar(EditAction.ZOOM_OUT).assertIsNotEnabled()
        // Adding the long video then shows it at the normal scale, not squeezed.
        compose.runOnIdle { h.actions.edit { addToMain(listOf(Fixtures.video("long", 5 * 60_000))) } }
        compose.waitForIdle()
        assertThat(h.state!!.zoom!!.fitAll).isFalse()
        assertThat(1000 / h.state!!.zoom!!.msPerDp).isWithin(1e-6).of(TimelineZoom.OPENING_DP_PER_SECOND)
    }

    @Test
    fun `the opening zoom stays through a turn of the phone and a restore, a zoom of the user's own too`() {
        val tester = StateRestorationTester(compose)
        val h = show(EditorHarness(longVideo, null), tester)
        size = DpSize(891.dp, 411.dp)
        compose.waitForIdle()
        assertOpening(h)
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertOpening(h)
        // A zoom of the user's own is kept as it is, and is no longer the opening zoom.
        bar(EditAction.ZOOM_IN).performClick()
        compose.waitForIdle()
        val zoomed = h.state!!.zoom!!
        assertThat(zoomed.opening).isFalse()
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertThat(h.state!!.zoom!!.opening).isFalse()
        assertThat(h.state!!.zoom!!.msPerDp).isWithin(1e-9).of(zoomed.msPerDp)
    }

    /** Each photo's strip is one picture ("<zoom step>:<pictures>" ends ":1"), not one and a sliver of a second. */
    private fun assertOnePicturePerPhoto() {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        for (p in listOf("p1", "p2")) assertThat(planOf(p)).endsWith(":1")
    }

    private fun planOf(id: String): String? {
        val node = compose.onAllNodesWithTag(thumbTag(ClipId(id)), useUnmergedTree = true)[0].fetchSemanticsNode()
        return (listOf(node) + node.children).firstNotNullOfOrNull { it.config.getOrElseNullable(ThumbPlanKey) { null } }
    }

    @Test
    fun `held sideways, at the opening zoom each photo is still one picture`() {
        // The slimmer rows of a window under 480 dp tall: 75 dp pictures, and the zoom step's scale (1.5 apart) would
        // plan a 96 dp photo as 117 dp, two pictures.
        size = DpSize(891.dp, 411.dp)
        show(EditorHarness(longVideo, null))
        assertOnePicturePerPhoto()
    }

    @Test
    fun `a zoom that ends in the step it started in still re-counts the pictures`() {
        // Held sideways (75 dp pictures): at 21.4 ms a dp a 3 s photo is 140 dp, two pictures; the opening scale
        // (31.25) is in the same zoom step, and there the photo is 96 dp, one picture.
        size = DpSize(891.dp, 411.dp)
        val h = show(EditorHarness(longVideo, null))
        compose.runOnIdle { h.state!!.zoom = ZoomState(3_000 / 140.0, 0.0, fitAll = false) }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertThat(ThumbPlan.bucketOf(3_000 / 140.0)).isEqualTo(ThumbPlan.bucketOf(TimelineZoom.openingScaleMsPerDp))
        assertThat(planOf("p1")).endsWith(":2")
        compose.runOnIdle { h.state!!.zoom = TimelineZoom.opening(longVideo.mainLayout().last().endMs, h.state!!.spanWidth!!) }
        compose.waitForIdle()
        assertOnePicturePerPhoto()
    }

    @Test
    fun `at the opening zoom each photo is one picture, and a selected photo gets its plus on both sides on screen`() {
        val h = show(EditorHarness(longVideo, null))
        assertOnePicturePerPhoto()
        // Photo 2 selected: its "+" before and after are whole on screen, past its trim handles.
        compose.runOnIdle { h.state!!.selected = ClipId("p2") }
        compose.waitForIdle()
        val i =
            h.project.main.clips
                .indexOfFirst { it.id == ClipId("p2") }
        val dp = compose.density.density
        val t = compose.onNodeWithTag(TIMELINE_TAG).fetchSemanticsNode().boundsInRoot
        for (tag in listOf(plusTag(i), plusTag(i + 1))) {
            val b = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertThat(b.left).isAtLeast(t.left + 48 * dp - 1)
            assertThat(b.right).isAtMost(t.right + 1)
            assertThat((b.right - b.left) / dp).isAtLeast(47.5f)
        }
        // The opening zoom is still the opening zoom: selecting moved the view only as far as the "+" needed.
        assertThat(h.state!!.zoom!!.opening).isTrue()
    }

    @Test
    fun `Zoom out and Fit all are off whenever the whole video is already on screen`() {
        // A short video opens at fit all; selecting its first photo moves the view past the start for its "+",
        // which leaves fit all by its flag, but not by its scale: Zoom out and Fit all would do nothing.
        val short = Fixtures.blankWith(Fixtures.photo("p1"), Fixtures.photo("p2"), Fixtures.photo("p3"))
        val h = show(EditorHarness(short, null))
        compose.runOnIdle { h.state!!.selected = ClipId("p1") }
        compose.waitForIdle()
        compose.runOnIdle { h.state!!.selected = null }
        compose.waitForIdle()
        bar(EditAction.ZOOM_OUT).assertIsNotEnabled()
        bar(EditAction.FIT_ALL).assertIsNotEnabled()
        bar(EditAction.ZOOM_IN).assertIsEnabled()
    }
}
