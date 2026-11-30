package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.testing.ScreenSize
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Record from another app on a voice row's "+" (cm-record-other-app): beside Record voice, and only there. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class RecordOtherAppSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val voiceRow = TrackId("voice")
    private val musicRow = TrackId("music")

    private val project: Project =
        ProjectFactory
            .blank(ProjectId("p"), SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1", 8_000)))
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
            .addRow(TrackType.AUDIO, AudioRole.MUSIC, id = musicRow)

    private fun open(
        row: TrackId,
        atMs: Long,
    ): EditorHarness {
        val h = EditorHarness(project, null)
        compose.setContent { h.At(ScreenSize.EXPANDED, 1f) }
        compose.waitForIdle()
        compose.runOnIdle { h.state!!.panel = OpenPanel(Panel.INSERT, trackId = row, atMs = atMs) }
        compose.waitForIdle()
        return h
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `a voice row offers it after Record voice, from the playhead, and asks the screen`() {
        val h = open(voiceRow, 2_000)
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo()
        val option = compose.onNodeWithTag(insertOptionTag(RECORD_OTHER_APP_OPTION)).performScrollTo()
        option.assertIsEnabled()
        assertThat(compose.onAllNodes(hasText("Record from another app")).fetchSemanticsNodes()).hasSize(1)
        assertThat(compose.onAllNodes(hasText("Sound playing in another app, from 0:02")).fetchSemanticsNodes()).hasSize(1)
        option.performClick()
        compose.waitForIdle()
        assertThat(h.calls).contains("recordOtherApp:voice:2000")
        // The sheet closes, as for Record voice.
        assertThat(h.state!!.panel).isNull()
    }

    @Test
    fun `a music row does not offer it`() {
        open(musicRow, 0)
        assertThat(exists(insertOptionTag(RECORD_OTHER_APP_OPTION))).isFalse()
        assertThat(exists(insertOptionTag(RECORD_OPTION))).isFalse()
    }
}
