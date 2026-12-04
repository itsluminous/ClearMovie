package com.itsluminous.clearmovie.ui.help

import android.os.Bundle
import androidx.compose.runtime.saveable.SaverScope
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The help's history across a rotation (cm-help-page-inapp): it goes to the
 * next browser once, and only for the address it was kept for, so a help
 * opened again in another language starts fresh in that language.
 */
@RunWith(RobolectricTestRunner::class)
class HelpHistoryTest {
    private val english = HelpPages.startUrl(HelpPage.CONTENTS, "en")
    private val hindi = HelpPages.startUrl(HelpPage.CONTENTS, "hi")

    private fun pages() = Bundle().apply { putString("page", "save.html") }

    @Test
    fun `the history goes to the next browser once, for the same address`() {
        val pages = pages()
        val history = HelpHistory(pages, english)
        assertThat(history.take(english)).isSameInstanceAs(pages)
        assertThat(history.take(english)).isNull()
    }

    @Test
    fun `a history kept for another address is dropped`() {
        val history = HelpHistory(pages(), english)
        assertThat(history.take(hindi)).isNull()
        assertThat(history.take(english)).isNull()
    }

    @Test
    fun `a history with no address, or none at all, opens the start page`() {
        assertThat(HelpHistory(pages(), null).take(english)).isNull()
        assertThat(HelpHistory().take(english)).isNull()
    }

    @Test
    fun `saving and restoring keeps the history and its address`() {
        val scope = SaverScope { true }
        val saved = with(HelpHistory.Saver) { scope.save(HelpHistory(pages(), english)) }!!
        assertThat(saved.getString(HelpHistory.START_URL)).isEqualTo(english)
        assertThat(saved.getBundle(HelpHistory.PAGES)?.getString("page")).isEqualTo("save.html")

        val restored = HelpHistory.Saver.restore(saved)!!
        assertThat(restored.take(english)?.getString("page")).isEqualTo("save.html")
        assertThat(HelpHistory.Saver.restore(saved)!!.take(hindi)).isNull()
    }

    @Test
    fun `a history saved with nothing in it restores to nothing`() {
        val scope = SaverScope { true }
        val saved = with(HelpHistory.Saver) { scope.save(HelpHistory()) }!!
        assertThat(HelpHistory.Saver.restore(saved)!!.take(english)).isNull()
    }
}
