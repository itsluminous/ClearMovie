package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.abs

/** Two pictures side by side (cm-split-screen): the parts of the frame window, the line between them, and the start. */
class SideBySideTest {
    private val room = NormRect(0.1, 0.2, 0.8, 0.6)

    private fun close(
        a: Double,
        b: Double,
    ) = abs(a - b) < 1e-9

    private fun assertRect(
        actual: NormRect,
        x: Double,
        y: Double,
        w: Double,
        h: Double,
    ) {
        assertWithMessage("$actual vs ($x, $y, $w, $h)")
            .that(close(actual.x, x) && close(actual.y, y) && close(actual.w, w) && close(actual.h, h))
            .isTrue()
    }

    @Test
    fun `each side takes its share of the window, and the main row the rest, meeting at the line`() {
        val left = SideBySide(SplitSide.LEFT, 0.3)
        assertRect(left.ownRect(room), 0.1, 0.2, 0.24, 0.6)
        assertRect(left.otherRect(room), 0.34, 0.2, 0.56, 0.6)
        assertThat(close(left.lineAt(room), 0.34)).isTrue()

        val right = SideBySide(SplitSide.RIGHT, 0.3)
        assertRect(right.ownRect(room), 0.66, 0.2, 0.24, 0.6)
        assertRect(right.otherRect(room), 0.1, 0.2, 0.56, 0.6)
        assertThat(close(right.lineAt(room), 0.66)).isTrue()

        val top = SideBySide(SplitSide.TOP, 0.25)
        assertRect(top.ownRect(room), 0.1, 0.2, 0.8, 0.15)
        assertRect(top.otherRect(room), 0.1, 0.35, 0.8, 0.45)
        assertThat(close(top.lineAt(room), 0.35)).isTrue()

        val bottom = SideBySide(SplitSide.BOTTOM, 0.25)
        assertRect(bottom.ownRect(room), 0.1, 0.65, 0.8, 0.15)
        assertRect(bottom.otherRect(room), 0.1, 0.2, 0.8, 0.45)
        assertThat(close(bottom.lineAt(room), 0.65)).isTrue()

        // The two parts cover the window together, every side, every share in range.
        for (side in SplitSide.entries) {
            for (share in listOf(0.2, 0.37, 0.5, 0.8)) {
                val s = SideBySide(side, share)
                val a = s.ownRect(room)
                val b = s.otherRect(room)
                assertThat(close(a.w * a.h + b.w * b.h, room.w * room.h)).isTrue()
                assertThat(a.isValid && b.isValid).isTrue()
                assertThat(side.opposite.opposite).isEqualTo(side)
                assertThat(side.opposite.across).isEqualTo(side.across)
            }
        }
    }

    @Test
    fun `a line moved to a place gives the share there, kept in range and to a whole percent`() {
        for (side in SplitSide.entries) {
            val s = SideBySide(side, 0.5)
            for (share in listOf(0.2, 0.33, 0.61, 0.8)) {
                val there = SideBySide(side, share).lineAt(room)
                assertThat(s.withLineAt(room, there).share).isEqualTo(share)
            }
            // Past either end it stops at 20% or 80%.
            assertThat(s.withLineAt(room, -5.0).share).isAnyOf(SideBySide.MIN_SHARE, SideBySide.MAX_SHARE)
            assertThat(s.withLineAt(room, 5.0).share).isAnyOf(SideBySide.MIN_SHARE, SideBySide.MAX_SHARE)
            assertThat(s.withLineAt(room, Double.NaN)).isEqualTo(s)
            assertThat(s.withLineAt(room.copy(w = 0.0, h = 0.0), 0.5)).isEqualTo(s)
        }
        assertThat(SideBySide(SplitSide.LEFT).withLineAt(room, 0.0).share).isEqualTo(SideBySide.MIN_SHARE)
        assertThat(SideBySide(SplitSide.RIGHT).withLineAt(room, 0.0).share).isEqualTo(SideBySide.MAX_SHARE)
        assertThat(SideBySide.clampShare(0.456)).isEqualTo(0.46)
        assertThat(SideBySide.clampShare(0.01)).isEqualTo(0.2)
        assertThat(SideBySide.clampShare(0.99)).isEqualTo(0.8)
    }

    @Test
    fun `a share outside 20 to 80 percent is not valid`() {
        assertThat(SideBySide().isValid).isTrue()
        assertThat(SideBySide(share = 0.2).isValid).isTrue()
        assertThat(SideBySide(share = 0.8).isValid).isTrue()
        for (bad in listOf(0.19, 0.81, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThat(SideBySide(share = bad).isValid).isFalse()
        }
    }

    @Test
    fun `it starts at half each, on the right of a wide or square video and at the bottom of an upright one`() {
        assertThat(SideBySide.forShape(16.0 / 9)).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
        assertThat(SideBySide.forShape(1.0)).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
        assertThat(SideBySide.forShape(9.0 / 16)).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.5))
    }

    @Test
    fun `laid out the other way it keeps which comes first and its share, and swapped each part keeps its size`() {
        assertThat(SideBySide(SplitSide.LEFT, 0.3).laidOut(across = false)).isEqualTo(SideBySide(SplitSide.TOP, 0.3))
        assertThat(SideBySide(SplitSide.RIGHT, 0.3).laidOut(across = false)).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.3))
        assertThat(SideBySide(SplitSide.TOP, 0.3).laidOut(across = true)).isEqualTo(SideBySide(SplitSide.LEFT, 0.3))
        assertThat(SideBySide(SplitSide.BOTTOM, 0.3).laidOut(across = true)).isEqualTo(SideBySide(SplitSide.RIGHT, 0.3))
        assertThat(SideBySide(SplitSide.BOTTOM, 0.3).laidOut(across = false)).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.3))
        assertThat(SideBySide(SplitSide.RIGHT, 0.3).swapped()).isEqualTo(SideBySide(SplitSide.LEFT, 0.3))
        assertThat(SideBySide(SplitSide.TOP, 0.7).swapped()).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.7))
    }

    @Test
    fun `an item on a Side by side row shares the picture, one on a small picture row does not, and a move changes it`() {
        val ids = SequentialIds("r")
        val start =
            Fixtures
                .blankWith(
                    Fixtures.video("a", 8000),
                    ids = ids,
                ).addSideBySideRow(TrackId("side"))
                .addRow(TrackType.VISUAL, id = TrackId("pip"))
        val shared = start.addToTrack(TrackId("side"), Fixtures.photo("s", 2000, pip = PipPlacement(Corner.BOTTOM_LEFT, 0.4)), 1000, ids)
        assertThat(
            (shared.requireClip(ClipId("s")) as MediaClip).pip,
        ).isEqualTo(PipPlacement(Corner.BOTTOM_LEFT, 0.4, sideBySide = SideBySide(SplitSide.RIGHT)))
        val moved = shared.moveClip(ClipId("s"), 1000, TrackId("pip"))
        assertThat((moved.requireClip(ClipId("s")) as MediaClip).pip).isEqualTo(PipPlacement(Corner.BOTTOM_LEFT, 0.4))
        // An upright video's starts at the bottom; a full Side by side row overflows to another one, made if need be.
        val upright =
            start
                .setShape(
                    CanvasShape.PORTRAIT,
                ).addToTrack(TrackId("side"), Fixtures.photo("s", 2000, pip = PipPlacement.DEFAULT), 1000, ids)
        assertThat((upright.requireClip(ClipId("s")) as MediaClip).pip?.sideBySide).isEqualTo(SideBySide(SplitSide.BOTTOM))
        val busy =
            shared.addTimedClip(
                Fixtures.photo("t", 2000, pip = PipPlacement(sideBySide = SideBySide())).withStartMs(1500),
                ids = ids,
            )
        val t = busy.trackOf(ClipId("t"))!!
        assertThat(t.sharesPicture).isTrue()
        assertThat(t.id).isNotEqualTo(TrackId("side"))
        val smallOne = shared.addTimedClip(Fixtures.photo("u", 2000, pip = PipPlacement.DEFAULT).withStartMs(1500), ids = ids)
        assertThat(smallOne.trackOf(ClipId("u"))!!.id).isEqualTo(TrackId("pip"))
        // Only a photo-and-video row may share the picture.
        assertThat(
            start
                .copy(
                    tracks =
                        start.tracks.map {
                            if (it.type ==
                                TrackType.MAIN
                            ) {
                                it.copy(sideBySide = true)
                            } else {
                                it
                            }
                        },
                ).isValid,
        ).isFalse()
    }

    @Test
    fun `a shape change between wide and upright lays the two out again, each keeping its place and share`() {
        val ids = SequentialIds("h")
        val wide =
            Fixtures
                .blankWith(Fixtures.video("a", 8000), ids = ids)
                .addSideBySideRow(TrackId("side"))
                .addToTrack(TrackId("side"), Fixtures.photo("s", 2000, pip = PipPlacement.DEFAULT), 1000, ids)
                .let { it.setPip(ClipId("s"), PipPlacement(sideBySide = SideBySide(SplitSide.LEFT, 0.3))) }
        val upright = wide.setShape(CanvasShape.PORTRAIT)
        assertThat((upright.requireClip(ClipId("s")) as MediaClip).pip?.sideBySide).isEqualTo(SideBySide(SplitSide.TOP, 0.3))
        // Square is wide too: from upright it goes back side by side; from wide to square nothing changes.
        assertThat((upright.setShape(CanvasShape.SQUARE).requireClip(ClipId("s")) as MediaClip).pip?.sideBySide)
            .isEqualTo(SideBySide(SplitSide.LEFT, 0.3))
        assertThat(wide.setShape(CanvasShape.SQUARE).tracks).isEqualTo(wide.tracks)
    }

    @Test
    fun `a stored flag on a row that is not one of photos and videos is dropped, and too many items are refused`() {
        val start = Fixtures.blankWith(Fixtures.video("a", 8000))
        val flagged = start.copy(tracks = start.tracks.map { it.copy(sideBySide = true) })
        assertThat(flagged.isValid).isFalse()
        assertThat(flagged.normalized().tracks.none { it.sideBySide != null }).isTrue()
        assertThat(flagged.normalized().isValid).isTrue()
        val base = start.addSideBySideRow(TrackId("side"))
        val clips =
            (0 until Limits.MAX_SIDE_BY_SIDE + 1).map {
                Fixtures.photo("p$it", 100, pip = PipPlacement(sideBySide = SideBySide())).withStartMs(it * 100L)
            }
        val many = base.copy(tracks = base.tracks.map { if (it.id == TrackId("side")) it.copy(clips = clips) else it })
        assertThat(many.isValid).isFalse()
        val fewer = base.copy(tracks = base.tracks.map { if (it.id == TrackId("side")) it.copy(clips = clips.dropLast(1)) else it })
        assertThat(fewer.isValid).isTrue()
    }

    @Test
    fun `a main-row item shares the picture with the Side by side item over it, the one playing at the time first`() {
        val ids = SequentialIds("w")
        val project =
            Fixtures
                .blankWith(Fixtures.video("a", 8000), Fixtures.video("b", 4000), ids = ids)
                .addSideBySideRow(TrackId("side"))
                .addToTrack(TrackId("side"), Fixtures.photo("s1", 2000, pip = PipPlacement.DEFAULT), 1000, ids)
                .addToTrack(TrackId("side"), Fixtures.photo("s2", 2000, pip = PipPlacement.DEFAULT), 5000, ids)
                .addToTrack(TrackId("side"), Fixtures.photo("s3", 2000, pip = PipPlacement.DEFAULT), 7950, ids)
        assertThat(project.sideBySideWith(ClipId("a"), 0)?.id).isEqualTo(ClipId("s1"))
        assertThat(project.sideBySideWith(ClipId("a"), 5500)?.id).isEqualTo(ClipId("s2"))
        // s3 plays for 50 ms of a, under the least that counts, and over b.
        assertThat(project.sideBySideWith(ClipId("b"), 9000)?.id).isEqualTo(ClipId("s3"))
        assertThat(project.sideBySideWith(ClipId("nothing"), 0)).isNull()
        assertThat(project.setTrackEnabled(TrackId("side"), false).sideBySideWith(ClipId("a"), 1500)).isNull()
    }

    @Test
    fun `side by side, a picture in picture is drawn in its part, and its small place comes back after`() {
        val small = PipPlacement(Corner.BOTTOM_LEFT, 0.3, Spot(0.25, 0.6))
        val shared = small.copy(sideBySide = SideBySide(SplitSide.TOP, 0.4))
        // Its rectangle is its part of the window, whatever its small place.
        assertThat(shared.rectIn(room, 16.0 / 9)).isEqualTo(SideBySide(SplitSide.TOP, 0.4).ownRect(room))
        assertThat(shared.copy(sideBySide = null).rectIn(room, 16.0 / 9)).isEqualTo(small.rectIn(room, 16.0 / 9))
    }

    @Test
    fun `setPip refuses a share out of range, and validation a stored one`() {
        val project = Fixtures.richProject()
        val pip = checkNotNull((project.requireClip(ClipId("pip1")) as MediaClip).pip)
        assertThrows(IllegalArgumentException::class.java) {
            project.setPip(ClipId("pip1"), pip.copy(sideBySide = SideBySide(SplitSide.RIGHT, 0.9)))
        }
        val ok = project.setPip(ClipId("pip1"), pip.copy(sideBySide = SideBySide(SplitSide.RIGHT, 0.8)))
        assertThat(ok.isValid).isTrue()
        val stored =
            project.copy(
                tracks =
                    project.tracks.map { t ->
                        t.copy(
                            clips =
                                t.clips.map {
                                    if (it.id ==
                                        ClipId("pip1")
                                    ) {
                                        (it as MediaClip).withPip(pip.copy(sideBySide = SideBySide(share = 0.05)))
                                    } else {
                                        it
                                    }
                                },
                        )
                    },
            )
        assertThat(stored.isValid).isFalse()
    }
}
