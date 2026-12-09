package com.itsluminous.clearmovie.ui.share

import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.testing.AtSize
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The share's row question (cm-share-into-movie): Music or Voice, each a 48 dp target or more, and Cancel. */
@RunWith(RobolectricTestRunner::class)
class SoundRowDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun s(id: Int) = context.getString(id)

    private fun show(
        asking: ShareState.AskingRow,
        picked: MutableList<String>,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            AtSize(ScreenSize.COMPACT, fontScale) {
                ClearMovieTheme(dynamicColor = false) {
                    SoundRowDialog(asking, onRow = { picked += it.name }, onCancel = { picked += "cancel" })
                }
            }
        }
    }

    @Test
    fun `one sound, Music and Voice say what each row is for, and each answers once`() {
        val picked = mutableListOf<String>()
        show(ShareState.AskingRow(sounds = 1, visuals = 0), picked)
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.share_row_title, 1, 1)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.add_row_music_body)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.add_row_voice_body)).assertIsDisplayed()
        // Only photos and videos go elsewhere: with none shared, that is not said.
        compose.onNodeWithText(s(R.string.share_row_visuals)).assertDoesNotExist()
        compose.onNodeWithTag(SHARE_ROW_MUSIC_TAG).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag(SHARE_ROW_VOICE_TAG).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText(s(R.string.action_cancel)).performClick()
        assertThat(picked).containsExactly(AudioRole.MUSIC.name, AudioRole.VOICE.name, "cancel").inOrder()
    }

    @Test
    @Config(qualifiers = "hi")
    fun `in Hindi at font scale 2, with photos too, it says where they go`() {
        val picked = mutableListOf<String>()
        show(ShareState.AskingRow(sounds = 3, visuals = 2), picked, fontScale = 2f)
        val title = context.resources.getQuantityString(R.plurals.share_row_title, 3, 3)
        assertThat(title).isEqualTo("ये 3 ध्वनियाँ कहाँ जाएँ?")
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.timeline_row_music)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.timeline_row_voice)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.share_row_visuals)).assertIsDisplayed()
    }
}
