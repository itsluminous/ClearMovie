package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/**
 * cm-voice-pick-sheet: a preset's default language is read, written and copied into its
 * projects; a project keeps the language and voice picked for it, with no schema change,
 * and every project and preset from before reads and writes the same bytes.
 */
class VoicePickTest {
    private val codec = ProjectCodec()

    private fun parse(text: String): PresetParseResult.Ok {
        val r = PresetParser.parse(text)
        assertThat(r).isInstanceOf(PresetParseResult.Ok::class.java)
        return r as PresetParseResult.Ok
    }

    /** [Fixtures.preset] as `preset.json`, with `defaultVoiceLanguage` set to the JSON [value] (left out when null). */
    private fun withLanguage(value: String?): String {
        val base = Json.parseToJsonElement(PresetWriter.write(Fixtures.preset)).jsonObject - PresetParser.DEFAULT_VOICE_LANGUAGE
        return JsonObject(
            if (value == null) base else base + (PresetParser.DEFAULT_VOICE_LANGUAGE to Json.parseToJsonElement(value)),
        ).toString()
    }

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/fixtures/project/$name")) { "missing fixture $name" }.readText()

    @Test
    fun `a preset without a default language, from before it, reads as none with no warning`() {
        val r = parse(withLanguage(null))
        assertThat(r.preset.voiceLanguage).isNull()
        assertThat(r.warnings).isEmpty()
        assertThat(parse(withLanguage("null")).preset.voiceLanguage).isNull()
        assertThat(PresetWriter.write(Fixtures.preset)).doesNotContain(PresetParser.DEFAULT_VOICE_LANGUAGE)
    }

    @Test
    fun `every language reads and writes by its id`() {
        for (language in SpokenLanguage.entries) {
            val r = parse(withLanguage("\"${language.id}\""))
            assertThat(r.preset.voiceLanguage).isEqualTo(language)
            assertThat(r.warnings).isEmpty()
            val p = Fixtures.preset.copy(voice = VoiceChoice.INDIAN_FEMALE, voiceLanguage = language)
            val written = PresetWriter.write(p)
            assertThat(written).contains("\"defaultVoiceLanguage\": \"${language.id}\"")
            assertThat(parse(written).preset).isEqualTo(p)
        }
    }

    @Test
    fun `a language this version does not know reads as none with a warning, and one that is not text is an error`() {
        val r = parse(withLanguage("\"ta\""))
        assertThat(r.preset.voiceLanguage).isNull()
        assertThat(r.warnings).containsExactly("defaultVoiceLanguage: unknown language, left out")
        for (value in listOf("1", "true", "{}")) {
            val bad = PresetParser.parse(withLanguage(value))
            assertThat(bad).isInstanceOf(PresetParseResult.Invalid::class.java)
            assertThat((bad as PresetParseResult.Invalid).errors).containsExactly("defaultVoiceLanguage: must be text")
        }
    }

    @Test
    fun `a project made from the preset copies its default language, and a preset without one copies none`() {
        val voiced =
            ProjectFactory.fromPreset(
                Fixtures.PROJECT_ID,
                Fixtures.preset.copy(voice = VoiceChoice.INDIAN_MALE, voiceLanguage = SpokenLanguage.HINDI),
                Fixtures.presetMedia,
            )
        assertThat(voiced.defaultVoice).isEqualTo(VoiceChoice.INDIAN_MALE)
        assertThat(voiced.defaultVoiceLanguage).isEqualTo(SpokenLanguage.HINDI)
        assertThat(voiced.voicePick).isNull()
        val plain = ProjectFactory.fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("x"))
        assertThat(plain.defaultVoiceLanguage).isNull()
        assertThat(plain).isEqualTo(Fixtures.presetProject())
    }

    @Test
    fun `a project keeps its pick in its schema, as the older form plus its lines at the end, and reads it back`() {
        val text = fixture("blank-v15.json")
        val read = (codec.decode(text) as ProjectDecodeResult.Ok).project
        val picked = read.copy(voicePick = VoicePick(VoiceChoice.INDIAN_FEMALE, SpokenLanguage.HINDI))
        val expected =
            text.replace(
                "    \"askShape\": false\n}",
                "    \"askShape\": false,\n    \"voicePick\": {\n        \"voice\": \"indian_female\",\n        \"language\": \"hi\"\n    }\n}",
            )
        assertThat(expected).isNotEqualTo(text)
        assertThat(codec.encode(picked)).isEqualTo(expected)
        assertThat(expected).startsWith("{\n    \"schemaVersion\": 15,")
        assertThat((codec.decode(expected) as ProjectDecodeResult.Ok).project).isEqualTo(picked)
        // No change is a pick too, with its language.
        val none = read.copy(voicePick = VoicePick(VoiceChoice.NONE, SpokenLanguage.ENGLISH), defaultVoiceLanguage = SpokenLanguage.HINDI)
        assertThat((codec.decode(codec.encode(none)) as ProjectDecodeResult.Ok).project).isEqualTo(none)
    }

    @Test
    fun `a project from before the pick reads with none and is written back byte for byte`() {
        for (name in listOf("rich-v15.json", "blank-v15.json")) {
            val text = fixture(name)
            val read = (codec.decode(text) as ProjectDecodeResult.Ok).project
            assertThat(read.voicePick).isNull()
            assertThat(read.defaultVoiceLanguage).isNull()
            assertThat(codec.encode(read)).isEqualTo(text)
        }
    }

    @Test
    fun `a voice keeps to the language it is offered in first, English where it speaks it`() {
        assertThat(VoiceChoice.NONE.firstLanguage()).isEqualTo(SpokenLanguage.ENGLISH)
        assertThat(VoiceChoice.INDIAN_MALE.firstLanguage()).isEqualTo(SpokenLanguage.ENGLISH)
        assertThat(VoiceChoice.BRITISH_FEMALE.firstLanguage()).isEqualTo(SpokenLanguage.ENGLISH)
        val phoneHindi = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local")
        assertThat(phoneHindi.firstLanguage()).isEqualTo(SpokenLanguage.HINDI)
    }

    @Test
    fun `a pick or language this version does not know is left out, and the video still opens`() {
        val text = fixture("blank-v15.json")
        for (extra in listOf(
            "\"voicePick\": {\"voice\": \"future_voice\", \"language\": \"hi\"}",
            "\"voicePick\": {\"voice\": \"indian_male\", \"language\": \"ta\"}",
            "\"voicePick\": \"indian_male\"",
            "\"voicePick\": {\"voice\": 3}",
            "\"defaultVoiceLanguage\": \"ta\"",
            "\"defaultVoiceLanguage\": 1",
        )) {
            val odd = text.replace("    \"askShape\": false\n}", "    \"askShape\": false,\n    $extra\n}")
            assertThat(odd).isNotEqualTo(text)
            val r = codec.decode(odd)
            assertThat(r).isInstanceOf(ProjectDecodeResult.Ok::class.java)
            val read = (r as ProjectDecodeResult.Ok).project
            assertThat(read.voicePick).isNull()
            assertThat(read.defaultVoiceLanguage).isNull()
            assertThat(codec.encode(read)).isEqualTo(text)
        }
        // What it knows it keeps, beside one it does not.
        val half =
            text.replace(
                "    \"askShape\": false\n}",
                "    \"askShape\": false,\n    \"defaultVoiceLanguage\": \"hi\",\n    \"voicePick\": {}\n}",
            )
        val read = (codec.decode(half) as ProjectDecodeResult.Ok).project
        assertThat(read.defaultVoiceLanguage).isEqualTo(SpokenLanguage.HINDI)
        assertThat(read.voicePick).isNull()
    }

    @Test
    fun `an older schema with a stray pick it cannot read opens, migrated, with the pick left out`() {
        val text = fixture("rich-v9.json")
        val stray =
            text.trimEnd().removeSuffix("}").trimEnd() + ",\n    \"voicePick\": {\"voice\": \"future_voice\", \"language\": \"hi\"}\n}\n"
        val plain = codec.decode(text) as ProjectDecodeResult.Ok
        val odd = codec.decode(stray)
        assertThat(odd).isInstanceOf(ProjectDecodeResult.Ok::class.java)
        assertThat((odd as ProjectDecodeResult.Ok).project).isEqualTo(plain.project)
    }
}
