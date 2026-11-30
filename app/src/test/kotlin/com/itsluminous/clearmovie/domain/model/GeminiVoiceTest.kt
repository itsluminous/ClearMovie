package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Gemini's voices in the model (cm-voice-gemini): their ids, what they say, and how they are stored. */
class GeminiVoiceTest {
    private val recording = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))
    private val made = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))

    @Test
    fun `each Gemini voice is stored by a fixed id and read back the same`() {
        assertThat(
            GeminiVoice.entries.map { it.id },
        ).containsExactly("gemini_charon", "gemini_kore", "gemini_orus", "gemini_aoede").inOrder()
        for (v in GeminiVoice.entries) assertThat(VoiceChoice.fromId(v.id)).isEqualTo(v)
        val ids = VoiceChoice.entries.map { it.id } + PiperVoice.entries.map { it.id } + GeminiVoice.entries.map { it.id }
        assertThat(ids).containsNoDuplicates()
        for (bad in listOf("gemini", "gemini_", "GEMINI_KORE", "gemini_kore ", "gemini:Kore", "gemini_zephyr")) {
            assertThat(VoiceChoice.fromId(bad)).isNull()
        }
    }

    @Test
    fun `a Gemini voice says English and Hindi, is male or female, and needs nothing from the voice pack`() {
        for (v in GeminiVoice.entries) {
            assertThat(v.source).isEqualTo(VoiceChoice.Source.GEMINI)
            assertThat(v.speaks(SpokenLanguage.HINDI)).isTrue()
            assertThat(v.speaks(SpokenLanguage.ENGLISH)).isTrue()
            assertThat(v.forLanguage(SpokenLanguage.HINDI)).isEqualTo(v)
            assertThat(v.usesPack).isFalse()
            assertThat(v.needsPiper).isFalse()
            assertThat(v.needsHd).isFalse()
            assertThat(v.speaker).isEqualTo(-1)
            assertThat(v.accent).isNull()
        }
        assertThat(GeminiVoice.entries.map { it.gender })
            .containsExactly(VoiceChoice.Gender.MALE, VoiceChoice.Gender.FEMALE, VoiceChoice.Gender.MALE, VoiceChoice.Gender.FEMALE)
            .inOrder()
    }

    @Test
    fun `a project with a Gemini voice item and default is saved and read back the same`() {
        val codec = ProjectCodec()
        val project =
            ProjectFactory
                .blank(ProjectId("p"))
                .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
                .addRecording(requireNotNull(recordingClip(ClipId("rec"), recording, 1_000, 8_000, 20_000)), TrackId("voice"))
                .setVoiceOver(
                    ClipId("rec"),
                    VoiceOver(GeminiVoice.FEMALE, SpokenLanguage.HINDI, WordsSource.SPOKEN, listOf(VoicePhrase(100, "स्वागत है")), made),
                ).copy(defaultVoice = GeminiVoice.MALE_2)
        assertThat(project.validate()).isEmpty()
        val text = codec.encode(project)
        assertThat(text).contains("\"voice\": \"gemini_kore\"")
        assertThat(text).contains("\"defaultVoice\": \"gemini_orus\"")
        assertThat((codec.decode(text) as ProjectDecodeResult.Ok).project).isEqualTo(project)
    }

    @Test
    fun `a preset keeps a Gemini voice as its default voice`() {
        for (v in GeminiVoice.entries) {
            val preset = Fixtures.preset.copy(voice = v)
            val json = PresetWriter.write(preset)
            assertThat(json).contains("\"defaultVoice\": \"${v.id}\"")
            val r = PresetParser.parse(json) as PresetParseResult.Ok
            assertThat(r.preset.voice).isEqualTo(v)
            assertThat(r.warnings).isEmpty()
        }
    }
}
