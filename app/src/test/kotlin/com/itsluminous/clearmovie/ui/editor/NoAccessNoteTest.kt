package com.itsluminous.clearmovie.ui.editor

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaAccessState
import com.itsluminous.clearmovie.data.media.MediaStatus
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Items that can't be opened only because ClearMovie may not see every photo now (access lowered to selected
 * photos, or turned off, after they were added): the editor says why and offers Allow all photos, or Open
 * Settings when Android won't ask again. Items full access would not bring back are left to Replace.
 */
@RunWith(RobolectricTestRunner::class)
class NoAccessNoteTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val linked = ClipId("linked")
    private val picked = ClipId("picked")
    private val video = ClipId("video")
    private val song = ClipId("song")

    private val project =
        Fixtures.blankWith(
            // Kept under full access: a MediaStore link with no grant of its own.
            PhotoClip(linked, MediaRef.Store("content://media/external/images/media/290"), 3000),
            // Kept by a Photo Picker grant: full access does not change whether it opens.
            PhotoClip(picked, MediaRef.Store("content://media/picker/0/com.android.providers.media.photopicker/media/291"), 3000),
            VideoClip(video, MediaRef.Store("content://media/external/video/media/77"), sourceDurationMs = 4000),
        )

    private val allThree = mapOf(linked to MediaStatus.NO_ACCESS, picked to MediaStatus.NO_ACCESS, video to MediaStatus.NO_ACCESS)

    @Test
    fun `only MediaStore links that full access opens again are counted, and only without full access`() {
        assertThat(noAccessNote(project, allThree, MediaAccessState.Partial)).isEqualTo(NoAccessNote(2, openSettings = false))
        assertThat(noAccessNote(project, allThree, MediaAccessState.Denied)).isEqualTo(NoAccessNote(2, openSettings = false))
        assertThat(noAccessNote(project, allThree, MediaAccessState.NotAsked)).isEqualTo(NoAccessNote(2, openSettings = false))
        assertThat(noAccessNote(project, allThree, MediaAccessState.DeniedForGood)).isEqualTo(NoAccessNote(2, openSettings = true))
        // Full access already: Allow all would change nothing, so no note.
        assertThat(noAccessNote(project, allThree, MediaAccessState.Full)).isNull()
        // Not read yet, gone for good, or only the picker's item: no note.
        assertThat(noAccessNote(project, allThree, null)).isNull()
        assertThat(noAccessNote(project, mapOf(linked to MediaStatus.MISSING), MediaAccessState.Partial)).isNull()
        assertThat(noAccessNote(project, mapOf(picked to MediaStatus.NO_ACCESS), MediaAccessState.Partial)).isNull()
        // Music is not photo and video access; an item deleted since the check is not counted.
        val withSong =
            project.addRow(TrackType.AUDIO, AudioRole.MUSIC, id = TrackId("music")).addToTrack(
                TrackId("music"),
                AudioClip(song, MediaRef.Store("content://media/external/audio/media/288"), 0, 5000, 10_000),
                0,
                SequentialIds("m"),
            )
        assertThat(noAccessNote(withSong, mapOf(song to MediaStatus.NO_ACCESS), MediaAccessState.Partial)).isNull()
        assertThat(noAccessNote(project, mapOf(ClipId("gone") to MediaStatus.NO_ACCESS), MediaAccessState.Partial)).isNull()
        // A photo kept by a link into MediaStore's files or downloads collection opens again with full access too.
        val fileLinked = ClipId("file")
        val withFile = project.addToMain(listOf(PhotoClip(fileLinked, MediaRef.Store("content://media/external/file/123"), 3000)))
        assertThat(noAccessNote(withFile, mapOf(fileLinked to MediaStatus.NO_ACCESS), MediaAccessState.Partial))
            .isEqualTo(NoAccessNote(1, openSettings = false))
    }

    @Test
    fun `the editor says why and Allow all photos asks Android`() {
        val h = EditorHarness(project, null)
        h.missing = allThree
        h.noAccess = NoAccessNote(2, openSettings = false)
        var shown by mutableStateOf(ScreenSize.COMPACT to 1f)
        compose.setContent { key(shown) { h.At(shown.first, shown.second) } }
        for (size in ScreenSize.entries) {
            for (font in listOf(1f, 2f)) {
                compose.runOnIdle {
                    shown = size to font
                    h.calls.clear()
                }
                compose.waitForIdle()
                compose.onNodeWithText(context.getString(R.string.editor_no_access_title)).assertIsDisplayed()
                // The second sentence at the usual text only (the largest keeps to the title and the button).
                if (font < 1.5f) {
                    compose.onNodeWithText(context.resources.getQuantityString(R.plurals.editor_no_access_body, 2, 2)).assertIsDisplayed()
                }
                compose.onNodeWithText(context.getString(R.string.media_access_allow_all)).performClick()
                assertThat(h.calls).containsExactly("allowAll")
            }
        }
    }

    @Test
    fun `at the largest text on a phone the note keeps to its title and button, and the photos stay in sight`() {
        val h = EditorHarness(project, null)
        h.missing = allThree
        h.noAccess = NoAccessNote(3, openSettings = true)
        compose.setContent { h.At(ScreenSize.COMPACT, 2f) }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.editor_no_access_title)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.media_access_open_settings)).assertIsDisplayed()
        assertThat(
            compose
                .onAllNodesWithText(context.resources.getQuantityString(R.plurals.editor_no_access_settings_body, 3, 3))
                .fetchSemanticsNodes(),
        ).isEmpty()
        compose.onNodeWithTag(clipTag(linked), useUnmergedTree = true).assertIsDisplayed()
        // A screen reader still hears why and what to do.
        val body = context.resources.getQuantityString(R.plurals.editor_no_access_settings_body, 3, 3)
        compose.onNodeWithContentDescription("${context.getString(R.string.editor_no_access_title)}. $body").assertExists()
    }

    @Test
    fun `when Android won't ask again the note says how and offers Open Settings`() {
        val h = EditorHarness(project, null)
        h.missing = allThree
        h.noAccess = NoAccessNote(1, openSettings = true)
        compose.setContent { h.At(ScreenSize.COMPACT, 1f) }
        compose.waitForIdle()
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.editor_no_access_settings_body, 1, 1)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.media_access_open_settings)).performClick()
        assertThat(h.calls).containsExactly("allowAll")
    }

    @Test
    fun `no note when every item opens, or only deleted ones are missing`() {
        val h = EditorHarness(project, null)
        h.missing = mapOf(linked to MediaStatus.MISSING)
        compose.setContent { h.At(ScreenSize.COMPACT, 1f) }
        compose.waitForIdle()
        assertThat(compose.onAllNodesWithTag(EDITOR_NO_ACCESS_TAG).fetchSemanticsNodes()).isEmpty()
        compose.onNodeWithTag(EDITOR_TIMELINE_TAG).assertExists()
    }
}
