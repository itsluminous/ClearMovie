package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import org.junit.Test

/**
 * A new picture-in-picture row starts on top of every picture row: the photos and videos, the frames and the other
 * small pictures, and under the caption rows above all of them (cm-pip-row-on-top).
 */
class PipRowOnTopTest {
    private val ids = SequentialIds("o")
    private val pip = TrackId("pip")
    private val pip2 = TrackId("pip2")

    private fun preset(): Project = Fixtures.presetProject(ids)

    private fun Project.text(): TrackId = tracks.first { it.type == TrackType.TEXT }.id

    private fun Project.frame(): TrackId = byRole(PresetRole.FRAME).id

    @Test
    fun `in an empty video it goes over the photos and videos and under the words`() {
        val blank = ProjectFactory.blank(Fixtures.PROJECT_ID, ids)
        val p = blank.addRow(TrackType.VISUAL, id = pip).assertValid()
        assertThat(p.stacking).containsExactly(p.main.id, pip, blank.text()).inOrder()
        // With no caption row at all, it is the top layer.
        val noText = blank.removeRow(blank.text()).addRow(TrackType.VISUAL, id = pip).assertValid()
        assertThat(noText.stacking).containsExactly(noText.main.id, pip).inOrder()
    }

    @Test
    fun `it goes over the frame and over every other picture-in-picture row`() {
        val p = preset().addRow(TrackType.VISUAL, id = pip).addRow(TrackType.VISUAL, id = pip2).assertValid()
        assertThat(p.stacking).containsExactly(p.main.id, p.frame(), pip, pip2, p.text()).inOrder()
        // Its items are drawn after the frame's in the video, so on top of it.
        val withItem = p.addToTrack(pip2, Fixtures.photo("pp", 2000, PipPlacement.DEFAULT), 7000, ids).assertValid()
        val topPicture = withItem.stackingTopFirst.first { withItem.requireTrack(it).type != TrackType.TEXT }
        assertThat(topPicture).isEqualTo(pip2)
    }

    @Test
    fun `it goes over a frame that is switched off too, so it stays on top when the frame comes back`() {
        val off = preset().let { it.setTrackEnabled(it.frame(), false) }
        val p = off.addRow(TrackType.VISUAL, id = pip).assertValid()
        assertThat(p.stackIndex(pip)).isEqualTo(p.stackIndex(p.frame()) + 1)
    }

    @Test
    fun `after a reorder it goes over the highest picture, and words above all pictures stay above it`() {
        // Words sent under the frame are no longer above every picture: the new row is the top layer.
        val wordsUnder = preset().let { it.sendBackward(it.text()) }
        val a = wordsUnder.addRow(TrackType.VISUAL, id = pip).assertValid()
        assertThat(a.stacking).containsExactly(a.main.id, a.text(), a.frame(), pip).inOrder()

        // A picture-in-picture row shown over the words: the new one goes over that row.
        val shownOnTop = preset().addRow(TrackType.VISUAL, id = pip).bringToTop(pip)
        val b = shownOnTop.addRow(TrackType.VISUAL, id = pip2).assertValid()
        assertThat(b.stacking).containsExactly(b.main.id, b.frame(), b.text(), pip, pip2).inOrder()

        // The frame shown at the bottom: the new row still goes over the photos and videos, under the words.
        val frameDown = preset().let { it.sendToBottom(it.frame()) }
        val c = frameDown.addRow(TrackType.VISUAL, id = pip).assertValid()
        assertThat(c.stacking).containsExactly(c.frame(), c.main.id, pip, c.text()).inOrder()

        // Words between pictures stay where they are; only the words above every picture stay above the new row.
        val base = preset()
        val t1 = base.text()
        val t2 = TrackId("t2")
        val sandwich = base.addRow(TrackType.TEXT, id = t2).sendBackward(t1)
        assertThat(sandwich.stacking).containsExactly(sandwich.main.id, t1, sandwich.frame(), t2).inOrder()
        val d = sandwich.addRow(TrackType.VISUAL, id = pip).assertValid()
        assertThat(d.stacking).containsExactly(d.main.id, t1, d.frame(), pip, t2).inOrder()
    }

    @Test
    fun `a Two pictures row still goes just above the photos and videos, under the frame`() {
        val side = TrackId("side")
        val p = preset().addRow(TrackType.VISUAL, id = pip).addSideBySideRow(side).assertValid()
        assertThat(p.stacking).containsExactly(p.main.id, side, p.frame(), pip, p.text()).inOrder()
        // A picture-in-picture row added after it goes over it.
        val q = preset().addSideBySideRow(side).addRow(TrackType.VISUAL, id = pip).assertValid()
        assertThat(q.stacking).containsExactly(q.main.id, side, q.frame(), pip, q.text()).inOrder()
    }

    @Test
    fun `a row made for an item that has no room goes on top too`() {
        val p =
            preset()
                .addRow(TrackType.VISUAL, id = pip)
                .addToTrack(pip, Fixtures.photo("a", 3000, PipPlacement.DEFAULT), 0, ids)
                .let { it.sendBackward(pip) }
        assertThat(p.stackIndex(pip)).isLessThan(p.stackIndex(p.frame()))
        // A second item at the same time has no room on that row: a new row is made, on top of the pictures.
        val q = p.addTimedClip(Fixtures.photo("b", 3000, PipPlacement.DEFAULT).withStartMs(1000), ids = ids).assertValid()
        val made = q.trackOf(ClipId("b"))!!.id
        assertThat(made).isNotEqualTo(pip)
        assertThat(q.stacking).containsExactly(q.main.id, pip, q.frame(), made, q.text()).inOrder()
        // Moved to a new row by hand, the item's new row goes on top as well; the old order is kept otherwise.
        val r = q.moveClipToNewRow(ClipId("a"), ids).assertValid()
        val moved = r.trackOf(ClipId("a"))!!.id
        assertThat(r.stacking).containsExactly(r.main.id, r.frame(), made, moved, r.text()).inOrder()
    }

    @Test
    fun `send backward and bring forward still move a new row, and undo puts the order back exactly`() {
        val editor = ProjectEditor(preset(), ids)
        val before = editor.project
        assertThat(editor.edit { addRow(TrackType.VISUAL, id = pip) }).isEqualTo(EditResult.Applied)
        val added = editor.project
        assertThat(added.stacking).containsExactly(added.main.id, added.frame(), pip, added.text()).inOrder()

        assertThat(editor.edit { sendBackward(pip) }).isEqualTo(EditResult.Applied)
        assertThat(editor.project.stacking).containsExactly(added.main.id, pip, added.frame(), added.text()).inOrder()
        assertThat(editor.edit { bringForward(pip) }).isEqualTo(EditResult.Applied)
        assertThat(editor.project.stacking).isEqualTo(added.stacking)
        assertThat(editor.edit { bringToTop(pip) }).isEqualTo(EditResult.Applied)
        assertThat(editor.project.stacking.last()).isEqualTo(pip)
        assertThat(editor.edit { sendToBottom(pip) }).isEqualTo(EditResult.Applied)
        assertThat(editor.project.stacking.first()).isEqualTo(pip)

        // Each move is one undo step; undoing the add takes the row away and leaves the order as it was.
        repeat(4) { assertThat(editor.undo()).isTrue() }
        assertThat(editor.project).isEqualTo(added)
        assertThat(editor.undo()).isTrue()
        assertThat(editor.project).isEqualTo(before)
        assertThat(editor.redo()).isTrue()
        assertThat(editor.project).isEqualTo(added)
    }

    /** A guard, not a test of the rule: opening a video never runs it, and must keep it that way. */
    @Test
    fun `a saved video opens with its own order, its picture-in-picture row still under the photos and videos`() {
        val text = requireNotNull(javaClass.getResource("/fixtures/project/rich-v16.json")).readText()
        val opened = (ProjectCodec().decode(text) as ProjectDecodeResult.Ok).project
        assertThat(opened.stacking.map { it.value }).containsExactly("pip", "g3", "g5", "overlay", "g2").inOrder()
        assertThat(ProjectCodec().encode(opened)).isEqualTo(text)
    }

    @Test
    fun `a video made from a preset has no picture-in-picture row, and its own order`() {
        val p = preset()
        assertThat(p.tracks.none { it.type == TrackType.VISUAL }).isTrue()
        assertThat(p.stacking).containsExactly(p.main.id, p.frame(), p.text()).inOrder()
    }
}
