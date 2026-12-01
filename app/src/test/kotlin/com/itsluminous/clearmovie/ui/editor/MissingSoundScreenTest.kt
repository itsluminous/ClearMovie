package com.itsluminous.clearmovie.ui.editor

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaStatus
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_MISSING_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Music that can't be opened any more (cm-music-access), such as an item an earlier version linked to the
 * Files app's Audio view: its row marks it, a screen reader says so, and selected, Delete comes first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class MissingSoundScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val musicRow = TrackId("music")
    private val song = ClipId("song")

    private val project: Project =
        Fixtures
            .blankWith(Fixtures.photo("p1"), Fixtures.video("v2", 4000))
            .addRow(TrackType.AUDIO, AudioRole.MUSIC, id = musicRow)
            .addToTrack(
                musicRow,
                AudioClip(song, MediaRef.Store("content://media/external/audio/media/288"), 0, 5000, 10_000),
                0,
                SequentialIds("m"),
            )

    private fun description(id: ClipId): String =
        compose
            .onNodeWithTag(clipTag(id), useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .joinToString()

    @Test
    fun `a music item that can't be opened says so, and Delete leads its bar`() {
        val h = EditorHarness(project, null)
        h.missing = mapOf(song to MediaStatus.MISSING)
        compose.setContent { h.At(ScreenSize.EXPANDED, 1f) }
        compose.waitForIdle()
        val said = description(song)
        // Not colour alone: a warning sign in place of its music icon.
        assertThat(compose.onAllNodesWithTag(TIMELINE_MISSING_TAG, useUnmergedTree = true).fetchSemanticsNodes()).hasSize(1)
        assertThat(said).endsWith(context.getString(R.string.timeline_timed_item_missing_description, "", "", "").substringAfterLast(","))

        compose.runOnIdle {
            h.state!!.selectedRow = null
            h.state!!.selected = song
        }
        compose.waitForIdle()
        // Delete is the bar's first action, before Trim; a sound has no Replace.
        val delete = compose.onNodeWithTag(barActionTag(EditAction.DELETE), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val trim = compose.onNodeWithTag(barActionTag(EditAction.TRIM), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertThat(delete.left).isLessThan(trim.left)
        assertThat(compose.onAllNodesWithTag(barActionTag(EditAction.REPLACE), useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun `the same item, readable, keeps its plain description`() {
        val h = EditorHarness(project, null)
        compose.setContent { h.At(ScreenSize.EXPANDED, 1f) }
        compose.waitForIdle()
        assertThat(compose.onAllNodesWithTag(TIMELINE_MISSING_TAG, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        assertThat(description(song)).doesNotContain(
            context.getString(R.string.timeline_timed_item_missing_description, "", "", "").substringAfterLast(",").trim(),
        )
    }
}
