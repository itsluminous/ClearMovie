package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.Transition
import com.itsluminous.clearmovie.domain.model.TransitionKind
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.mainSlot
import com.itsluminous.clearmovie.domain.model.setTransition
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.editor.PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.TIME_TAG
import com.itsluminous.clearmovie.ui.editor.animationTabTag
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.markerTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The transition marker in the real app (cm-animation-icon-tap): a real tap
 * on the small bow tie between two items is a tap on the item under it (it is
 * selected and the cursor moves into it), no panel opens, and the bar's
 * Animation and Transition still open theirs.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class TransitionMarkerTapDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private var totalUs = 0L
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
        project =
            runBlocking {
                val preset = requireNotNull(h.app.presetStore.effectivePreset(h.presetId))
                val base =
                    ProjectFactory
                        .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(h.presetId))
                        .addToMain(h.typicalItems())
                val photo = base.mainClips.first { it is PhotoClip }
                val p = base.setTransition(photo.id, Transition(TransitionKind.CROSSFADE, 1000))
                assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
                p
            }
        totalUs = h.plannedUs(project)
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    @Test
    fun aTapOnTheTransitionMarkerSelectsTheItemAndOpensNothingAndTheBarStillOpensAnimation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            this.scenario = scenario
            upright(scenario)
            poll(LAUNCH_TIMEOUT_MS) { live(TIMELINE_ROWS_TAG) != null && live(TIME_TAG) != null }
            val photo = project.mainClips.first { it is PhotoClip }
            val slot = requireNotNull(project.mainSlot(photo.id))
            val marker = markerTag(slot.index + 1)
            poll { live(marker) != null }
            // Drawn only: no click and no button role for TalkBack, just what it is.
            val node = live(marker)!!
            assertThat(node.config.getOrNull(SemanticsActions.OnClick)).isNull()
            assertThat(node.config.getOrNull(SemanticsProperties.Role)).isNull()
            assertThat(node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).isNotEmpty()
            assertThat(selected(clipTag(photo.id))).isFalse()

            press(marker)
            // The photo, where the overlap starts, is selected and the cursor moves into it, as a tap on it does.
            poll { selected(clipTag(photo.id)) }
            poll { positionUs() in Range.closed(slot.startMs * 1000, slot.endMs * 1000) }
            runFor(1000)
            assertThat(live(PANEL_TAG)).isNull()

            // The bar's Animation is the way to change it.
            click(barActionTag(EditAction.ANIMATION))
            poll { live(PANEL_TAG) != null && live(animationTabTag(AnimSlot.START)) != null }
        }
    }

    private fun selected(tag: String): Boolean = live(tag)?.config?.getOrNull(SemanticsProperties.Selected) == true

    /** The button's own click, as TalkBack or a tap on it gives it (the bar may need scrolling to show it). */
    private fun click(tag: String) {
        poll { live(tag) != null }
        var done = false
        scenario.onActivity { activity ->
            done = find(activity, tag)
                ?.config
                ?.getOrNull(SemanticsActions.OnClick)
                ?.action
                ?.invoke() == true
        }
        assertThat(done).isTrue()
    }

    /** A real tap on the middle of [tag], from the shell. */
    private fun press(tag: String) {
        val node = live(tag) ?: error("no $tag")
        val box = node.boundsInWindow
        val origin = node.positionOnScreen - node.positionInWindow
        val x = origin.x + box.center.x
        val y = origin.y + box.center.y
        automation.executeShellCommand("input tap ${x.toInt()} ${y.toInt()}").use { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).readBytes()
        }
    }

    /** Where the preview is, from the play bar's progress. */
    private fun positionUs(): Long {
        val node = live(TIME_TAG) ?: error("no play bar time")
        return (node.config[SemanticsProperties.ProgressBarRangeInfo].current.toDouble() * totalUs).toLong()
    }

    /** The node tagged [tag] as the app has it now (on its main thread), or null. */
    private fun live(tag: String): SemanticsNode? {
        var found: SemanticsNode? = null
        scenario.onActivity { activity -> found = find(activity, tag) }
        return found
    }

    /** The node tagged [tag] in [activity]'s windows, or null; on the main thread. */
    private fun find(
        activity: MainActivity,
        tag: String,
    ): SemanticsNode? {
        val roots = ArrayDeque<View>(listOf(activity.window.decorView))
        while (roots.isNotEmpty()) {
            val v = roots.removeFirst()
            if (v is ViewRootForTest) {
                val nodes = ArrayDeque(listOf(v.semanticsOwner.unmergedRootSemanticsNode))
                while (nodes.isNotEmpty()) {
                    val n = nodes.removeFirst()
                    if (n.config.getOrNull(SemanticsProperties.TestTag) == tag) return n
                    nodes.addAll(n.children)
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) roots.addLast(v.getChildAt(i))
        }
        return null
    }

    /** Waits for [check], asked every 50 ms, moving the app's frames on with the test's clock. */
    private fun poll(
        timeoutMs: Long = TIMEOUT_MS,
        check: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!runCatching(check).getOrDefault(false)) {
            check(System.currentTimeMillis() < end) { "still not so after $timeoutMs ms" }
            Thread.sleep(FRAME_MS)
            compose.mainClock.advanceTimeBy(FRAME_MS)
        }
    }

    private fun runFor(ms: Long) {
        repeat((ms / FRAME_MS).toInt()) {
            Thread.sleep(FRAME_MS)
            compose.mainClock.advanceTimeBy(FRAME_MS)
        }
    }

    private fun upright(scenario: ActivityScenario<MainActivity>) {
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        poll(LAUNCH_TIMEOUT_MS) {
            var turned = false
            scenario.onActivity { turned = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
            turned
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val FRAME_MS = 50L
    }
}
