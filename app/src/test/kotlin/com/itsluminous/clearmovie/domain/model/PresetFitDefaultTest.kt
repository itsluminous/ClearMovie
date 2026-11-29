package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/**
 * cm-fit-type: a preset's default fit is read, written and copied into the
 * projects made from it, where new photos and videos take it; a preset from
 * before it, and a video made without a preset, keep Fill.
 */
class PresetFitDefaultTest {
    private fun parse(text: String): PresetParseResult.Ok {
        val r = PresetParser.parse(text)
        assertThat(r).isInstanceOf(PresetParseResult.Ok::class.java)
        return r as PresetParseResult.Ok
    }

    /** [Fixtures.preset] as `preset.json`, with `defaultFit` set to the JSON [value] (left out when null). */
    private fun withFit(value: String?): String {
        val base = Json.parseToJsonElement(PresetWriter.write(Fixtures.preset)).jsonObject - "defaultFit"
        return JsonObject(if (value == null) base else base + ("defaultFit" to Json.parseToJsonElement(value))).toString()
    }

    @Test
    fun `a preset without a default fit, from before it, reads as Fill with no warning`() {
        val r = parse(withFit(null))
        assertThat(r.preset.defaultFit).isEqualTo(Fit.FILL_CROP)
        assertThat(r.warnings).isEmpty()
    }

    @Test
    fun `every fit is written by its name and reads back`() {
        val names = mapOf(Fit.FILL_CROP to "fillCrop", Fit.FIT_BLUR to "fitBlur", Fit.FIT_BARS to "fitBars")
        for ((fit, name) in names) {
            val p = Fixtures.preset.copy(defaultFit = fit)
            val text = PresetWriter.write(p)
            assertThat(text).contains("\"defaultFit\": \"$name\"")
            val r = parse(text)
            assertThat(r.preset).isEqualTo(p)
            assertThat(r.warnings).isEmpty()
            assertThat(parse(withFit(JsonPrimitive(name).toString())).preset.defaultFit).isEqualTo(fit)
        }
    }

    @Test
    fun `a default fit this version does not know is an error, as for every other field`() {
        val r = PresetParser.parse(withFit("\"fitMirror\""))
        assertThat(r).isInstanceOf(PresetParseResult.Invalid::class.java)
    }

    @Test
    fun `a project made from the preset copies its default fit, and new photos and videos take it`() {
        for (fit in Fit.entries) {
            val project = ProjectFactory.fromPreset(Fixtures.PROJECT_ID, Fixtures.preset.copy(defaultFit = fit), Fixtures.presetMedia)
            assertThat(project.defaultFit).isEqualTo(fit)
        }
        // Without a preset, Fill, as before.
        assertThat(ProjectFactory.blank(Fixtures.PROJECT_ID).defaultFit).isEqualTo(Fit.FILL_CROP)
        // Only the default is new: every row and item is the one a Fill preset makes.
        val blur =
            ProjectFactory.fromPreset(
                Fixtures.PROJECT_ID,
                Fixtures.preset.copy(defaultFit = Fit.FIT_BLUR),
                Fixtures.presetMedia,
                SequentialIds("x"),
            )
        assertThat(blur.tracks).isEqualTo(Fixtures.presetProject().tracks)
    }

    @Test
    fun `a project keeps its default fit through storing, and one stored without it reads as Fill`() {
        val codec = ProjectCodec()
        val project = ProjectFactory.blank(Fixtures.PROJECT_ID).copy(defaultFit = Fit.FIT_BARS)
        val read = (codec.decode(codec.encode(project)) as ProjectDecodeResult.Ok).project
        assertThat(read.defaultFit).isEqualTo(Fit.FIT_BARS)
        val stored = Json.parseToJsonElement(codec.encode(ProjectFactory.blank(Fixtures.PROJECT_ID))).jsonObject - "defaultFit"
        val old = (codec.decode(JsonObject(stored).toString()) as ProjectDecodeResult.Ok).project
        assertThat(old.defaultFit).isEqualTo(Fit.FILL_CROP)
    }
}
