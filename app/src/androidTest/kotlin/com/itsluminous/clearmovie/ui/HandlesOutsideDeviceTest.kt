package com.itsluminous.clearmovie.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.ui.editor.EditorActions
import com.itsluminous.clearmovie.ui.editor.EditorScreen
import com.itsluminous.clearmovie.ui.editor.EditorScreenState
import com.itsluminous.clearmovie.ui.editor.EditorUi
import com.itsluminous.clearmovie.ui.editor.Panel
import com.itsluminous.clearmovie.ui.editor.PlayheadUi
import com.itsluminous.clearmovie.ui.editor.timeline.TRIM_END_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TRIM_START_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * cm-handles-outside on a phone: at Fit all on a long video, a selected item
 * a few dp wide has its 12 dp trim handles drawn just outside it; dragging
 * either one trims that side of it, on the photos and videos row and on a
 * caption's row; and a tap on a neighbour that a handle's touch area reaches
 * over selects the neighbour.
 */
@RunWith(AndroidJUnit4::class)
class HandlesOutsideDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var project by mutableStateOf(HandlesOutsideProject.long())

    private val actions =
        object : EditorActions by HandlesOutsideProject.noActions {
            override fun edit(change: Project.() -> Project): Boolean {
                project = project.change()
                return true
            }
        }

    private val state =
        EditorScreenState(
            selected = HandlesOutsideProject.MIDDLE_PHOTO,
            zoom = ZoomState(msPerDp = 1.0, scrollMs = 0.0, fitAll = true, fitAllPressed = true),
            allRowsRequested = true,
        )

    @Before
    fun show() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                ClearMovieTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
                    val p = project
                    val schedule = remember(p) { PreviewSchedule.of(RenderPlanBuilder(RenderHarness.preset).build(p)) }
                    EditorScreen(
                        ui = EditorUi(project = p, preset = RenderHarness.preset, schedule = schedule, canUndo = true),
                        title = "Long video",
                        playhead = PlayheadUi(0, schedule.durationUs, false),
                        preview = { m -> Box(m) },
                        thumbnail = { _, _ -> null },
                        actions = actions,
                        state = state,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun bounds(tag: String): DpRect = compose.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()

    private fun durationOf(id: ClipId) = project.requireClip(id).durationMs

    private fun startOf(id: ClipId) = project.requireClip(id).startMs

    private fun select(id: ClipId) {
        compose.runOnIdle { state.selected = id }
        compose.waitForIdle()
    }

    /** A drag of the finger from [from] by [dx], slow enough to be a drag. */
    private fun drag(
        from: Offset,
        dx: Dp,
    ) {
        val px = with(compose.density) { dx.toPx() }
        compose.onRoot().performTouchInput { swipe(from, from + Offset(px, 0f), durationMillis = 500) }
        compose.waitForIdle()
    }

    private fun DpRect.centrePx(): Offset = with(compose.density) { Offset(((left + right) / 2).toPx(), ((top + bottom) / 2).toPx()) }

    /** The selected item and its two handles: the handles 12 dp wide, just outside the item's edges. */
    private fun assertHandlesOutside(id: ClipId): DpRect {
        val item = bounds(clipTag(id))
        val start = bounds(TRIM_START_TAG)
        val end = bounds(TRIM_END_TAG)
        assertWithMessage("the item is tiny at Fit all: ${item.width}").that(item.width.value).isLessThan(48f)
        assertThat(start.width.value).isWithin(0.6f).of(12f)
        assertThat(end.width.value).isWithin(0.6f).of(12f)
        // Outside, leaving the item in sight: no more than its 1 dp side gap over it, and two pixels of rounding (the
        // item's place and width, and the handle's place, are each rounded to whole pixels).
        val pixel = 2f / compose.density.density
        assertWithMessage("start handle ${start.left}..${start.right}, item ${item.left}..${item.right}")
            .that(start.right.value)
            .isAtMost(item.left.value + 1f + pixel)
        assertWithMessage("end handle ${end.left}..${end.right}, item ${item.left}..${item.right}")
            .that(end.left.value)
            .isAtLeast(item.right.value - 1f - pixel)
        return item
    }

    @Test
    fun draggingATinyPhotosOutsideHandlesTrimsEachSide() {
        val id = HandlesOutsideProject.MIDDLE_PHOTO
        val item = assertHandlesOutside(id)
        val msPerDp = durationOf(id) / item.width.value.toDouble()
        val before = durationOf(id)
        // The end handle 30 dp right: the photo plays 30 dp longer.
        drag(bounds(TRIM_END_TAG).centrePx(), 30.dp)
        val longer = durationOf(id)
        assertWithMessage("end trimmed from $before ms by 30 dp of $msPerDp ms")
            .that(longer.toDouble())
            .isWithin(30 * msPerDp * 0.2)
            .of(before + 30 * msPerDp)
        assertThat(state.selected).isEqualTo(id)
        // The start handle 20 dp right: it starts later and is shorter by that much, and it is still selected.
        drag(bounds(TRIM_START_TAG).centrePx(), 20.dp)
        assertWithMessage("start trimmed from $longer ms by 20 dp")
            .that(durationOf(id).toDouble())
            .isWithin(20 * msPerDp * 0.2)
            .of(longer - 20 * msPerDp)
        assertThat(state.selected).isEqualTo(id)
    }

    @Test
    fun draggingATinyCaptionsOutsideEndHandleTrimsItsEnd() {
        val id = HandlesOutsideProject.CAPTION
        select(id)
        val item = assertHandlesOutside(id)
        val msPerDp = durationOf(id) / item.width.value.toDouble()
        val before = durationOf(id)
        drag(bounds(TRIM_END_TAG).centrePx(), 30.dp)
        assertWithMessage("caption end trimmed from $before ms by 30 dp")
            .that(durationOf(id).toDouble())
            .isWithin(30 * msPerDp * 0.2)
            .of(before + 30 * msPerDp)
        assertThat(startOf(id)).isEqualTo(60_000L)
    }

    @Test
    fun aTapOnANeighbourUnderAHandlesTouchAreaSelectsTheNeighbour() {
        val id = HandlesOutsideProject.MIDDLE_PHOTO
        assertHandlesOutside(id)
        val end = bounds(TRIM_END_TAG)
        // 6 dp past the drawn end handle: inside its 48 dp touch area, on a neighbour.
        val x = end.right + 6.dp
        val y = (end.top + end.bottom) / 2
        val neighbour =
            (31..40).map { ClipId("m$it") }.single { n ->
                val b = bounds(clipTag(n))
                x >= b.left && x < b.right
            }
        val before = durationOf(id)
        compose.onRoot().performTouchInput { click(with(compose.density) { Offset(x.toPx(), y.toPx()) }) }
        compose.waitForIdle()
        assertThat(state.selected).isEqualTo(neighbour)
        // Nothing trimmed.
        assertThat(durationOf(id)).isEqualTo(before)
    }

    @Test
    fun theFirstItemsOutsideStartHandleNeverCoversIt() {
        select(HandlesOutsideProject.FIRST)
        assertHandlesOutside(HandlesOutsideProject.FIRST)
        select(HandlesOutsideProject.VOICE)
        assertHandlesOutside(HandlesOutsideProject.VOICE)
    }

    @Test
    fun aHoldOnANeighbourUnderAHandlesTouchAreaOpensTheNeighboursMenu() {
        val id = HandlesOutsideProject.MIDDLE_PHOTO
        assertHandlesOutside(id)
        val start = bounds(TRIM_START_TAG)
        // 6 dp before the drawn start handle: inside its touch area, on a neighbour.
        val x = start.left - 6.dp
        val y = (start.top + start.bottom) / 2
        val neighbour =
            (20..29).map { ClipId("m$it") }.single { n ->
                val b = bounds(clipTag(n))
                x >= b.left && x < b.right
            }
        val before = durationOf(id)
        compose.onRoot().performTouchInput { longClick(with(compose.density) { Offset(x.toPx(), y.toPx()) }) }
        compose.waitForIdle()
        assertThat(state.selected).isEqualTo(neighbour)
        assertThat(state.panel?.panel).isEqualTo(Panel.ITEM_MENU)
        assertThat(durationOf(id)).isEqualTo(before)
    }

    @Test
    fun aTapOrAHoldOnAnOutsideHandleItselfIsTheHandleNeverTheNeighbourUnderIt() {
        val id = HandlesOutsideProject.MIDDLE_PHOTO
        assertHandlesOutside(id)
        val before = durationOf(id)
        // A tap on the drawn end handle, which lies over the next item: the photo stays selected, nothing changes.
        compose.onRoot().performTouchInput { click(bounds(TRIM_END_TAG).centrePx()) }
        compose.waitForIdle()
        assertThat(state.selected).isEqualTo(id)
        assertThat(state.panel).isNull()
        // Held still on the drawn start handle, then slid left: it trims the photo's start; no neighbour moves.
        val order = project.mainLayout().map { it.clip.id }
        val from = bounds(TRIM_START_TAG).centrePx()
        val px = with(compose.density) { 20.dp.toPx() }
        compose.onRoot().performTouchInput {
            down(from)
            advanceEventTime(700)
            repeat(10) { moveBy(Offset(-px / 10, 0f), delayMillis = 30) }
            up()
        }
        compose.waitForIdle()
        assertThat(state.selected).isEqualTo(id)
        assertThat(state.panel).isNull()
        assertWithMessage("start dragged left 20 dp from $before ms").that(durationOf(id)).isGreaterThan(before)
        assertThat(project.mainLayout().map { it.clip.id }).isEqualTo(order)
    }
}
