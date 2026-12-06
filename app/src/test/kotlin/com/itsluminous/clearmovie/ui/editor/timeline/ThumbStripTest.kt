package com.itsluminous.clearmovie.ui.editor.timeline

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MainClip
import com.itsluminous.clearmovie.domain.model.VideoClip
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A trimmed item keeps its pictures (cm-trim-thumb-delay): the strip never goes blank (the tile's own blue)
 * while the pictures for its new part are loaded, draws only pictures of the part still shown, and asks only for
 * the cells no loaded picture covers.
 */
@RunWith(RobolectricTestRunner::class)
class ThumbStripTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Answers at once while open; while [held], a request waits for ever, as a slow file does. While [stuck], a
     * request waits for [release] and cannot be cancelled meanwhile, as a frame being decoded cannot.
     */
    private class Loader {
        var held = false
        var stuck = false
        val release = CompletableDeferred<Unit>()
        val asked = mutableListOf<Pair<MainClip, Long>>()

        suspend fun load(
            clip: MainClip,
            ms: Long,
        ): Bitmap? {
            asked += clip to ms
            if (held) awaitCancellation()
            if (stuck) withContext(NonCancellable) { release.await() }
            return Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
        }
    }

    private val msPerDp = TimelineZoom.openingScaleMsPerDp
    private val video = VideoClip(ClipId("v"), Fixtures.media("v"), sourceDurationMs = 30_000)

    private fun show(loader: Loader): (MainClip) -> Unit {
        var clip by mutableStateOf<MainClip>(video)
        compose.setContent {
            val widthDp = clip.durationMs / msPerDp
            ThumbStripContent(clip, widthDp, msPerDp, loader::load, Modifier.requiredSize(widthDp.dp, 64.dp).testTag("strip"))
        }
        compose.waitForIdle()
        return { clip = it }
    }

    /** The file time each cell draws, null where it draws nothing. */
    private fun drawn(): List<Long?> =
        compose
            .onAllNodesWithTag("strip", useUnmergedTree = true)[0]
            .fetchSemanticsNode()
            .let { node -> (listOf(node) + node.children).firstNotNullOf { it.config.getOrElseNullable(ThumbDrawnKey) { null } } }

    private fun blank(): Int = drawn().count { it == null }

    /** Lets the strip see the change, then moves the clock past its waits. */
    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ThumbPlan.SETTLE_MS * 4)
        compose.waitForIdle()
    }

    @Test
    fun `a trimmed video keeps its pictures while the new ones load`() {
        val loader = Loader()
        val set = show(loader)
        assertThat(blank()).isEqualTo(0)
        val first = loader.asked.map { it.second }.toSet()
        for (trimmed in listOf(video.copy(trimStartMs = 2_300), video.copy(trimStartMs = 2_300, trimEndMs = 24_100))) {
            loader.held = true
            loader.asked.clear()
            set(trimmed)
            settle()
            // Before the fix every cell was blank here: the loaded pictures belonged to the untrimmed item.
            assertWithMessage("cells drawn with no picture after $trimmed").that(blank()).isEqualTo(0)
            // And every cell draws a picture of the part still shown, never one the trim cut off (a stand-in may be
            // one only when no loaded picture is inside the part, which a 2.3 s trim of 30 s never leaves).
            for (t in drawn()) assertThat(t).isIn(trimmed.trimStartMs until trimmed.trimEndMs)
            // Every picture asked for is a new one, from the part still shown.
            for ((clip, ms) in loader.asked) {
                assertThat(ms).isNotIn(first)
                assertThat(ms).isIn(trimmed.trimStartMs until trimmed.trimEndMs)
                assertThat(clip).isEqualTo(trimmed)
            }
        }
    }

    @Test
    fun `a trim asks only for the cells no loaded picture covers`() {
        val loader = Loader()
        val set = show(loader)
        val before = loader.asked.size
        loader.asked.clear()
        val trimmed = video.copy(trimStartMs = 2_300)
        set(trimmed)
        settle()
        // A 2.3 s trim of a 30 s video moves every cell's time; at most a cell or two show a part not loaded yet.
        assertWithMessage("asked ${loader.asked.map { it.second }} of $before").that(loader.asked.size).isAtMost(2)
        assertThat(blank()).isEqualTo(0)
    }

    @Test
    fun `a picture that finishes decoding after the item changed again leaves the new pictures alone`() {
        val loader = Loader()
        val set = show(loader)
        val untrimmed = drawn()
        // A trim past the first picture that needs a picture no loaded one covers, planned as the strip plans it.
        val cellDp = 64 * 4.0 / 3
        val settledMsPerDp = ThumbPlan.msPerDpOf(ThumbPlan.bucketOf(msPerDp))
        val trimmed =
            (1_000L..10_000L step 100).map { video.copy(trimStartMs = it) }.first { v ->
                val cells = ThumbPlan.cells(v.durationMs / msPerDp, cellDp)
                val drawnCellDp = v.durationMs / settledMsPerDp / cells
                val window = ThumbPlan.window(v, drawnCellDp, settledMsPerDp)
                ThumbPlan.frameTimes(v, cells, drawnCellDp, settledMsPerDp).any {
                    ThumbPlan.reuse(it, window, untrimmed.filterNotNull()) ==
                        null
                }
            }
        assertThat(untrimmed.first()).isLessThan(trimmed.trimStartMs)
        loader.stuck = true
        set(trimmed)
        settle()
        // The trim's new picture is still being decoded when the trim is undone.
        assertThat(loader.asked.last().first).isEqualTo(trimmed)
        set(video)
        settle()
        loader.release.complete(Unit)
        settle()
        // The trimmed plan's late clean-up kept the untrimmed item's own pictures, its first part's among them.
        assertThat(drawn()).isEqualTo(untrimmed)
    }

    /** Strips for [clips], one row, sharing one pool as the timeline's do; returns a setter for the items. */
    private fun showRow(
        loader: Loader,
        pool: StripPool?,
    ): (List<MainClip>) -> Unit {
        var clips by mutableStateOf<List<MainClip>>(listOf(video))
        compose.setContent {
            Column {
                for (c in clips) {
                    key(c.id) {
                        val widthDp = c.durationMs / msPerDp
                        ThumbStripContent(
                            c,
                            widthDp,
                            msPerDp,
                            loader::load,
                            Modifier.requiredSize(widthDp.dp, 64.dp).testTag("strip-${c.id.value}"),
                            pool,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        return { clips = it }
    }

    private fun drawn(id: String): List<Long?> =
        compose
            .onAllNodesWithTag("strip-$id", useUnmergedTree = true)[0]
            .fetchSemanticsNode()
            .let { node -> (listOf(node) + node.children).firstNotNullOf { it.config.getOrElseNullable(ThumbDrawnKey) { null } } }

    /** Splits [video] at 12 s and duplicates it while no new picture can load. */
    private fun splitAndDuplicate(pool: StripPool?): Loader {
        val loader = Loader()
        val set = showRow(loader, pool)
        loader.held = true
        loader.asked.clear()
        // The item keeps its id and first part; the second part and the copy are new items.
        set(listOf(video.copy(trimEndMs = 12_000), video.copy(id = ClipId("v2"), trimStartMs = 12_000), video.copy(id = ClipId("v3"))))
        settle()
        return loader
    }

    @Test
    fun `a split's second part and a duplicate start with the pictures already loaded`() {
        val loader = splitAndDuplicate(StripPool())
        // Every cell of both new strips draws a picture of its own part, while nothing new has loaded.
        assertThat(drawn("v2")).doesNotContain(null)
        for (t in drawn("v2")) assertThat(t).isIn(12_000L until 30_000L)
        assertThat(drawn("v3")).doesNotContain(null)
        // The duplicate has the same pictures, so it asks for none; the second part asks only where its own times
        // fall between the pictures loaded (a 12 s cut of 30 s: at most two).
        assertThat(loader.asked.map { it.first.id }).doesNotContain(ClipId("v3"))
        assertThat(loader.asked.count { it.first.id == ClipId("v2") }).isAtMost(2)
    }

    @Test
    fun `without the pool a split's second part and a duplicate start blank, as before`() {
        splitAndDuplicate(null)
        assertThat(drawn("v2").toSet()).containsExactly(null)
        assertThat(drawn("v3").toSet()).containsExactly(null)
    }

    @Test
    fun `the pool keeps only its capacity, the least lately used dropped`() {
        val pool = StripPool(capacity = 2)
        val m = Fixtures.media("v")
        val b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        pool.put(m, 100, b)
        pool.put(m, 200, b)
        pool.put(m, 300, b)
        val into = mutableMapOf<Long, Bitmap>()
        pool.seed(m, listOf(100, 200, 300), null, into)
        assertThat(into.keys).containsExactly(200L, 300L)
        // Another file's pictures are never used.
        val other = mutableMapOf<Long, Bitmap>()
        pool.seed(Fixtures.media("w"), listOf(200, 300), null, other)
        assertThat(other).isEmpty()
    }

    @Test
    fun `an item moved in time keeps its pictures without asking again`() {
        val loader = Loader()
        val set = show(loader)
        loader.asked.clear()
        // The items before it got longer: only its start on the timeline changes.
        set(video.copy(startMs = 5_000))
        settle()
        assertThat(loader.asked).isEmpty()
        assertThat(blank()).isEqualTo(0)
    }

    @Test
    fun `a replaced file gets its own pictures`() {
        val loader = Loader()
        val set = show(loader)
        loader.held = true
        loader.asked.clear()
        val replaced = video.copy(media = Fixtures.media("other"))
        set(replaced)
        settle()
        // Never the old file's pictures, even while the new file's load: everything is asked for again, from it.
        assertThat(blank()).isEqualTo(drawn().size)
        assertThat(loader.asked).isNotEmpty()
        assertThat(loader.asked.map { it.first }.toSet()).containsExactly(replaced)
        loader.held = false
        set(replaced.copy(trimStartMs = 1))
        settle()
        assertThat(blank()).isEqualTo(0)
    }
}
