package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import com.itsluminous.clearmovie.domain.model.Fixtures.withFrameMusicRow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertThrows
import org.junit.Test

/** Versioned, canonical project JSON: golden round trips, defaults, migration and refusals. */
class ProjectCodecTest {
    private val codec = ProjectCodec()

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/fixtures/project/$name")) { "missing fixture $name" }.readText()

    private fun ok(text: String): ProjectDecodeResult.Ok {
        val result = codec.decode(text)
        assertThat(result).isInstanceOf(ProjectDecodeResult.Ok::class.java)
        return result as ProjectDecodeResult.Ok
    }

    private fun failed(
        text: String,
        c: ProjectCodec = codec,
    ): ProjectDecodeResult.Reason {
        val result = c.decode(text)
        assertThat(result).isInstanceOf(ProjectDecodeResult.Failed::class.java)
        return (result as ProjectDecodeResult.Failed).reason
    }

    /**
     * What a stored [name] ("rich" or "blank") of schemas 1 to 9 saves as now: the blank fixture, or the rich
     * project with the ids the factory gave then (its spoken ending held a frame on MAIN, and its frame's sound was a
     * frame music row, which reading moves onto the frame: cm-frame-item-controls).
     */
    private fun current(name: String): String =
        if (name == "rich") codec.encode(Fixtures.richProject(legacy = true)) else fixture("$name-v16.json")

    @Test
    fun `golden fixtures round-trip byte for byte`() {
        for (name in listOf("rich-v16.json", "blank-v16.json")) {
            val text = fixture(name)
            assertThat(codec.encode(ok(text).project)).isEqualTo(text)
        }
    }

    @Test
    fun `a schema 2 project reads as landscape, never asks for a shape, and saves at the current schema`() {
        // cm-aspect-ratio: schema 3 adds the video's shape. Every older video was 16:9.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v2.json"))
            assertThat(result.fromVersion).isEqualTo(2)
            // Only the rich one has a spoken ending, which reading puts on its voice row alone (cm-ending-audio).
            assertThat(result.repaired).isEqualTo(name == "rich")
            assertThat(result.project.shape).isEqualTo(CanvasShape.LANDSCAPE)
            assertThat(result.project.askShape).isFalse()
            assertThat(codec.encode(result.project)).isEqualTo(current(name))
        }
    }

    @Test
    fun `a schema 3 project reads exactly as before and saves at the current schema`() {
        // cm-timeline-handles: schema 4 adds detached sides and a music row's talk level; schema 3 has neither.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v3.json"))
            assertThat(result.fromVersion).isEqualTo(3)
            // Only the rich one has a spoken ending, which reading puts on its voice row alone (cm-ending-audio).
            assertThat(result.repaired).isEqualTo(name == "rich")
            assertThat(codec.encode(result.project)).isEqualTo(current(name))
            val captions =
                result.project.tracks
                    .flatMap { it.clips }
                    .filterIsInstance<TextClip>()
            assertThat(captions.mapNotNull { it.attachedTo }.none { it.partlyDetached }).isTrue()
            assertThat(result.project.tracks.all { it.lowerToDb == null }).isTrue()
        }
    }

    @Test
    fun `a schema 4 dragged side, a time in the video, reads as the same time kept as a distance from its item`() {
        // cm-timeline-handles: schema 4 (unreleased) kept the time; schema 5 keeps the distance from the item's edge.
        val v4 =
            fixture("rich-v4.json")
                .replace(
                    "\"startMs\": 6500,\n                    \"durationMs\": 3600,",
                    "\"startMs\": 7000,\n                    \"durationMs\": 3100,",
                ).replace(
                    "\"clip\": \"photo1\",\n                        \"offsetMs\": 0,\n                        \"whole\": true",
                    "\"clip\": \"photo1\",\n                        \"offsetMs\": 0,\n                        \"whole\": true,\n                        \"detachedStartMs\": 7000",
                )
        assertThat(v4).contains("detachedStartMs")
        val result = ok(v4)
        assertThat(result.fromVersion).isEqualTo(4)
        val caption =
            result.project.tracks
                .flatMap { it.clips }
                .filterIsInstance<TextClip>()
                .single { it.text == "Welcome" }
        assertThat(caption.startMs to caption.endMs).isEqualTo(7000L to 10_100L)
        // photo1 starts at 6.5 s: the start is 0.5 s into it.
        assertThat(caption.attachedTo!!.detachedStartOffsetMs).isEqualTo(500L)
        assertThat(codec.encode(result.project)).contains("\"detachedStartOffsetMs\": 500")
    }

    @Test
    fun `a schema 4 preset frame's dragged end reads as the same time, as a distance from the video's end`() {
        val rich = Fixtures.richProject()
        val frame = rich.byRole(PresetRole.FRAME).clips.single()
        val dragged = rich.resizeClip(frame.id, ResizeEdge.END, frame.endMs - 700)
        val offset = (dragged.requireClip(frame.id) as OverlayClip).detachedEndOffsetMs!!
        assertThat(offset).isEqualTo(-700L)
        // The same project as schema 4 wrote it: the end as a time in the video, and the frame's sound a frame music
        // row dragged with it (cm-frame-item-controls), which reading moves onto the frame.
        val older = rich.withFrameMusicRow()
        val music = older.byRole(PresetRole.FRAME_MUSIC).clips.single()
        val draggedOlder =
            older.resizeClip(frame.id, ResizeEdge.END, frame.endMs - 700).resizeClip(
                music.id,
                ResizeEdge.END,
                frame.endMs - 700,
            )
        val v4 =
            codec
                .encode(draggedOlder)
                .replace("\"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION}", "\"schemaVersion\": 4")
                .replace("\"detachedEndOffsetMs\": -700", "\"detachedEndMs\": ${frame.endMs - 700}")
        val read = ok(v4)
        assertThat(read.fromVersion).isEqualTo(4)
        assertThat(read.project).isEqualTo(dragged)
    }

    @Test
    fun `detached sides and a talk level survive a save`() {
        val rich = Fixtures.richProject()
        // The preset frame's row: its frame plays its own sound (cm-frame-item-controls).
        val music = rich.byRole(PresetRole.FRAME)
        var project = rich.setTalkLowering(music.id, lower = true, levelDb = -9.5)
        // A caption's start dragged, and the preset frame's end.
        val caption =
            project.tracks
                .flatMap { it.clips }
                .filterIsInstance<TextClip>()
                .first { it.attachedTo?.whole == true }
        project = project.resizeClip(caption.id, ResizeEdge.START, caption.startMs + 100)
        val frame = project.byRole(PresetRole.FRAME).clips.single()
        project = project.resizeClip(frame.id, ResizeEdge.END, frame.endMs - 100)
        assertThat(project.validate()).isEmpty()
        val text = codec.encode(project)
        assertThat(text).contains("\"lowerToDb\": -9.5")
        assertThat(text).contains("\"detachedStartOffsetMs\"")
        assertThat(text).contains("\"detachedEndOffsetMs\"")
        assertThat(ok(text).project).isEqualTo(project)
        // A default (null) is left out, so a project without one is byte for byte what schema 3 wrote.
        assertThat(codec.encode(rich)).doesNotContain("lowerToDb")
        assertThat(codec.encode(rich)).doesNotContain("detached")
    }

    @Test
    fun `an upright or square video keeps its shape and its question through a save`() {
        for (shape in CanvasShape.entries) {
            val project = Fixtures.richProject().setShape(shape).copy(askShape = true)
            val back = ok(codec.encode(project)).project
            assertThat(back.shape).isEqualTo(shape)
            assertThat(back.askShape).isTrue()
            assertThat(back).isEqualTo(project)
        }
        assertThat(codec.encode(Fixtures.richProject().setShape(CanvasShape.PORTRAIT))).contains("\"shape\": \"portrait\"")
        // A shape this app does not know is refused, never read as some other shape.
        val unknown = fixture("blank-v8.json").replace("\"shape\": \"landscape\"", "\"shape\": \"cinema\"")
        assertThat(failed(unknown)).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
    }

    @Test
    fun `a schema 5 project reads exactly as before, its frames at the frame music's level, and saves at the current schema`() {
        // cm-frame-audio: schema 6 adds a frame's volumeDb, the level of its own sound; schema 5 has none.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v5.json"))
            assertThat(result.fromVersion).isEqualTo(5)
            // Only the rich one has a spoken ending, which reading puts on its voice row alone (cm-ending-audio).
            assertThat(result.repaired).isEqualTo(name == "rich")
            assertThat(codec.encode(result.project)).isEqualTo(current(name))
            val frames =
                result.project.tracks
                    .flatMap { it.clips }
                    .filterIsInstance<OverlayClip>()
            assertThat(frames.all { it.volumeDb == FrameMusic.DEFAULT_GAIN_DB }).isTrue()
        }
    }

    @Test
    fun `a schema 6 project reads exactly as before and saves at the current schema`() {
        // cm-voice-ducking: schema 7 gives photo-and-video rows Lower for talk. A schema 6 file already wrote
        // lowerWhenTalking on every row (its own choices: the next test).
        for (name in listOf("rich", "blank")) {
            val text = fixture("$name-v6.json")
            val result = ok(text)
            assertThat(result.fromVersion).isEqualTo(6)
            // Only the rich one has a spoken ending, which reading puts on its voice row alone (cm-ending-audio).
            assertThat(result.repaired).isEqualTo(name == "rich")
            assertThat(codec.encode(result.project)).isEqualTo(current(name))
        }
    }

    @Test
    fun `a schema 8 project reads exactly as before and saves at the current schema`() {
        // cm-voice-phone-tts: schema 9 lets a voice be one of the phone's own. Every schema 8 voice is the pack's.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v8.json"))
            assertThat(result.fromVersion).isEqualTo(8)
            // Only the rich one has a spoken ending, which reading puts on its voice row alone (cm-ending-audio).
            assertThat(result.repaired).isEqualTo(name == "rich")
            assertThat(codec.encode(result.project)).isEqualTo(current(name))
        }
    }

    @Test
    fun `a schema 11 project reads exactly as before, its picture in picture in its corner, and saves at the current schema`() {
        // cm-pip-touch: schema 12 lets a picture in picture be dragged off its corner (`spot`). A schema 11 one has
        // none, so it stays in its corner at its size, and nothing needs saving back.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v11.json"))
            assertThat(result.fromVersion).isEqualTo(11)
            assertThat(result.repaired).isFalse()
        }
        val rich = ok(fixture("rich-v11.json")).project
        assertThat(
            rich,
        ).isEqualTo(Fixtures.richProject(pipSpot = false, pipSideBySide = false, pipShape = false, placed = false, repeat = false))
        val pip = (rich.requireClip(ClipId("pip1")) as MediaClip).pip
        assertThat(pip).isEqualTo(PipPlacement(Corner.BOTTOM_LEFT, 0.3))
        assertThat(pip?.inCorner).isTrue()
        assertThat(codec.encode(ok(fixture("blank-v11.json")).project)).isEqualTo(fixture("blank-v16.json"))
        // Written back at the current schema with no spot, and read again: the same project.
        val saved = codec.encode(rich)
        assertThat(saved).startsWith("{\n    \"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION},")
        assertThat(saved).doesNotContain("\"spot\"")
        assertThat(ok(saved).project).isEqualTo(rich)
    }

    @Test
    fun `a schema 12 project reads exactly as before, its picture in picture small, and saves at the current schema`() {
        // cm-split-screen: schema 13 lets a picture in picture share the picture side by side (`sideBySide`). A schema 12
        // one has none, so it stays a small picture where it was, and nothing needs saving back.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v12.json"))
            assertThat(result.fromVersion).isEqualTo(12)
            assertThat(result.repaired).isFalse()
        }
        val rich = ok(fixture("rich-v12.json")).project
        assertThat(rich).isEqualTo(Fixtures.richProject(pipSideBySide = false, pipShape = false, placed = false, repeat = false))
        val pip = (rich.requireClip(ClipId("pip1")) as MediaClip).pip
        assertThat(pip).isEqualTo(PipPlacement(Corner.BOTTOM_LEFT, 0.3, Spot(0.25, 0.6)))
        assertThat(pip?.sideBySide).isNull()
        assertThat(codec.encode(ok(fixture("blank-v12.json")).project)).isEqualTo(fixture("blank-v16.json"))
        val saved = codec.encode(rich)
        assertThat(saved).startsWith("{\n    \"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION},")
        assertThat(saved).doesNotContain("\"sideBySide\"")
        assertThat(ok(saved).project).isEqualTo(rich)
    }

    @Test
    fun `a schema 13 project reads exactly as before, its picture in picture a landscape rectangle, and saves at the current schema`() {
        // cm-pip-shapes: schema 14 gives a picture in picture a shape and a way to hold its rectangle. A schema 13
        // one has neither, so it is the landscape rectangle it was, at the same place and size, its Two pictures
        // row and share as they were.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v13.json"))
            assertThat(result.fromVersion).isEqualTo(13)
            assertThat(result.repaired).isFalse()
        }
        val rich = ok(fixture("rich-v13.json")).project
        assertThat(rich).isEqualTo(Fixtures.richProject(pipShape = false, placed = false, repeat = false))
        val pip = (rich.requireClip(ClipId("pip1")) as MediaClip).pip!!
        assertThat(pip).isEqualTo(PipPlacement(Corner.BOTTOM_LEFT, 0.3, Spot(0.25, 0.6), SideBySide(SplitSide.LEFT, 0.4)))
        assertThat(pip.shape).isEqualTo(PipShape.RECTANGLE)
        assertThat(pip.orientation).isEqualTo(PipOrientation.LANDSCAPE)
        assertThat(codec.encode(ok(fixture("blank-v13.json")).project)).isEqualTo(fixture("blank-v16.json"))
        // Written back with its shape spelt out, and read again: the same project.
        val saved = codec.encode(rich)
        assertThat(saved).startsWith("{\n    \"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION},")
        assertThat(saved).contains("\"shape\": \"rectangle\"")
        assertThat(saved).contains("\"orientation\": \"landscape\"")
        assertThat(ok(saved).project).isEqualTo(rich)
    }

    @Test
    fun `every picture-in-picture shape and way keeps through a save`() {
        val rich = Fixtures.richProject(pipSideBySide = false)
        for (shape in PipShape.entries) {
            for (orientation in PipOrientation.entries) {
                val pip = PipPlacement(Corner.TOP_RIGHT, 0.4, Spot(0.3, 0.7), shape = shape, orientation = orientation)
                val shaped = rich.setPip(ClipId("pip1"), pip)
                assertThat(ok(codec.encode(shaped)).project).isEqualTo(shaped)
            }
        }
    }

    @Test
    fun `a picture-in-picture shape this version does not know is refused`() {
        val text = fixture("rich-v16.json").replace("\"shape\": \"cloud\"", "\"shape\": \"star\"")
        assertThat(text).isNotEqualTo(fixture("rich-v16.json"))
        assertThat(failed(text)).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
    }

    @Test
    fun `a Two pictures row and its item's side and share are kept through a save, and a small picture row is unchanged`() {
        val rich = Fixtures.richProject()
        val shared = rich.setPip(ClipId("pip1"), PipPlacement(Corner.TOP_RIGHT, 0.55, Spot(1.0, 0.0), SideBySide(SplitSide.BOTTOM, 0.65)))
        val text = codec.encode(shared)
        assertThat(text).contains("\"sideBySide\": true")
        assertThat(ok(text).project).isEqualTo(shared)
        // Only that row says so: no other row has the line.
        assertThat(Regex("\"sideBySide\": true").findAll(text).count()).isEqualTo(1)
        assertThat(codec.encode(Fixtures.richProject(pipSideBySide = false))).doesNotContain("\"sideBySide\"")
    }

    @Test
    fun `a stored item whose side does not match its row reads as its row shows it`() {
        // A small picture row's item stored with a side is shown small; a Two pictures row's item stored without one
        // shares the picture as the video's shape suits.
        val small = fixture("rich-v16.json").replace(",\n            \"sideBySide\": true", "")
        assertThat(small).isNotEqualTo(fixture("rich-v16.json"))
        assertThat((ok(small).project.requireClip(ClipId("pip1")) as MediaClip).pip?.sideBySide).isNull()
        val bare =
            fixture(
                "rich-v16.json",
            ).replace(
                ",\n                        \"sideBySide\": {\n                            \"side\": \"left\",\n                            \"share\": 0.4\n                        }",
                "",
            )
        assertThat(bare).isNotEqualTo(fixture("rich-v16.json"))
        assertThat((ok(bare).project.requireClip(ClipId("pip1")) as MediaClip).pip?.sideBySide).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
    }

    @Test
    fun `a picture in picture with a share out of range, or a side this version does not know, is refused`() {
        val good = fixture("rich-v16.json")
        for ((from, to) in listOf(
            "\"share\": 0.4" to "\"share\": 0.95",
            "\"share\": 0.4" to "\"share\": 0.1",
            "\"side\": \"left\"" to "\"side\": \"middle\"",
        )) {
            val text = good.replace(from, to)
            assertThat(text).isNotEqualTo(good)
            assertThat(failed(text)).isAnyOf(ProjectDecodeResult.Reason.INVALID, ProjectDecodeResult.Reason.MALFORMED)
        }
        assertThat(failed(good.replace("\"share\": 0.4", "\"share\": 0.95"))).isEqualTo(ProjectDecodeResult.Reason.INVALID)
        assertThrows(IllegalArgumentException::class.java) {
            Fixtures.richProject().setPip(ClipId("pip1"), PipPlacement(sideBySide = SideBySide(SplitSide.LEFT, 0.85)))
        }
    }

    @Test
    fun `a dragged picture in picture keeps its place through a save`() {
        val rich = Fixtures.richProject(placed = false, repeat = false)
        val dragged = rich.setPip(ClipId("pip1"), PipPlacement(Corner.TOP_RIGHT, 0.55, Spot(1.0, 0.0)))
        assertThat(ok(codec.encode(dragged)).project).isEqualTo(dragged)
        // Back in a corner, the place is gone from the file.
        val cornered = dragged.setPip(ClipId("pip1"), PipPlacement(Corner.TOP_LEFT, 0.55))
        assertThat(codec.encode(cornered)).doesNotContain("\"spot\"")
    }

    @Test
    fun `a picture in picture placed outside its room is refused`() {
        // Only the picture in picture's spot (the photo's zoomed view has an "x" of 0.25 too).
        val pip = "\"scale\": 0.3,\n                        \"spot\": {\n                            \"x\": "
        val text = fixture("rich-v16.json").replace(pip + "0.25,", pip + "1.5,")
        assertThat(text).isNotEqualTo(fixture("rich-v16.json"))
        assertThat(text).contains("\"zoom\": 1.5,\n                        \"spot\": {\n                            \"x\": 0.25,")
        assertThat(failed(text)).isEqualTo(ProjectDecodeResult.Reason.INVALID)
        assertThrows(IllegalArgumentException::class.java) {
            Fixtures.richProject().setPip(ClipId("pip1"), PipPlacement(Corner.TOP_LEFT, 0.3, Spot(-0.1, 0.5)))
        }
    }

    @Test
    fun `a schema 15 project reads exactly as before, every animation playing once, and saves at the current schema`() {
        // cm-more-animations: schema 16 lets a start animation repeat (`repeat`). A schema 15 one has none, so it
        // plays once, and nothing needs saving back.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v15.json"))
            assertThat(result.fromVersion).isEqualTo(15)
            assertThat(result.repaired).isFalse()
        }
        val rich = ok(fixture("rich-v15.json")).project
        assertThat(rich).isEqualTo(Fixtures.richProject(repeat = false))
        val repeats = rich.tracks.flatMap { it.clips }.mapNotNull { it.animations.start?.repeat }
        assertThat(repeats).isEmpty()
        assertThat(codec.encode(ok(fixture("blank-v15.json")).project)).isEqualTo(fixture("blank-v16.json"))
        val saved = codec.encode(rich)
        assertThat(saved).startsWith("{\n    \"schemaVersion\": 16,")
        assertThat(saved).doesNotContain("\"holdMs\"")
        assertThat(ok(saved).project).isEqualTo(rich)
    }

    @Test
    fun `a damaged repeat is repaired as the file is read, and no edit makes one`() {
        // One bad number never costs the whole video: a wait out of range is brought into it, and a repeat
        // on an end animation is dropped, and the project is flagged to be saved back.
        val text = fixture("rich-v16.json")
        val long = ok(text.replace("\"holdMs\": 2000", "\"holdMs\": 60000"))
        assertThat(long.repaired).isTrue()
        assertThat(
            long.project
                .requireClip(ClipId("card1"))
                .animations.start!!
                .repeat,
        ).isEqualTo(AnimRepeat(AnimRepeat.MAX_HOLD_MS))
        val onEnd =
            text.replace(
                "\"kind\": \"fadeOut\",\n                            \"durationMs\": 700,\n                            \"seed\": 0\n",
                "\"kind\": \"fadeOut\",\n                            \"durationMs\": 700,\n                            \"seed\": 0,\n" +
                    "                            \"repeat\": {\"holdMs\": 2000}\n",
            )
        assertThat(onEnd).isNotEqualTo(text)
        val end = ok(onEnd)
        assertThat(end.repaired).isTrue()
        assertThat(
            end.project
                .requireClip(ClipId("video2b"))
                .animations.end,
        ).isEqualTo(Anim(AnimKind.FADE_OUT, 700))
        // And no edit makes one.
        assertThrows(IllegalArgumentException::class.java) {
            Fixtures.richProject().setAnimation(ClipId("video2b"), AnimSlot.END, Anim(AnimKind.FADE_OUT, 700, repeat = AnimRepeat()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Fixtures.richProject().setAnimation(ClipId("card1"), AnimSlot.START, Anim(AnimKind.FLASH, 600, repeat = AnimRepeat(500)))
        }
    }

    @Test
    fun `a schema 14 project reads exactly as before, nothing zoomed or moved, and saves at the current schema`() {
        // cm-place-others: schema 15 lets a photo or video on MAIN be zoomed and moved (`view`) and a frame be moved and
        // made smaller (`place`). A schema 14 one has neither, so every picture and frame is drawn as before.
        for (name in listOf("rich", "blank")) {
            val result = ok(fixture("$name-v14.json"))
            assertThat(result.fromVersion).isEqualTo(14)
            assertThat(result.repaired).isFalse()
        }
        val rich = ok(fixture("rich-v14.json")).project
        assertThat(rich).isEqualTo(Fixtures.richProject(placed = false, repeat = false))
        assertThat(
            rich.tracks
                .flatMap { it.clips }
                .filterIsInstance<MediaClip>()
                .all { it.view == null },
        ).isTrue()
        assertThat(
            rich.tracks
                .flatMap { it.clips }
                .filterIsInstance<OverlayClip>()
                .all { it.place == null },
        ).isTrue()
        assertThat(codec.encode(ok(fixture("blank-v14.json")).project)).isEqualTo(fixture("blank-v16.json"))
        val saved = codec.encode(rich)
        assertThat(saved).startsWith("{\n    \"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION},")
        assertThat(saved).doesNotContain("\"view\"")
        assertThat(saved).doesNotContain("\"place\"")
        assertThat(ok(saved).project).isEqualTo(rich)
    }

    @Test
    fun `a zoomed photo and a moved frame keep their places through a save, and back to normal leaves the file`() {
        val rich = Fixtures.richProject()
        val placed =
            rich
                .setView(
                    ClipId("photo1"),
                    PictureView(3.0, Spot(0.0, 0.5)),
                ).setFramePlace(ClipId("sparkle2"), FramePlace(0.3, Spot(0.5, 1.0)))
        assertThat(ok(codec.encode(placed)).project).isEqualTo(placed)
        val normal =
            placed
                .setView(ClipId("photo1"), null)
                .setView(ClipId("video1"), PictureView.PLAIN)
                .setFramePlace(ClipId("sparkle"), FramePlace())
                .setFramePlace(ClipId("sparkle2"), null)
        val text = codec.encode(normal)
        assertThat(text).doesNotContain("\"view\"")
        assertThat(text).doesNotContain("\"place\"")
    }

    @Test
    fun `a zoom or a frame place out of range is refused`() {
        val current = fixture("rich-v16.json")
        for ((from, to) in listOf(
            "\"zoom\": 1.5," to "\"zoom\": 0.5,",
            "\"zoom\": 1.5," to "\"zoom\": 9.0,",
            "\"scale\": 0.6," to "\"scale\": 1.2,",
            "\"scale\": 0.6," to "\"scale\": 0.1,",
            "\"zoom\": 1.5," to "\"zoom\": 1e308,",
            // The place's spot (the only "y": 0.0), and the view's (its "x" follows its zoom), outside 0..1.
            "\"y\": 0.0\n" to "\"y\": -0.1\n",
            "\"zoom\": 1.5,\n                        \"spot\": {\n                            \"x\": 0.25," to
                "\"zoom\": 1.5,\n                        \"spot\": {\n                            \"x\": 1.5,",
            // A zoom on a picture in picture (here one side by side): only a photo or video on MAIN has one.
            "\"orientation\": \"portrait\"\n                    }," to
                "\"orientation\": \"portrait\"\n                    },\n" +
                "                    \"view\": {\n                        \"zoom\": 2.0\n                    },",
        )) {
            val text = current.replace(from, to)
            assertWithMessage(to).that(text).isNotEqualTo(current)
            assertWithMessage(to).that(failed(text)).isEqualTo(ProjectDecodeResult.Reason.INVALID)
        }
        val rich = Fixtures.richProject()
        assertThrows(IllegalArgumentException::class.java) { rich.setView(ClipId("photo1"), PictureView(0.9)) }
        assertThrows(IllegalArgumentException::class.java) { rich.setView(ClipId("photo1"), PictureView(2.0, Spot(1.2, 0.0))) }
        assertThrows(IllegalArgumentException::class.java) { rich.setFramePlace(ClipId("sparkle"), FramePlace(1.5)) }
        // Only a photo or video on MAIN is zoomed this way: a picture in picture is moved as a whole.
        assertThrows(IllegalArgumentException::class.java) { rich.setView(ClipId("pip1"), PictureView(2.0)) }
    }

    @Test
    fun `a schema 6 file's own Lower for talk choices are read as written`() {
        // The frame music row turned off, and the user's frame row at its own level, as a schema 6 app wrote them.
        val v6 =
            fixture("rich-v6.json")
                .replace(
                    "\"presetRole\": \"frameMusic\",\n            \"lowerWhenTalking\": true",
                    "\"presetRole\": \"frameMusic\",\n            \"lowerWhenTalking\": false",
                ).replace(
                    "\"id\": \"overlay\",",
                    "\"id\": \"overlay\",\n            \"lowerToDb\": -9.0,",
                )
        assertThat(v6).contains("\"lowerWhenTalking\": false")
        assertThat(v6).contains("\"lowerToDb\": -9.0")
        val result = ok(v6)
        assertThat(result.fromVersion).isEqualTo(6)
        val p = result.project
        // The frame music row's choice moved onto the frame's row with its sound (cm-frame-item-controls).
        assertThat(p.tracks.none { it.presetRole == PresetRole.FRAME_MUSIC }).isTrue()
        assertThat(p.byRole(PresetRole.FRAME).lowerWhenTalking).isFalse()
        assertThat(p.tracks.single { it.id == TrackId("overlay") }.lowerToDb).isEqualTo(-9.0)
        // Every other row keeps the default, so it takes the ladder.
        assertThat(p.tracks.filter { it.isLoweredForTalk && it.presetRole != PresetRole.FRAME }.all { it.lowerWhenTalking }).isTrue()
        val saved = codec.encode(p)
        assertThat(saved).startsWith("{\n    \"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION},")
        assertThat(ok(saved).project).isEqualTo(p)
    }

    @Test
    fun `a photo-and-video row's Lower for talk survives a save`() {
        val rich = Fixtures.richProject()
        val pip = rich.tracks.first { it.type == TrackType.VISUAL }
        val project =
            rich
                .setTalkLowering(
                    rich.main.id,
                    lower = false,
                    levelDb = null,
                ).setTalkLowering(pip.id, lower = true, levelDb = -9.0)
        assertThat(project.validate()).isEmpty()
        val back = ok(codec.encode(project)).project
        assertThat(back).isEqualTo(project)
        assertThat(back.main.lowerWhenTalking).isFalse()
        assertThat(back.tracks.single { it.id == pip.id }.lowerToDb).isEqualTo(-9.0)
    }

    @Test
    fun `a frame's volume and a frame row's talk level survive a save`() {
        val rich = Fixtures.richProject()
        val row = rich.tracks.first { it.type == TrackType.OVERLAY && it.presetRole == null }
        val frame = row.clips.filterIsInstance<OverlayClip>().first()
        val project = rich.setVolume(frame.id, -3.5).setTalkLowering(row.id, lower = false, levelDb = -18.0)
        assertThat(project.validate()).isEmpty()
        val text = codec.encode(project)
        assertThat(text).contains("\"volumeDb\": -3.5")
        assertThat(ok(text).project).isEqualTo(project)
    }

    @Test
    fun `the rich fixture is the project the test builds`() {
        // If the model changes shape, this fails before the byte comparison
        // hides why; regenerate the fixture only for an intended change.
        assertThat(ok(fixture("rich-v16.json")).project).isEqualTo(Fixtures.richProject())
        assertThat(codec.encode(Fixtures.richProject())).isEqualTo(fixture("rich-v16.json"))
    }

    @Test
    fun `a schema 10 project's frame music row moves onto its frame, flagged to be saved back`() {
        // cm-frame-item-controls: the preset frame plays its own sound. The schema 10 file's frame music row played
        // all of the frame's file, in step with it, so reading moves it onto the frame and saves it back.
        val result = ok(fixture("rich-v10.json"))
        assertThat(result.fromVersion).isEqualTo(10)
        assertThat(result.repaired).isTrue()
        assertThat(
            result.project,
        ).isEqualTo(
            Fixtures.richProject(
                ids = Fixtures.v10Ids("g"),
                frameControls = false,
                pipSpot = false,
                pipSideBySide = false,
                pipShape = false,
                placed = false,
                repeat = false,
            ),
        )
        assertThat(result.project.tracks.none { it.presetRole == PresetRole.FRAME_MUSIC }).isTrue()
    }

    @Test
    fun `a schema 1 project reads as before, its captions free, and saves at the current schema`() {
        // cm-captions: schema 2 adds TextClip.attachedTo. A schema 1 caption has none, so it keeps its own times.
        for (name in listOf("rich-v1.json", "blank-v1.json")) {
            val result = ok(fixture(name))
            assertThat(result.fromVersion).isEqualTo(1)
            assertThat(result.repaired).isEqualTo(name.startsWith("rich"))
            assertThat(codec.encode(result.project)).startsWith("{\n    \"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION},")
        }
        val rich = ok(fixture("rich-v1.json")).project
        assertThat(rich).isEqualTo(Fixtures.richProjectV1())
        assertThat(
            rich.tracks
                .flatMap { it.clips }
                .filterIsInstance<TextClip>()
                .map { it.attachedTo },
        ).containsExactly(null, null)
        // Schema 3 written back, then read: the same project.
        assertThat(ok(codec.encode(rich)).project).isEqualTo(rich)
        // The app's chain starts at schema 1.
        assertThat(ProjectMigrations().oldestVersion).isEqualTo(1)
        assertThat(ProjectMigrations.CURRENT_VERSION).isEqualTo(16)
    }

    @Test
    fun `optional fields decode to their defaults when absent, and unknown ones are ignored`() {
        val result = ok(fixture("minimal-v1.json"))
        assertThat(result.fromVersion).isEqualTo(1)
        val p = result.project
        assertThat(p.name).isNull()
        assertThat(p.presetId).isNull()
        assertThat(p.ducking).isEqualTo(DuckingSpec())
        assertThat(p.captionDefaults).isEqualTo(CaptionStyle.STANDARD)
        assertThat(p.transitionForAll).isNull()
        val video = p.requireClip(ClipId("v")) as VideoClip
        assertThat(video.trimStartMs to video.trimEndMs).isEqualTo(0L to 5000L)
        assertThat(video.speed).isEqualTo(Speed.X1)
        assertThat(video.loops).isEqualTo(1)
        assertThat(video.transitionToNext).isNull()
        assertThat(video.animations).isEqualTo(Animations.NONE)
        assertThat(video.media).isEqualTo(MediaRef.Copied("v.mp4"))
        val photo = p.requireClip(ClipId("p")) as PhotoClip
        assertThat(photo.fit).isEqualTo(Fit.FILL_CROP)
        assertThat(photo.rotation).isEqualTo(Rotation.R0)
        val track = p.requireTrack(TrackId("t"))
        assertThat(track.muted).isFalse()
        assertThat(track.enabled).isTrue()
        assertThat((track.clips.single() as TextClip).style).isEqualTo(CaptionStyleOverride.NONE)
    }

    @Test
    fun `an older schema is migrated step by step`() {
        // Schema 1 is the first shipped one, so this uses a test-only schema 0
        // in which rows were "rows" and their clips "items".
        val renames: (JsonObject) -> JsonObject = { old ->
            val rows =
                old.getValue("rows").jsonArray.map { row ->
                    val o = row.jsonObject
                    JsonObject(o - "items" + ("clips" to o.getValue("items")))
                }
            JsonObject(old - "rows" + ("tracks" to JsonArray(rows)))
        }
        val migrating = ProjectCodec(ProjectMigrations(currentVersion = 1, steps = mapOf(0 to renames)))
        val result = migrating.decode(fixture("old-v0.json"))
        assertThat(result).isInstanceOf(ProjectDecodeResult.Ok::class.java)
        result as ProjectDecodeResult.Ok
        assertThat(result.fromVersion).isEqualTo(0)
        assertThat(
            result.project.main.clips
                .single()
                .durationMs,
        ).isEqualTo(2000)
        // Saving writes the current version.
        assertThat(migrating.encode(result.project)).contains("\"schemaVersion\": 1")
        // Without the step, the old file is refused rather than misread.
        assertThat(failed(fixture("old-v0.json"))).isEqualTo(ProjectDecodeResult.Reason.UNSUPPORTED_VERSION)
        // A damaged old file makes the step throw: that is a refusal, not a crash.
        assertThat(failed("{\"schemaVersion\": 0, \"id\": \"x\", \"stacking\": []}", migrating))
            .isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
    }

    @Test
    fun `a chain of steps runs in order`() {
        val calls = mutableListOf<Int>()
        val m =
            ProjectMigrations(
                currentVersion = 3,
                steps =
                    (0..2).associateWith { v ->
                        { o: JsonObject ->
                            calls += v
                            o
                        }
                    },
            )
        m.upgrade(JsonObject(emptyMap()), 0)
        assertThat(calls).containsExactly(0, 1, 2).inOrder()
        assertThrows(IllegalArgumentException::class.java) { m.upgrade(JsonObject(emptyMap()), 4) }
        assertThrows(IllegalArgumentException::class.java) { ProjectMigrations(currentVersion = 3, steps = mapOf(0 to { it })) }
        assertThat(ProjectMigrations().oldestVersion).isEqualTo(1)
    }

    @Test
    fun `stale derived values are worked out again on load, and flagged`() {
        // A frame whose span an older version worked out differently.
        val rich = fixture("rich-v1.json")
        val from = "\"startMs\": 6500,\n                    \"durationMs\": 27933"
        val to = "\"startMs\": 0,\n                    \"durationMs\": 27933"
        val stale = rich.replace(from, to)
        assertThat(stale).isNotEqualTo(rich)
        val result = ok(stale)
        assertThat(result.repaired).isTrue()
        assertThat(result.project).isEqualTo(Fixtures.richProjectV1())
        // The file as stored is repaired too, but only for its spoken ending (cm-ending-audio).
        assertThat(ok(rich).project).isEqualTo(Fixtures.richProjectV1())
        // The same at the current schema, where nothing else needs repairing: only a stale span is flagged.
        val current = fixture("rich-v16.json")
        val staleNow =
            current.replace(
                "\"startMs\": 6500,\n                    \"durationMs\": 21933",
                "\"startMs\": 0,\n                    \"durationMs\": 21933",
            )
        assertThat(staleNow).isNotEqualTo(current)
        assertThat(ok(staleNow).repaired).isTrue()
        assertThat(ok(staleNow).project).isEqualTo(Fixtures.richProject())
        assertThat(ok(current).repaired).isFalse()
    }

    @Test
    fun `an older rich project reads as the golden file of its migration, byte for byte`() {
        // cm-ending-audio: its spoken ending's held frame leaves MAIN; cm-frame-item-controls: its frame music row
        // moves onto the frame. Pinned here so a later change to the migration shows; regenerate only for an
        // intended change.
        val golden = fixture("rich-v9-read-v16.json")
        for (v in listOf(2, 3, 5, 6, 7, 8, 9)) {
            assertWithMessage("rich-v$v").that(codec.encode(ok(fixture("rich-v$v.json")).project)).isEqualTo(golden)
        }
        assertThat(golden).isEqualTo(codec.encode(Fixtures.richProject(legacy = true)))
    }

    @Test
    fun `loading never moves, adds or drops the user's items`() {
        val blank = fixture("blank-v1.json")
        // A caption stored on MAIN is refused, not quietly dropped.
        val caption = "{\"type\": \"text\", \"id\": \"t9\", \"startMs\": 0, \"durationMs\": 1000, \"text\": \"x\"}"
        val onMain =
            blank.replace(
                "\"type\": \"main\",\n            \"clips\": []",
                "\"type\": \"main\",\n            \"clips\": [$caption]",
            )
        assertThat(onMain).isNotEqualTo(blank)
        assertThat(failed(onMain)).isEqualTo(ProjectDecodeResult.Reason.INVALID)
        // A stale frame that would now cover the user's overlay is refused rather than moving the overlay.
        val p = Fixtures.presetProject().addToMain(listOf(Fixtures.photo("a", 6000)))
        val frameRow = p.byRole(PresetRole.FRAME)
        val user = Fixtures.overlay("user", 7000, 1000)
        val stale =
            p.copy(
                tracks =
                    p.tracks.map {
                        if (it.id ==
                            frameRow.id
                        ) {
                            it.copy(clips = listOf(user) + it.clips.map { c -> c.withStartMs(9000) })
                        } else {
                            it
                        }
                    },
            )
        assertThat(failed(codec.encode(stale))).isEqualTo(ProjectDecodeResult.Reason.INVALID)
    }

    @Test(timeout = 20_000)
    fun `repairing a hostile file stays cheap`() {
        // Thousands of overlapping overlays next to an anchored frame: refused quickly.
        val p = Fixtures.presetProject().addToMain(listOf(Fixtures.photo("a", 6000)))
        val frameRow = p.byRole(PresetRole.FRAME)
        val crowd = (1..3000).map { Fixtures.overlay("o$it", 6500, 1000) }
        val hostile =
            p.copy(
                tracks =
                    p.tracks.map {
                        if (it.id ==
                            frameRow.id
                        ) {
                            it.copy(clips = it.clips.map { c -> c.withStartMs(0) } + crowd)
                        } else {
                            it
                        }
                    },
            )
        val text = codec.encode(hostile)
        assertThat(text.length).isLessThan(ProjectCodec.MAX_CHARS)
        assertThat(failed(text)).isEqualTo(ProjectDecodeResult.Reason.INVALID)
        // And thousands of anchored clips are worked out in one pass.
        val many = (1..3000).map { (frameRow.clips.single() as OverlayClip).copy(id = ClipId("f$it"), startMs = it.toLong()) }
        val anchored = p.copy(tracks = p.tracks.map { if (it.id == frameRow.id) it.copy(clips = many) else it })
        assertThat(failed(codec.encode(anchored))).isEqualTo(ProjectDecodeResult.Reason.INVALID)
    }

    @Test
    fun `a project from a newer app is refused`() {
        val newer = fixture("blank-v16.json").replace("\"schemaVersion\": 16", "\"schemaVersion\": 17")
        assertThat(failed(newer)).isEqualTo(ProjectDecodeResult.Reason.NEWER_VERSION)
    }

    @Test
    fun `malformed, oversized and invalid projects are refused with a reason`() {
        val blank = fixture("blank-v1.json")
        assertThat(failed("not json")).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        assertThat(failed("[1, 2]")).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        assertThat(failed("{}")).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        assertThat(failed("{\"schemaVersion\": \"1\"}")).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        assertThat(failed("{\"schemaVersion\": 1}")).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        assertThat(failed(" ".repeat(ProjectCodec.MAX_CHARS + 1))).isEqualTo(ProjectDecodeResult.Reason.TOO_LARGE)
        // Unknown clip type.
        assertThat(failed(fixture("minimal-v1.json").replace("\"type\": \"photo\"", "\"type\": \"hologram\"")))
            .isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        // Well-formed but breaking an invariant: the stacking order lost a row.
        assertThat(failed(blank.replace("        \"b1\",\n", ""))).isEqualTo(ProjectDecodeResult.Reason.INVALID)
        // Deeply nested input does not overflow the stack.
        val deep = "{\"schemaVersion\": 1, \"x\": " + "[".repeat(100_000) + "]".repeat(100_000) + "}"
        assertThat(failed(deep)).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
    }

    @Test
    fun `media references that could reach outside the project are refused`() {
        val minimal = fixture("minimal-v1.json")
        val badPaths =
            listOf("../secret.mp4", "/data/data/x.db", "a/../../b.mp4", ".hidden", "a//b.mp4", "a\\\\b.mp4", "", "a/b/c/d/e.mp4", "a b.mp4")
        for (bad in badPaths) {
            val text = minimal.replace("\"relPath\": \"v.mp4\"", "\"relPath\": \"$bad\"")
            assertThat(failed(text)).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        }
        val badUris =
            listOf(
                "file:///sdcard/DCIM/x.jpg",
                "content:///no-authority",
                "content://",
                "http://example.com/x.jpg",
                "content://media/x y",
                "content://media/" + "x".repeat(3000),
            )
        for (bad in badUris) {
            val text = minimal.replace("content://media/external/images/media/1", bad)
            assertThat(failed(text)).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        }
        // Ids are short tokens.
        assertThat(failed(minimal.replace("\"id\": \"p\"", "\"id\": \"../p\""))).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        assertThat(
            failed(minimal.replace("\"id\": \"min\"", "\"id\": \"${"x".repeat(65)}\"")),
        ).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
        // An out-of-range value the model can't work out again: invalid.
        val blank = fixture("blank-v1.json")
        assertThat(failed(blank.replace("\"attackMs\": 300", "\"attackMs\": -5"))).isEqualTo(ProjectDecodeResult.Reason.INVALID)
        // Bad colour.
        assertThat(failed(fixture("rich-v1.json").replace("\"#202040\"", "\"blue\""))).isEqualTo(ProjectDecodeResult.Reason.MALFORMED)
    }

    @Test
    fun `media reference checks`() {
        assertThat(MediaRef.isSafeRelativePath("projects_1/media/x-1.mp4")).isTrue()
        assertThat(MediaRef.isSafeRelativePath("x".repeat(256))).isFalse()
        assertThat(MediaRef.isSafeContentUri("content://media/picker/0/com.android.providers.media.photopicker/media/1000")).isTrue()
        assertThrows(IllegalArgumentException::class.java) { MediaRef.Copied("../x") }
        assertThrows(IllegalArgumentException::class.java) { MediaRef.Store("file:///x") }
        assertThrows(IllegalArgumentException::class.java) { PresetId("Event") }
        assertThrows(IllegalArgumentException::class.java) { ClipId("") }
        assertThrows(IllegalArgumentException::class.java) { TrackId("a b") }
        assertThrows(IllegalArgumentException::class.java) { ProjectId("x\n") }
    }

    @Test
    fun `the nesting guard ignores brackets inside strings`() {
        assertThat(JsonGuard.nestsDeeperThan("{\"a\": \"" + "[".repeat(500) + "\\\"\"}")).isFalse()
        assertThat(JsonGuard.nestsDeeperThan("[[[]]]", max = 2)).isTrue()
        assertThat(JsonGuard.nestsDeeperThan("[[[]]]", max = 3)).isFalse()
    }

    @Test
    fun `colours read and write as hex`() {
        assertThat(ArgbColor.parse("#00d922")!!.toString()).isEqualTo("#00D922")
        assertThat(ArgbColor.parse("#99000000")!!.toString()).isEqualTo("#99000000")
        assertThat(ArgbColor.parse("#99000000")!!.alpha).isEqualTo(0x99)
        assertThat(ArgbColor.parse("#000000")).isEqualTo(ArgbColor.BLACK)
        assertThat(ArgbColor.parse("00D922")).isNull()
        assertThat(ArgbColor.parse("#00D92")).isNull()
        assertThat(ArgbColor.parse("#GG0000")).isNull()
        assertThrows(IllegalArgumentException::class.java) { ArgbColor(-1) }
    }
}
