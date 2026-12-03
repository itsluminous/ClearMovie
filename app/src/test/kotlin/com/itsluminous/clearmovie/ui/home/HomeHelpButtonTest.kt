package com.itsluminous.clearmovie.ui.home

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Home's "?" (cm-tut-in-app-help): left of Settings, a 48 dp icon button named
 * Help, which opens the help; the top bar still fits on a 360 dp phone in every
 * language; and the share's preset pick has neither.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeHelpButtonTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun s(id: Int) = context.getString(id)

    private val ready = PresetCard(Fixtures.preset, PresetCard.State.Ready)

    private fun show(
        share: ShareHeader? = null,
        onHelp: () -> Unit = {},
    ) = compose.setContent {
        ClearMovieTheme(dynamicColor = false) {
            HomeScreen(listOf(ready), emptyList(), false, {}, {}, {}, {}, share = share, onOpenHelp = onHelp)
        }
    }

    private fun bounds(node: androidx.compose.ui.test.SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot

    private fun assertFits() {
        val help = compose.onNodeWithTag(HOME_HELP_TAG).assertIsDisplayed()
        // Material's icon button: a 40 dp button whose touch area is 48 dp, as Settings beside it.
        val touch = help.fetchSemanticsNode().touchBoundsInRoot
        with(compose.density) {
            assertThat(touch.width.toDp()).isAtLeast(48.dp)
            assertThat(touch.height.toDp()).isAtLeast(48.dp)
        }
        val settings = compose.onNodeWithContentDescription(s(R.string.action_settings)).assertIsDisplayed()
        val title = compose.onNodeWithText(s(R.string.app_name)).assertIsDisplayed()
        // "?" is right before Settings, and the title ends before "?" starts.
        assertThat(bounds(help).right).isAtMost(bounds(settings).left + 0.5f)
        assertThat(bounds(settings).left - bounds(help).right).isLessThan(with(compose.density) { 16.dp.toPx() })
        assertThat(bounds(title).right).isAtMost(bounds(help).left)
        // One line: the title is not cut or wrapped.
        val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        title
            .fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult]
            .action!!
            .invoke(layout)
        assertThat(layout.single().lineCount).isEqualTo(1)
        // Not cut short with an ellipsis.
        assertThat(layout.single().isLineEllipsized(0)).isFalse()
        // The two buttons are one size.
        assertThat(bounds(help).size).isEqualTo(bounds(settings).size)
    }

    @Test
    fun `the question mark sits left of Settings, is named Help and opens the help`() {
        var opened = 0
        show(onHelp = { opened++ })
        assertFits()
        compose.onNodeWithContentDescription(s(R.string.action_help)).performClick()
        assertThat(opened).isEqualTo(1)
    }

    @Test
    @Config(qualifiers = "hi-w360dp-h640dp")
    fun `in Hindi the bar fits and the question mark is named in Hindi`() {
        show()
        assertFits()
        compose.onNodeWithContentDescription("सहायता").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "b+hi+Latn-w360dp-h640dp")
    fun `in Hinglish the bar fits`() {
        show()
        assertFits()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-night")
    fun `in the dark theme the bar fits`() {
        show()
        assertFits()
    }

    @Test
    fun `the share's preset pick has no question mark`() {
        show(share = ShareHeader(ready = true, items = 2))
        compose.onNodeWithTag(HOME_HELP_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription(s(R.string.action_settings)).assertDoesNotExist()
    }
}
