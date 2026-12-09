package com.itsluminous.clearmovie.render.plan

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.addCaptionFor
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rotate
import com.itsluminous.clearmovie.domain.model.setPhotoDuration
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.domain.model.setText
import org.junit.Test

/** The preview takes a caption-only change, or a picture in picture moved, without reloading its players (cm-captions, cm-pip-touch). */
class CaptionScheduleTest {
    private val preset = Fixtures.preset

    private fun schedule(p: Project) = PreviewSchedule.of(RenderPlanBuilder(preset).build(p, shortSide = 720))

    private val base =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, preset, Fixtures.presetMedia, SequentialIds("x"))
            .addToMain(listOf(Fixtures.photo("a"), Fixtures.photo("b")))
            .addCaptionFor(ClipId("a"), "Hello", SequentialIds("c"))

    @Test
    fun `a caption typed or added differs only in captions, a photo length does not`() {
        val id =
            base.tracks
                .flatMap { it.clips }
                .first { it is TextClip }
                .id
        val typed = base.setText(id, "Hello there")
        val added = base.addCaptionFor(ClipId("b"), "Second", SequentialIds("d"))
        assertThat(schedule(typed).differsOnlyInDrawing(schedule(base))).isTrue()
        assertThat(schedule(added).differsOnlyInDrawing(schedule(base))).isTrue()
        assertThat(schedule(typed)).isNotEqualTo(schedule(base))
        val longer = base.setPhotoDuration(ClipId("a"), 5000)
        assertThat(schedule(longer).differsOnlyInDrawing(schedule(base))).isFalse()
    }

    @Test
    fun `a picture in picture moved or resized differs only in drawing, a turned one does not`() {
        val rich = Fixtures.richProject(pipSideBySide = false)
        val pip = ClipId("pip1")
        val moved = rich.setPip(pip, PipPlacement(Corner.TOP_RIGHT, 0.6, Spot(0.9, 0.1)))
        val cornered = rich.setPip(pip, PipPlacement(Corner.TOP_LEFT, 0.2))
        assertThat(schedule(moved)).isNotEqualTo(schedule(rich))
        assertThat(schedule(moved).differsOnlyInDrawing(schedule(rich))).isTrue()
        assertThat(schedule(cornered).differsOnlyInDrawing(schedule(moved))).isTrue()
        // A turn changes what its player shows: a reload.
        assertThat(schedule(rich.rotate(pip)).differsOnlyInDrawing(schedule(rich))).isFalse()
    }
}
