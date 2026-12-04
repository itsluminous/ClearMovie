package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import org.junit.Test

/**
 * The pack dialog names what it downloads: the voice pack while its voices file is among the files,
 * and the part that finds a language's words otherwise (Hindi HD's 347 MB alone was called "the
 * voice pack").
 */
class PackBodyTest {
    private fun f(
        name: String,
        part: String,
        abi: String? = null,
    ) = VoicePackFile(name, part, 10, 20, 1, "a".repeat(64), abi)

    private val voices = f("voices.zip", VoicePackFile.VOICES)
    private val engine = f("engine-x86_64.zip", VoicePackFile.ENGINE, "x86_64")
    private val english = f("speech-english.zip", VoicePackFile.SPEECH_EN)
    private val standard = f("speech-hindi.zip", VoicePackFile.SPEECH_HI)
    private val hd = f("speech-hindi-hd.zip", VoicePackFile.SPEECH_HI_HD)
    private val rescore = f("speech-hindi-hd-rescore.zip", VoicePackFile.SPEECH_HI_HD_RESCORE)

    @Test
    fun `the pack's voices make it the voice pack`() {
        assertThat(packBody(listOf(voices, engine, hd))).isEqualTo(R.string.pack_body)
        assertThat(packBody(listOf(voices, standard, engine))).isEqualTo(R.string.pack_body)
        assertThat(packBody(listOf(voices, english, engine))).isEqualTo(R.string.pack_body)
        assertThat(packBody(listOf(voices))).isEqualTo(R.string.pack_body)
    }

    @Test
    fun `the engine with one language's speech, for another source's voice, only finds words`() {
        assertThat(packBody(listOf(standard, engine))).isEqualTo(R.string.pack_body_hindi_words)
        assertThat(packBody(listOf(engine, hd))).isEqualTo(R.string.pack_body_hindi_words)
        assertThat(packBody(listOf(english, engine))).isEqualTo(R.string.pack_body_english_words)
    }

    @Test
    fun `the engine alone keeps the voice pack's words, and two languages' speech names none`() {
        assertThat(packBody(listOf(engine))).isEqualTo(R.string.pack_body)
        assertThat(packBody(listOf(english, standard))).isEqualTo(R.string.pack_body_words)
        assertThat(packBody(listOf(engine, english, hd))).isEqualTo(R.string.pack_body_words)
    }

    @Test
    fun `Hindi HD or standard Hindi alone is Hindi speech recognition`() {
        assertThat(packBody(listOf(hd))).isEqualTo(R.string.pack_body_hindi_words)
        assertThat(packBody(listOf(hd, rescore))).isEqualTo(R.string.pack_body_hindi_words)
        assertThat(packBody(listOf(standard))).isEqualTo(R.string.pack_body_hindi_words)
    }

    @Test
    fun `English speech alone is English speech recognition`() {
        assertThat(packBody(listOf(english))).isEqualTo(R.string.pack_body_english_words)
    }

    @Test
    fun `nothing to download keeps the voice pack's words`() {
        assertThat(packBody(emptyList())).isEqualTo(R.string.pack_body)
    }
}
