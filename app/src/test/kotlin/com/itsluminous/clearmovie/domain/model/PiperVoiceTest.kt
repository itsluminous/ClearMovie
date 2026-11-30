package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Piper's Hindi voices in the model (cm-voice-piper): their ids, what they say, and how they are stored. */
class PiperVoiceTest {
    private val recording = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))
    private val made = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))

    @Test
    fun `each Piper voice is stored by a fixed id and read back the same`() {
        assertThat(PiperVoice.HINDI_MALE.id).isEqualTo("piper_hindi_male")
        assertThat(PiperVoice.HINDI_FEMALE.id).isEqualTo("piper_hindi_female")
        for (v in PiperVoice.entries) assertThat(VoiceChoice.fromId(v.id)).isEqualTo(v)
        assertThat(PiperVoice.HINDI_MALE.model).isEqualTo("hi_IN-pratham-medium")
        assertThat(PiperVoice.HINDI_FEMALE.model).isEqualTo("hi_IN-priyamvada-medium")
        // No id is shared with another kind of voice.
        val ids = VoiceChoice.entries.map { it.id } + PiperVoice.entries.map { it.id }
        assertThat(ids).containsNoDuplicates()
        for (bad in listOf("piper", "piper_hindi", "PIPER_HINDI_MALE", "piper_hindi_male ", "piper:hi_IN-pratham")) {
            assertThat(VoiceChoice.fromId(bad)).isNull()
        }
    }

    @Test
    fun `a Piper voice says Hindi only, is male or female, and needs its add-on rather than the voices file`() {
        for (v in PiperVoice.entries) {
            assertThat(v.source).isEqualTo(VoiceChoice.Source.PIPER)
            assertThat(v.speaks(SpokenLanguage.HINDI)).isTrue()
            assertThat(v.speaks(SpokenLanguage.ENGLISH)).isFalse()
            assertThat(v.needsPiper).isTrue()
            assertThat(v.usesPack).isFalse()
            assertThat(v.needsHd).isFalse()
            assertThat(v.speaker).isEqualTo(-1)
            assertThat(v.accent).isNull()
        }
        assertThat(PiperVoice.HINDI_MALE.gender).isEqualTo(VoiceChoice.Gender.MALE)
        assertThat(PiperVoice.HINDI_FEMALE.gender).isEqualTo(VoiceChoice.Gender.FEMALE)
        // For English the model falls back to the pack's Indian voice of the same gender.
        assertThat(PiperVoice.HINDI_MALE.forLanguage(SpokenLanguage.ENGLISH)).isEqualTo(VoiceChoice.INDIAN_MALE)
        assertThat(PiperVoice.HINDI_FEMALE.forLanguage(SpokenLanguage.ENGLISH)).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        assertThat(PiperVoice.HINDI_FEMALE.forLanguage(SpokenLanguage.HINDI)).isEqualTo(PiperVoice.HINDI_FEMALE)
        // No other voice needs Piper's add-on.
        assertThat(VoiceChoice.entries.none { it.needsPiper }).isTrue()
        assertThat(PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local").needsPiper).isFalse()
    }

    @Test
    fun `a project with a Piper voice item and default is saved and read back the same`() {
        val codec = ProjectCodec()
        val project =
            ProjectFactory
                .blank(ProjectId("p"))
                .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
                .addRecording(requireNotNull(recordingClip(ClipId("rec"), recording, 1_000, 8_000, 20_000)), TrackId("voice"))
                .setVoiceOver(
                    ClipId("rec"),
                    VoiceOver(PiperVoice.HINDI_MALE, SpokenLanguage.HINDI, WordsSource.SPOKEN, listOf(VoicePhrase(100, "स्वागत है")), made),
                ).copy(defaultVoice = PiperVoice.HINDI_FEMALE)
        assertThat(project.validate()).isEmpty()
        val text = codec.encode(project)
        assertThat(text).contains("\"voice\": \"piper_hindi_male\"")
        assertThat(text).contains("\"defaultVoice\": \"piper_hindi_female\"")
        assertThat((codec.decode(text) as ProjectDecodeResult.Ok).project).isEqualTo(project)
        // A Piper voice set to say English words is refused, as any voice that cannot say them is.
        val english = text.replace("\"language\": \"hi\"", "\"language\": \"en\"")
        assertThat(codec.decode(english)).isNotInstanceOf(ProjectDecodeResult.Ok::class.java)
    }

    @Test
    fun `a preset keeps a Piper voice as its default voice`() {
        for (v in PiperVoice.entries) {
            val preset = Fixtures.preset.copy(voice = v)
            val json = PresetWriter.write(preset)
            assertThat(json).contains("\"defaultVoice\": \"${v.id}\"")
            val r = PresetParser.parse(json) as PresetParseResult.Ok
            assertThat(r.preset.voice).isEqualTo(v)
            assertThat(r.warnings).isEmpty()
        }
    }
}
