package com.itsluminous.clearmovie.ui.help

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The help screen's frame (cm-tut-in-app-help): Back and the title at the top,
 * the page, and, when the page can't be opened, the app's own message with
 * Try again in its place (never the web view's error page).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp")
class HelpScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun s(id: Int) = context.getString(id)

    private var loading by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    private val calls = mutableListOf<String>()

    private fun show() =
        compose.setContent {
            ClearMovieTheme(dynamicColor = false) {
                HelpScreen(
                    loading = loading,
                    failed = failed,
                    onBack = { calls += "back" },
                    onTryAgain = { calls += "try" },
                ) { Box(it) }
            }
        }

    @Test
    fun `the title is Help and Back asks to go back`() {
        show()
        compose.onNodeWithText(s(R.string.help_title)).assertIsDisplayed()
        compose.onNodeWithTag(HELP_PAGE_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription(s(R.string.action_back)).assertIsDisplayed().performClick()
        assertThat(calls).containsExactly("back")
        compose.onNodeWithTag(HELP_OFFLINE_TAG).assertDoesNotExist()
    }

    @Test
    fun `without the internet the message and Try again show, and Try again waits while a try loads`() {
        failed = true
        show()
        compose.onNodeWithText(s(R.string.help_offline)).assertIsDisplayed()
        compose
            .onNodeWithTag(HELP_TRY_AGAIN_TAG)
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertThat(calls).containsExactly("try")
        loading = true
        compose.waitForIdle()
        compose.onNodeWithTag(HELP_TRY_AGAIN_TAG).assertIsNotEnabled()
        // Once a page opens the message goes.
        loading = false
        failed = false
        compose.waitForIdle()
        compose.onNodeWithTag(HELP_OFFLINE_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "hi-w360dp-h640dp")
    fun `in Hindi the screen speaks Hindi`() {
        failed = true
        show()
        compose.onNodeWithText("सहायता").assertIsDisplayed()
        compose.onNodeWithText("सहायता नहीं खुल सकी। इंटरनेट जाँचें, फिर कोशिश करें।").assertIsDisplayed()
        compose.onNodeWithText("फिर से कोशिश करें").assertIsDisplayed()
    }
}
