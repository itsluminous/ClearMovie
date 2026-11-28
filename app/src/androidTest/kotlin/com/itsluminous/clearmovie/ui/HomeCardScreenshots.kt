package com.itsluminous.clearmovie.ui

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.preset.PresetParts
import com.itsluminous.clearmovie.data.preset.SlotStatus
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.home.BLANK_TAG
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Home's cards with no, one, two and several presets and videos
 * (cm-home-preset-size), by hand only (`-e homeshots <name>`), so CI skips
 * it. Each case is seeded through the app's own stores, then the real app
 * starts at Home. For each case it saves a picture of the top of Home and
 * one scrolled to the end, and a text file with every card's size in dp,
 * to the app's files/screens folder. It deletes every video and preset of
 * the app under test, before and after: only on a test device. Set the window size, rotation, theme
 * and the app's language on the device before the run.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class HomeCardScreenshots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val store get() = h.app.presetStore
    private val own = mutableListOf<PresetId>()

    private val name: String? = InstrumentationRegistry.getArguments().getString("homeshots")

    /** Only when asked for: without the argument (CI, a plain run) it touches nothing on the device. */
    private val asked = !name.isNullOrBlank()

    @Before
    fun setUp() {
        assumeTrue(asked)
        h.setUp()
        h.cleanUp()
        clearPresets()
    }

    // JUnit runs @After even when @Before's assumption skipped the test: it must check again, as it deletes every video and preset.
    @After
    fun tearDown() {
        if (!asked) return
        h.cleanUp()
        clearPresets()
    }

    /** Deletes every preset, so each case starts from the ones it makes. By hand only, on a test device. */
    private fun clearPresets() =
        runBlocking {
            store.definitions().forEach { store.delete(it.preset.id) }
            own.clear()
        }

    /** Makes a preset of the user's called [name]; with [files], its intro, frame and ending are chosen too. */
    private fun ownPreset(
        name: String,
        files: Boolean,
        missingFrame: Boolean = false,
    ): PresetId =
        runBlocking {
            val id = requireNotNull(store.create(name, PresetParts()))
            own += id
            if (files) {
                store.bindSlot(id, PresetSlot.INTRO, h.insert("fixtures/frame_magenta.mp4", "video/mp4"))
                store.bindSlot(id, PresetSlot.FRAME, h.insert("fixtures/frame.mp4", "video/mp4"))
                store.bindSlot(id, PresetSlot.ENDING, h.insert("fixtures/speech.m4a", "audio/mp4"))
            }
            if (missingFrame) {
                (store.status(id).slots[PresetSlot.FRAME] as? SlotStatus.Ready)?.binding?.file?.delete()
                // Used where it is: take the gallery file away instead.
                (store.status(id).slots[PresetSlot.FRAME] as? SlotStatus.Ready)?.binding?.uri?.let {
                    h.context.contentResolver.delete(it, null, null)
                }
            }
            id
        }

    private fun seed(
        presets: Int,
        videos: Int,
    ) {
        if (presets >= 1) h.bindPreset()
        if (presets >= 2) ownPreset("Spasht Dhaara", files = true)
        if (presets >= 3) ownPreset("Wedding", files = false)
        if (presets >= 4) ownPreset("School day", files = true, missingFrame = true)
        val names = listOf("Dadi's birthday", null, "Holi at home", "Diwali 2026")
        repeat(videos) { h.project(listOf(h.photo(1500)), names[it % names.size], caption = null) }
    }

    /** Waits until Home lists its cards (they wait for the presets) and the preset pictures are in. */
    private fun waitForCards() {
        compose.waitUntil(LAUNCH_TIMEOUT_MS) { has(hasTestTag(HOME_LIST_TAG)) }
        compose.waitUntil(LAUNCH_TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(hasTestTag(BLANK_TAG)) }.isSuccess
        }
        // The preset pictures are read off the main thread.
        Thread.sleep(1500)
        compose.waitForIdle()
    }

    private fun has(m: SemanticsMatcher) = runCatching { compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)

    private fun shot(file: File) {
        compose.waitForIdle()
        Thread.sleep(700)
        val bitmap: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Every clickable card and button in sight, with its words and size in dp. */
    private fun sizes(): String {
        val density = h.context.resources.displayMetrics.density
        val out = StringBuilder()

        fun walk(node: SemanticsNode) {
            val c = node.config
            val clickable = c.contains(SemanticsActions.OnClick)
            if (clickable) {
                val words =
                    (
                        c.getOrNull(SemanticsProperties.Text)?.joinToString(" | ") { it.text }
                            ?: c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" | ")
                            ?: ""
                    )
                // Its own size, not its part in sight: a card cut by the screen's edge reads at its full size.
                val b = node.boundsInRoot
                val size = node.size
                val tag = c.getOrNull(SemanticsProperties.TestTag) ?: ""
                out.appendLine(
                    "%-60s tag=%-20s left=%.0f top=%.0f w=%.1f h=%.1f".format(
                        words.take(60),
                        tag,
                        b.left / density,
                        b.top / density,
                        size.width / density,
                        size.height / density,
                    ),
                )
            }
            node.children.forEach(::walk)
        }
        compose.onAllNodes(SemanticsMatcher("root") { it.parent == null }).fetchSemanticsNodes().forEach(::walk)
        // Each line of words: how many lines it takes and at what size.
        for (node in compose
            .onAllNodes(
                SemanticsMatcher("text") { it.config.contains(SemanticsProperties.Text) },
                true,
            ).fetchSemanticsNodes()) {
            val results = mutableListOf<TextLayoutResult>()
            node.config
                .getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(results)
            val layout = results.firstOrNull() ?: continue
            out.appendLine(
                "  text %-56s lines=%d size=%.1fsp ellipsized=%b".format(
                    layout.layoutInput.text.text
                        .take(56),
                    layout.lineCount,
                    layout.layoutInput.style.fontSize.value,
                    layout.isLineEllipsized(layout.lineCount - 1),
                ),
            )
        }
        return out.toString()
    }

    @Test
    fun capture() {
        val out = File(h.context.filesDir, "screens").apply { mkdirs() }
        val cases = listOf("p0v0" to (0 to 0), "p1v1" to (1 to 1), "p2v2" to (2 to 2), "p4v4" to (4 to 4))
        for ((case, counts) in cases) {
            seed(counts.first, counts.second)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                // In the app's own language, as Home shows it.
                var myVideos = ""
                var empty = ""
                scenario.onActivity {
                    myVideos = it.getString(R.string.home_my_videos)
                    empty = it.getString(R.string.home_empty_title)
                }
                waitForCards()
                val report = StringBuilder("== $case top\n")
                compose.onNodeWithTag(HOME_LIST_TAG).performScrollToIndex(0)
                report.append(sizes())
                shot(File(out, "$name-$case-top.png"))
                compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(hasText(myVideos))
                compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(hasText(if (counts.second > 0) "Dadi's birthday" else empty))
                report.append("== $case end\n").append(sizes())
                shot(File(out, "$name-$case-end.png"))
                File(out, "$name-$case.txt").writeText(report.toString())
            }
            h.cleanUp()
            clearPresets()
        }
    }

    private companion object {
        const val LAUNCH_TIMEOUT_MS = 60_000L
    }
}
