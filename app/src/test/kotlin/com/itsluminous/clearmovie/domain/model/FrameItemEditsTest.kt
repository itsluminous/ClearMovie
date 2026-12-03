package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * A frame's video controls (cm-frame-item-controls): Trim, Split, Rotate, Speed, Loop, Replace, Duplicate and
 * Delete, on the preset's frame and on one the user added, each one undo step, keeping the video valid.
 */
class FrameItemEditsTest {
    private val ids = SequentialIds("fi")

    /** The preset project (intro 6.5 s, a 304 s frame file) with 12 s of photos: the frame covers 6.5..18.5 s. */
    private val preset =
        Fixtures
            .presetProject()
            .addToMain(listOf(Fixtures.photo("a", 6000), Fixtures.photo("b", 6000)), ids = ids)
            .assertValid()

    private val Project.frame: OverlayClip get() = byRole(PresetRole.FRAME).clips.first() as OverlayClip

    private val Project.frames: List<OverlayClip> get() = byRole(PresetRole.FRAME).clips.map { it as OverlayClip }

    /** A blank project of two 5 s photos and a user's frame at 1..9 s, from a 4 s file, repeating. */
    private val user =
        Fixtures
            .blankWith(Fixtures.photo("p1", 5000), Fixtures.photo("p2", 5000), ids = ids)
            .addTimedClip(OverlayClip(ClipId("fr"), Fixtures.media("fr"), 1000, 8000, sourceDurationMs = 4000), ids = ids)
            .assertValid()

    private val fr = ClipId("fr")

    private fun Project.fr(): OverlayClip = requireClip(fr) as OverlayClip

    @Test
    fun `trim picks the part a repeating frame plays, and it keeps following the video`() {
        val trimmed = preset.trimFrame(preset.frame.id, 1000, 3000).assertValid()
        val f = trimmed.frame
        assertThat(f.trimStartMs to f.trimEndMs).isEqualTo(1000L to 3000L)
        assertThat(f.passMs).isEqualTo(2000)
        assertThat(f.startMs to f.endMs).isEqualTo(preset.frame.startMs to preset.frame.endMs)
        assertThat(f.anchor).isNotNull()
        // The video gets longer: the trimmed frame still covers it.
        val longer = trimmed.addToMain(listOf(Fixtures.photo("c", 4000)), ids = ids).assertValid()
        assertThat(longer.frame.endMs).isEqualTo(longer.totalDurationMs())
        assertThrows(IllegalArgumentException::class.java) { preset.trimFrame(preset.frame.id, 0, 50) }
        assertThrows(IllegalArgumentException::class.java) { preset.trimFrame(preset.frame.id, -1, 1000) }
    }

    @Test
    fun `played once, a frame is as long as its part at its speed, up to the next item`() {
        val once = user.setFrameLoop(fr, false).assertValid()
        assertThat(once.fr().repeat).isFalse()
        assertThat(once.fr().durationMs).isEqualTo(4000)
        assertThat(once.trimFrame(fr, 0, 3000).fr().durationMs).isEqualTo(3000)
        assertThat(
            once
                .setFrameSpeed(fr, Speed.X2)
                .assertValid()
                .fr()
                .durationMs,
        ).isEqualTo(2000)
        assertThat(
            once
                .setFrameSpeed(fr, Speed.X0_5)
                .assertValid()
                .fr()
                .durationMs,
        ).isEqualTo(8000)
        // Repeating, speed and trim leave its time as it is.
        assertThat(user.setFrameSpeed(fr, Speed.X2).fr().durationMs).isEqualTo(8000)
        assertThat(user.trimFrame(fr, 500, 1500).fr().durationMs).isEqualTo(8000)
        // Loop on again: a frame the user placed keeps its length; the preset's covers the video again.
        assertThat(once.setFrameLoop(fr, true).fr().durationMs).isEqualTo(4000)
        val presetOnce = preset.trimFrame(preset.frame.id, 0, 2000).setFrameLoop(preset.frame.id, false).assertValid()
        assertThat(presetOnce.frame.durationMs).isEqualTo(2000)
        assertThat(
            presetOnce
                .setFrameLoop(preset.frame.id, true)
                .assertValid()
                .frame.endMs,
        ).isEqualTo(preset.totalDurationMs())
        assertThat(user.setFrameLoop(fr, true)).isSameInstanceAs(user)
    }

    @Test
    fun `loop off carries on from where a split part shows, and on again repeats as before`() {
        val split = user.splitClip(fr, 3000, ClipId("fr2")).assertValid()
        val second = split.requireClip(ClipId("fr2")) as OverlayClip
        assertThat(second.phaseMs).isEqualTo(3000)
        val off = split.setFrameLoop(ClipId("fr2"), false).assertValid()
        val once = off.requireClip(ClipId("fr2")) as OverlayClip
        assertThat(once.trimStartMs to once.phaseMs).isEqualTo(0L to 3000L)
        assertThat(once.durationMs).isEqualTo(1000)
        // Loop on again repeats the whole part, from where it was.
        val again = off.setFrameLoop(ClipId("fr2"), true).assertValid().requireClip(ClipId("fr2")) as OverlayClip
        assertThat(again.copy(durationMs = second.durationMs)).isEqualTo(second)
    }

    @Test
    fun `a repeating frame splits anywhere, the second part carrying on in its part`() {
        val sped = user.trimFrame(fr, 500, 3500).setFrameSpeed(fr, Speed.X1_5).assertValid()
        val range = requireNotNull(sped.splitRange(fr))
        assertThat(range.first).isAtLeast(Limits.MIN_CLIP_MS)
        val split = sped.splitClip(fr, 2500, ClipId("fr2")).assertValid()
        val a = split.fr()
        val b = split.requireClip(ClipId("fr2")) as OverlayClip
        assertThat(a.endMs).isEqualTo(b.startMs)
        assertThat(a.durationMs + b.durationMs).isEqualTo(8000)
        // 2.5 s at 1.5x is 3.75 s of file: 0.75 s into the 3 s part, on its second pass.
        assertThat(b.phaseMs).isEqualTo(750)
        assertThat(b.trimStartMs to b.trimEndMs).isEqualTo(500L to 3500L)
        assertThat(b.speed).isEqualTo(Speed.X1_5)
        // One undo step.
        val editor = ProjectEditor(sped, ids)
        assertThat(editor.edit { splitClip(fr, 2500, ClipId("fr3")) }).isEqualTo(EditResult.Applied)
        editor.undo()
        assertThat(editor.project).isEqualTo(sped)
    }

    @Test
    fun `a frame played once splits its file at the cut, as a video does`() {
        val once = user.setFrameLoop(fr, false).assertValid()
        val split = once.splitClip(fr, 1500, ClipId("fr2")).assertValid()
        val a = split.fr()
        val b = split.requireClip(ClipId("fr2")) as OverlayClip
        assertThat(a.trimEndMs).isEqualTo(1500)
        assertThat(b.trimStartMs to b.startMs).isEqualTo(1500L to 2500L)
        assertThat(b.durationMs).isEqualTo(2500)
        assertThat(once.splitRange(fr)!!.last).isEqualTo(3900)
    }

    @Test
    fun `the preset's frame splits on its own row, the second part still running to the video's end`() {
        val f = preset.frame
        val split = preset.splitClip(f.id, 4000, ClipId("f2")).assertValid()
        val parts = split.frames
        assertThat(parts.map { it.id }).containsExactly(f.id, ClipId("f2")).inOrder()
        assertThat(parts[0].anchor).isNull()
        assertThat(parts[0].endMs).isEqualTo(f.startMs + 4000)
        // Its start held from the video's start, as a frame taking over the preset's is (addFrameFrom).
        assertThat(parts[1].anchor).isEqualTo((f.anchor as SpanAnchor.Frame).copy(startAfterIntro = false))
        assertThat(parts[1].detachedStartOffsetMs).isEqualTo(f.startMs + 4000)
        // More photos: the second part grows with the video, from where the cut was.
        val longer = split.addToMain(listOf(Fixtures.photo("c", 5000)), ids = ids).assertValid()
        assertThat(longer.frames[1].startMs to longer.frames[1].endMs).isEqualTo(f.startMs + 4000 to longer.totalDurationMs())
        // The intro skipped afterwards: both parts stay where they were, on the frame row, without overlapping.
        val noIntro = split.deleteClip(split.mainClips.first().id).assertValid()
        assertThat(noIntro.frames.map { it.id }).containsExactly(f.id, ClipId("f2")).inOrder()
        assertThat(noIntro.frames[0].startMs to noIntro.frames[0].endMs).isEqualTo(f.startMs to f.startMs + 4000)
        assertThat(noIntro.frames[1].startMs).isEqualTo(f.startMs + 4000)
        // Its sound's fades: the first part keeps the fade-in, the second the fade-out.
        val faded =
            preset
                .setAudioFades(f.id, 1000, 2000)
                .splitClip(f.id, 4000, ClipId("f2"))
                .assertValid()
                .frames
        assertThat(faded.map { it.fadeInMs to it.fadeOutMs }).containsExactly(1000L to 0L, 0L to 2000L).inOrder()
        // Never inside a fade.
        assertThat(preset.setAudioFades(f.id, 1000, 2000).splitRange(f.id)!!.first).isEqualTo(1000)
    }

    @Test
    fun `rotate turns a frame a quarter at a time`() {
        val turned = user.rotate(fr).assertValid()
        assertThat(turned.fr().rotation).isEqualTo(Rotation.R90)
        assertThat(
            turned
                .rotate(fr)
                .rotate(fr)
                .rotate(fr)
                .fr()
                .rotation,
        ).isEqualTo(Rotation.R0)
        assertThat(
            preset
                .rotate(preset.frame.id)
                .assertValid()
                .frame.rotation,
        ).isEqualTo(Rotation.R90)
        assertThrows(IllegalArgumentException::class.java) { preset.rotate(preset.closingMessage()!!.id) }
    }

    @Test
    fun `duplicate puts a copy right after a frame, and has no room after one that runs to the end`() {
        assertThat(preset.duplicateFrameRoom(preset.frame.id)).isNull()
        assertThrows(IllegalArgumentException::class.java) { preset.duplicateFrame(preset.frame.id, ClipId("copy")) }
        val short = user.setFrameLoop(fr, false).trimFrame(fr, 0, 2000).assertValid()
        val copied = short.duplicateFrame(fr, ClipId("copy")).assertValid()
        val copy = copied.requireClip(ClipId("copy")) as OverlayClip
        assertThat(copied.trackOf(ClipId("copy"))!!.id).isEqualTo(copied.trackOf(fr)!!.id)
        assertThat(copy.startMs to copy.durationMs).isEqualTo(3000L to 2000L)
        assertThat(copy.trimStartMs to copy.trimEndMs).isEqualTo(0L to 2000L)
        // The room after it is shorter than it: the copy fills the room.
        val tight = user.setFrameLoop(fr, false).assertValid()
        val fill = tight.duplicateFrame(fr, ClipId("copy")).assertValid().requireClip(ClipId("copy"))
        assertThat(fill.startMs to fill.endMs).isEqualTo(5000L to 9000L)
        // A later frame on the row: the copy goes between them, the row kept in time order.
        val two =
            short.addTimedClip(
                OverlayClip(ClipId("later"), Fixtures.media("fr"), 7000, 1500, sourceDurationMs = 4000, repeat = false),
                ids = ids,
            )
        val between = two.duplicateFrame(fr, ClipId("copy")).assertValid()
        assertThat(between.trackOf(fr)!!.clips.map { it.id }).containsExactly(fr, ClipId("copy"), ClipId("later")).inOrder()
        // The preset's frame trimmed at its end by its handle: a copy goes after it on its own row, following nothing.
        val f = preset.frame
        val ended = preset.resizeClip(f.id, ResizeEdge.END, f.endMs - 3000).assertValid()
        val presetCopy = ended.duplicateFrame(f.id, ClipId("copy")).assertValid()
        assertThat(presetCopy.byRole(PresetRole.FRAME).clips.map { it.id }).containsExactly(f.id, ClipId("copy")).inOrder()
        assertThat((presetCopy.requireClip(ClipId("copy")) as OverlayClip).anchor).isNull()
    }

    @Test
    fun `replace keeps a frame's settings, and its trim when the new file holds it`() {
        val set =
            user
                .trimFrame(fr, 500, 1500)
                .setFrameSpeed(fr, Speed.X2)
                .rotate(fr)
                .setVolume(fr, -3.0)
                .assertValid()
        val same = set.replaceFrame(fr, MediaRef.Copied("other.mp4"), 6000).assertValid().fr()
        assertThat(same.media).isEqualTo(MediaRef.Copied("other.mp4"))
        assertThat(same.trimStartMs to same.trimEndMs).isEqualTo(500L to 1500L)
        assertThat(same.speed).isEqualTo(Speed.X2)
        assertThat(same.rotation).isEqualTo(Rotation.R90)
        assertThat(same.volumeDb).isEqualTo(-3.0)
        assertThat(same.soundLufs).isNull()
        val shorter = set.replaceFrame(fr, MediaRef.Copied("short.mp4"), 1000).assertValid().fr()
        assertThat(shorter.trimStartMs to shorter.trimEndMs).isEqualTo(0L to 1000L)
        assertThat(shorter.speed).isEqualTo(Speed.X1)
        // The preset's frame takes the user's file and keeps following the video.
        val presetNew = preset.replaceFrame(preset.frame.id, MediaRef.Copied("mine.mp4"), 5000).assertValid().frame
        assertThat(presetNew.anchor).isNotNull()
        assertThat(presetNew.endMs).isEqualTo(preset.totalDurationMs())
        assertThrows(IllegalArgumentException::class.java) { user.replaceFrame(fr, MediaRef.Preset(PresetSlot.FRAME), 5000) }
        // Played once, it never grows past its old end.
        val once = user.setFrameLoop(fr, false).trimFrame(fr, 0, 2000)
        assertThat(once.replaceFrame(fr, MediaRef.Copied("long.mp4"), 9000).fr().durationMs).isEqualTo(2000)
    }

    @Test
    fun `deleting the preset frame's last part deletes its row too, and undo brings both back`() {
        val editor = ProjectEditor(preset, ids)
        assertThat(editor.edit { deleteClip(preset.frame.id) }).isEqualTo(EditResult.Applied)
        assertThat(editor.project.tracks.none { it.presetRole == PresetRole.FRAME }).isTrue()
        editor.undo()
        assertThat(editor.project).isEqualTo(preset)
        // A part of a split frame goes alone.
        val split = preset.splitClip(preset.frame.id, 4000, ClipId("f2"))
        assertThat(
            split
                .deleteClip(ClipId("f2"))
                .assertValid()
                .frames
                .map { it.id },
        ).containsExactly(preset.frame.id)
    }

    @Test
    fun `earlier and later move the preset's frame by hand, and it then keeps its times`() {
        val f = preset.frame
        assertThat(preset.nudgedStart(f.id, 500)).isNull()
        val earlier = preset.nudgeClip(f.id, -500).assertValid().frame
        assertThat(earlier.startMs).isEqualTo(f.startMs - 500)
        assertThat(earlier.anchor).isNull()
    }

    @Test
    fun `handles on a frame played once take file at that side, at its speed`() {
        val once =
            user
                .setFrameLoop(fr, false)
                .setFrameSpeed(fr, Speed.X2)
                .trimFrame(fr, 1000, 3000)
                .assertValid()
        assertThat(once.fr().durationMs).isEqualTo(1000)
        val back = once.resizeClip(fr, ResizeEdge.START, 500).assertValid().fr()
        assertThat(back.startMs to back.endMs).isEqualTo(500L to 2000L)
        assertThat(back.trimStartMs to back.trimEndMs).isEqualTo(0L to 3000L)
        val range = requireNotNull(once.resizeRange(fr))
        assertThat(range.endMax).isEqualTo(1000 + Speed.X2.timelineMs(4000 - 1000))
        // Shorter than its part (it was 3 s long when Loop went off): dragging its start keeps the file at its end.
        val short = user.resizeClip(fr, ResizeEdge.END, 4000).setFrameLoop(fr, false).assertValid()
        assertThat(short.fr().durationMs to short.fr().onceMs).isEqualTo(3000L to 4000L)
        val dragged = short.resizeClip(fr, ResizeEdge.START, 2000).assertValid().fr()
        assertThat(dragged.startMs to dragged.endMs).isEqualTo(2000L to 4000L)
        // It shows 1..3 s of its file, and keeps the rest of its trimmed part (to 4 s) for Loop or a later drag.
        assertThat(dragged.trimStartMs + dragged.phaseMs to dragged.trimEndMs).isEqualTo(1000L to 4000L)
        assertThat(dragged.trimStartMs + dragged.phaseMs + dragged.speed.sourceMs(dragged.durationMs)).isEqualTo(3000)
    }

    @Test
    fun `played once, a frame never runs past the end of the video, and a repeat never needs too many copies`() {
        val once = user.setFrameLoop(fr, false).assertValid()
        // At a quarter speed its 4 s part is 16 s, but the video ends at 10 s.
        val slow = once.setFrameSpeed(fr, Speed.X0_25).assertValid().fr()
        assertThat(slow.endMs).isEqualTo(10_000)
        // A 100 ms part at 4x is a 25 ms pass: over 8 s that would be 320 copies, allowed; over a long video, refused.
        assertThat(
            user
                .trimFrame(fr, 0, 100)
                .setFrameSpeed(fr, Speed.X4)
                .assertValid()
                .fr()
                .passMs,
        ).isEqualTo(25)
        val long =
            Fixtures
                .blankWith(Fixtures.photo("long", 60_000), ids = ids)
                .addTimedClip(OverlayClip(fr, Fixtures.media("fr"), 0, 60_000, sourceDurationMs = 4000), ids = ids)
        assertThrows(IllegalArgumentException::class.java) { long.trimFrame(fr, 0, 100).setFrameSpeed(fr, Speed.X4) }
        // Edits that grow a repeat later are refused by the editor: Loop on, and photos added under it.
        val preset = Fixtures.presetProject().addToMain(listOf(Fixtures.photo("a", 30_000)), ids = ids).assertValid()
        val f =
            preset
                .byRole(PresetRole.FRAME)
                .clips
                .single()
                .id
        val tiny =
            preset
                .setFrameLoop(f, false)
                .trimFrame(f, 0, 100)
                .setFrameSpeed(f, Speed.X4)
                .assertValid()
        assertThat(tiny.framesOverCopyLimit()).isFalse()
        val editor = ProjectEditor(tiny.setFrameLoop(f, true).also { assertThat(it.framesOverCopyLimit()).isFalse() }, ids)
        assertThat(editor.edit { addToMain(listOf(Fixtures.photo("b", 30_000)), ids = it) }).isInstanceOf(EditResult.Refused::class.java)
        assertThat(tiny.addToMain(listOf(Fixtures.photo("c", 40_000)), ids = ids).setFrameLoop(f, true).framesOverCopyLimit()).isTrue()
        // A project already over it still opens and takes edits that don't grow that row, but not ones that do.
        val over = tiny.addToMain(listOf(Fixtures.photo("c", 40_000)), ids = ids).setFrameLoop(f, true)
        val overEditor = ProjectEditor(over, ids)
        assertThat(overEditor.edit { rename("Party") }).isEqualTo(EditResult.Applied)
        assertThat(overEditor.edit { addToMain(listOf(Fixtures.photo("d", 5_000)), ids = it) }).isInstanceOf(EditResult.Refused::class.java)
        assertThat(overEditor.edit { setFrameLoop(f, false) }).isEqualTo(EditResult.Applied)
    }

    @Test
    fun `played once at the end of the video, a slower frame stays inside it`() {
        // 1..5 s, moved to 6..10 s: at half speed its 4 s part would be 8 s; it stops at the video's end.
        val late = user.setFrameLoop(fr, false).nudgeClip(fr, 5000).assertValid()
        assertThat(late.fr().startMs to late.fr().endMs).isEqualTo(6000L to 10_000L)
        assertThat(
            late
                .setFrameSpeed(fr, Speed.X0_5)
                .assertValid()
                .fr()
                .endMs,
        ).isEqualTo(10_000)
    }
}
