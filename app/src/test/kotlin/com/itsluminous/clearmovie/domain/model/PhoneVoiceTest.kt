package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The phone's own voices in the model (cm-voice-phone-tts): their ids, what they say, and how they are stored. */
class PhoneVoiceTest {
    private val hindi = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local")
    private val british = PhoneVoice(PhoneLocale.BRITISH_ENGLISH, "com.samsung.SMT", "en-GB-SMTl01")
    private val recording = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))
    private val made = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))

    @Test
    fun `a phone voice is stored by its locale, engine and name, and read back the same`() {
        assertThat(hindi.id).isEqualTo("phone:hi-IN:com.google.android.tts:hi-in-x-hia-local")
        assertThat(VoiceChoice.fromId(hindi.id)).isEqualTo(hindi)
        assertThat(VoiceChoice.fromId(british.id)).isEqualTo(british)
        assertThat(hindi.source).isEqualTo(VoiceChoice.Source.PHONE)
        assertThat(hindi.name).isEqualTo("phone_hi_in_x_hia_local")
        assertThat(hindi.toString()).isEqualTo(hindi.name)
        // The pack's voices keep their ids.
        assertThat(VoiceChoice.fromId("indian_female")).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        assertThat(VoiceChoice.fromId("none")).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `an id that is not a voice this version stores is not read as one`() {
        for (bad in listOf(
            null,
            "",
            "phone:",
            "phone:hi-IN:com.google.android.tts",
            "phone:ta-IN:com.google.android.tts:ta-in-x-tag-local",
            "phone:hi-IN:notapackage:hi-in-x-hia-local",
            "phone:hi-IN:com.google.android.tts:",
            "phone:hi-IN:com.google.android.tts:with space",
            "phone:hi-IN:com.google.android.tts:a:b",
            "phone:hi-IN:com.google.android.tts:" + "a".repeat(101),
            "phone:hi-IN:" + "a.".repeat(200) + "b:voice",
            "Phone:hi-IN:com.google.android.tts:hi-in-x-hia-local",
            "piper:hi",
        )) {
            assertThat(VoiceChoice.fromId(bad)).isNull()
        }
        assertThat(PhoneVoice.of(PhoneLocale.HINDI, "com.google.android.tts", "bad name")).isNull()
    }

    @Test
    fun `a phone voice says its own language only, and needs no voices file`() {
        assertThat(hindi.speaks(SpokenLanguage.HINDI)).isTrue()
        assertThat(hindi.speaks(SpokenLanguage.ENGLISH)).isFalse()
        assertThat(british.speaks(SpokenLanguage.ENGLISH)).isTrue()
        assertThat(british.speaks(SpokenLanguage.HINDI)).isFalse()
        assertThat(hindi.usesPack).isFalse()
        assertThat(VoiceChoice.INDIAN_MALE.usesPack).isTrue()
        assertThat(VoiceChoice.NONE.usesPack).isTrue()
        assertThat(hindi.speaker).isEqualTo(-1)
        assertThat(hindi.needsHd).isFalse()
        assertThat(hindi.gender).isNull()
        // The model's own fallback for a language it cannot say is the pack's Indian voice; the menu picks better.
        assertThat(british.forLanguage(SpokenLanguage.HINDI)).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        assertThat(hindi.forLanguage(SpokenLanguage.HINDI)).isEqualTo(hindi)
    }

    @Test
    fun `a project with a phone voice item and default is saved and read back the same`() {
        val codec = ProjectCodec()
        val project =
            ProjectFactory
                .blank(ProjectId("p"))
                .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
                .addRecording(requireNotNull(recordingClip(ClipId("rec"), recording, 1_000, 8_000, 20_000)), TrackId("voice"))
                .setVoiceOver(
                    ClipId("rec"),
                    VoiceOver(hindi, SpokenLanguage.HINDI, WordsSource.SPOKEN, listOf(VoicePhrase(100, "स्वागत है")), made),
                ).copy(defaultVoice = british)
        assertThat(project.validate()).isEmpty()
        val text = codec.encode(project)
        assertThat(text).contains("\"voice\": \"${hindi.id}\"")
        assertThat(text).contains("\"defaultVoice\": \"${british.id}\"")
        assertThat((codec.decode(text) as ProjectDecodeResult.Ok).project).isEqualTo(project)
        // A phone voice that cannot say the item's words is refused, as a pack voice would be.
        val wrong = text.replace("\"language\": \"hi\"", "\"language\": \"en\"")
        assertThat(codec.decode(wrong)).isNotInstanceOf(ProjectDecodeResult.Ok::class.java)
        // An id no version stores is refused, not read as another voice.
        val unknown = text.replace(hindi.id, "phone:hi-IN:com.google.android.tts:bad name")
        assertThat(codec.decode(unknown)).isInstanceOf(ProjectDecodeResult.Failed::class.java)
    }

    @Test
    fun `a preset keeps a phone voice as its default voice`() {
        val preset = Fixtures.preset.copy(voice = hindi)
        val json = PresetWriter.write(preset)
        assertThat(json).contains(hindi.id)
        val r = PresetParser.parse(json) as PresetParseResult.Ok
        assertThat(r.preset.voice).isEqualTo(hindi)
        assertThat(r.warnings).isEmpty()
    }
}
