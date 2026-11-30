package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpRect
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.Clip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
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
 * Split on a music item and a voice item in the real app (cm-split-all-audio-video): each has Split right after
 * Trim on its bar; Split, then Split here, makes two items on the same row that meet where the one was cut and
 * add up to its length; one Undo makes it one item again.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SplitDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val music = ClipId("music${RandomIds.next().take(8)}")
    private val voice = ClipId("voice${RandomIds.next().take(8)}")

    @Before
    fun setUp() {
        h.setUp()
        val sound = MediaRef.Store(h.insert("fixtures/speech.m4a", "audio/mp4").toString())
        runBlocking {
            val p =
                ProjectFactory
                    .blank(ProjectId(RandomIds.next()))
                    .addToMain(listOf(h.photo(12_000)))
                    .addTimedClip(AudioClip(music, sound, startMs = 1_000, durationMs = 3_000, sourceDurationMs = 3_000), AudioRole.MUSIC)
                    .addTimedClip(AudioClip(voice, sound, startMs = 6_000, durationMs = 3_000, sourceDurationMs = 3_000), AudioRole.VOICE)
            assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
        }
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    private fun open(): Project? = h.app.projectRepository.open.value

    private fun rowOf(id: ClipId): TrackId? = open()?.trackOf(id)?.id

    private fun itemsOn(row: TrackId): List<Clip> = open()?.track(row)?.clips.orEmpty()

    @Test
    fun musicAndVoiceItemsSplitInTwoOnTheirRowAndOneUndoJoinsThemAgain() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(music)) && exists(clipTag(voice)) } }
            for (id in listOf(music, voice)) {
                val row = checkNotNull(rowOf(id))
                val before = itemsOn(row).single { it.id == id }
                // The bar is the item's own once it shows Split and, on the voice item only, Change voice (its first
                // button, so always on screen; Lower for talk can be scrolled out of a narrow phone's bar).
                select(id, music = id == music)
                read {
                    val trim = bounds(barActionTag(EditAction.TRIM))
                    val split = bounds(barActionTag(EditAction.SPLIT))
                    // The next button: past Trim, no more than the bar's 8 dp spacing away.
                    assertWithMessage("Split ${split.left}..${split.right} right after Trim ${trim.left}..${trim.right}")
                        .that(split.left >= trim.right && (split.left - trim.right).value <= 8f)
                        .isTrue()
                }
                tapUntil(barActionTag(EditAction.SPLIT)) { exists(PANEL_DONE_TAG) }
                tapUntil(PANEL_DONE_TAG) { itemsOn(row).size == 2 }
                val parts = itemsOn(row)
                assertWithMessage("$id parts").that(parts.map { it.startMs to it.endMs }.first().first).isEqualTo(before.startMs)
                assertThat(parts[0].endMs).isEqualTo(parts[1].startMs)
                assertThat(parts[1].endMs).isEqualTo(before.endMs)
                assertThat(parts.map { (it as AudioClip).trimStartMs }).containsExactly(0L, parts[0].durationMs).inOrder()
            }
            // One Undo takes back the voice item's split only.
            tapUntil(UNDO_TAG) { itemsOn(checkNotNull(rowOf(voice))).size == 1 }
            assertThat(itemsOn(checkNotNull(rowOf(voice))).single().durationMs).isEqualTo(3_000)
            assertThat(itemsOn(checkNotNull(rowOf(music)))).hasSize(2)
        }
    }

    /** Taps the item until its bar is up: Split, with Change voice on a voice item and without on a music item. */
    private fun select(
        id: ClipId,
        music: Boolean,
    ) {
        val up = { exists(barActionTag(EditAction.SPLIT)) && exists(barActionTag(EditAction.CHANGE_VOICE)) == !music }
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (!notYetIfBusy(up)) {
            check(System.currentTimeMillis() < end) { "the bar of $id never came up" }
            // TalkBack's click: it selects the item wherever it is (on a small screen its row can be scrolled out of
            // view or under the preview, where a tap would land on something else).
            runCatching { compose.onNodeWithTag(clipTag(id)).performSemanticsAction(SemanticsActions.OnClick) }
            val settle = System.currentTimeMillis() + SETTLE_MS
            while (!notYetIfBusy(up) && System.currentTimeMillis() < settle) Thread.sleep(100)
        }
    }

    /** Taps [tag] (again only while [done] is false and a tap had time to land) until [done]. */
    private fun tapUntil(
        tag: String,
        done: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (!notYetIfBusy(done)) {
            check(System.currentTimeMillis() < end) { "tapping $tag never got there" }
            try {
                node(tag).performClick()
            } catch (e: ComposeNotIdleException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: ComposeTimeoutException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: AssertionError) {
                if (System.currentTimeMillis() > end) throw e
            }
            val settle = System.currentTimeMillis() + SETTLE_MS
            while (!notYetIfBusy(done) && System.currentTimeMillis() < settle) Thread.sleep(100)
        }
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
        const val SETTLE_MS = 3_000L
    }
}
