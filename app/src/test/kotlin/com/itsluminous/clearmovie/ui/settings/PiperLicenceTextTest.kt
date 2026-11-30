package com.itsluminous.clearmovie.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/** The Piper licence as the dialog shows it (cm-voice-piper): paragraphs rewrapped, list items and headings on their own lines. */
class PiperLicenceTextTest {
    @Test
    fun `a wrapped licence is rewrapped by paragraph, keeping list items and headings`() {
        val text =
            "Licence: Creative Commons\nInternational (CC BY-NC-SA 4.0).\n\nAttribution:\n- Voices trained by\n  PravalX.\n" +
                "- Changes: int8.\n\nSection 1 -- Definitions.\n\n  a. Adapted Material means\n     material.\n\n" +
                "  b. Adapter's License means\n     the license.\n"
        assertThat(reflowed(text)).isEqualTo(
            "Licence: Creative Commons International (CC BY-NC-SA 4.0).\n\nAttribution:\n- Voices trained by PravalX.\n- Changes: int8." +
                "\n\nSection 1 -- Definitions.\n\na. Adapted Material means material.\n\nb. Adapter's License means the license.",
        )
    }

    @Test
    fun `the app's own licence file reads whole, with the attribution first`() {
        val file =
            listOf(
                File("src/main/assets/licenses/CC-BY-NC-SA-4.0-piper-hindi.txt"),
                File("app/src/main/assets/licenses/CC-BY-NC-SA-4.0-piper-hindi.txt"),
            ).first { it.isFile }
        val shown = reflowed(file.readText())
        assertThat(shown).startsWith("Piper Hindi voices \"pratham\" (male) and \"priyamvada\" (female), medium quality.")
        assertThat(shown).contains("Voices trained by PravalX (https://github.com/PravalX) on the AI4Bharat IndicNLP corpus")
        // Every word of the file is still there, in order.
        assertThat(shown.split(Regex("\\s+"))).isEqualTo(file.readText().trim().split(Regex("\\s+")))
    }
}
