package com.itsluminous.clearmovie.ui.editor

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MainClip
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.duplicateClip
import com.itsluminous.clearmovie.domain.model.splitClip
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.ThumbDrawnKey
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.editor.timeline.thumbTag
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * On the editor's timeline, a split's second part and a duplicate draw the pictures already loaded for their file
 * at once (cm-trim-thumb-delay), not the tile's bare colour while every picture is decoded again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class SplitThumbsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var held = false
    private val asked = mutableListOf<Pair<MainClip, Long>>()

    private suspend fun load(
        clip: MainClip,
        ms: Long,
    ): Bitmap? {
        asked += clip to ms
        if (held) awaitCancellation()
        return Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
    }

    private fun drawn(id: String): List<Long?> {
        val node = compose.onAllNodesWithTag(thumbTag(ClipId(id)), useUnmergedTree = true)[0].fetchSemanticsNode()
        return (listOf(node) + node.children).firstNotNullOf { it.config.getOrElseNullable(ThumbDrawnKey) { null } }
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test
    fun `a split's second part and a duplicate show their pictures while none can load`() {
        val project =
            ProjectFactory
                .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
                .addToMain(listOf(Fixtures.video("v", 30_000)))
        val h = EditorHarness(project, Fixtures.preset)
        h.thumbnail = ::load
        compose.setContent { h.At(ScreenSize.EXPANDED, 1f) }
        // The whole video in view, its pictures loaded.
        compose.runOnIdle { h.state!!.zoom = ZoomState(msPerDp = 50.0, scrollMs = 0.0, fitAll = false) }
        settle()
        assertThat(drawn("v")).doesNotContain(null)
        held = true
        asked.clear()
        compose.runOnIdle { h.actions.edit { splitClip(ClipId("v"), 12_000, ClipId("v2")).duplicateClip(ClipId("v2"), ClipId("v3")) } }
        // The whole video, now 48 s of it, in view again.
        compose.runOnIdle { h.state!!.zoom = ZoomState(msPerDp = 80.0, scrollMs = 0.0, fitAll = false) }
        settle()
        val second = h.project.requireClip(ClipId("v2")) as VideoClip
        assertThat(second.trimStartMs).isEqualTo(12_000)
        for (id in listOf("v2", "v3")) {
            // Before the pool every cell here was null: the tile's own blue.
            assertWithMessage("$id draws ${drawn(id)}").that(drawn(id)).doesNotContain(null)
            for (t in drawn(id)) assertThat(t).isIn(12_000L until 30_000L)
        }
        // Each asks only where its times fall between the pictures loaded, and the copy for nothing more.
        val ofSecond = asked.filter { it.first.id == ClipId("v2") }.map { it.second }
        assertThat(ofSecond.size).isAtMost(2)
        assertThat(ofSecond).containsAtLeastElementsIn(asked.filter { it.first.id == ClipId("v3") }.map { it.second })
    }
}
