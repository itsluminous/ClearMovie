package com.itsluminous.clearmovie.ui

import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetMedia
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.splitClip
import com.itsluminous.clearmovie.domain.model.splitRange
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.EditorActions
import com.itsluminous.clearmovie.ui.editor.timeline.InsertSide

/**
 * A long video for cm-handles-outside's screenshots and device test: 60
 * items of about 3 s on the photos and videos row (photos, and a video every
 * sixth item; item 45 a 1.2 s video), with no intro or ending, so its first
 * and last items sit at the row's ends; the preset frame with a 3 s piece cut
 * out of it at 2:00; a 3 s caption, music and voice item (the voice at 0:00,
 * first on its row). At Fit all on a phone each 3 s item is about 5 dp wide.
 */
object HandlesOutsideProject {
    val FIRST = ClipId("m0")
    val MIDDLE_PHOTO = ClipId("m30")
    val VIDEO = ClipId("m33")
    val SHORT_VIDEO = ClipId("m45")
    val LAST = ClipId("m59")
    val CAPTION = ClipId("cap")
    val MUSIC = ClipId("music")
    val VOICE = ClipId("voice")
    const val FRAME_PIECE_MS = 120_000L

    private fun media(n: String) = MediaRef.Store("content://media/external/images/media/$n")

    /** The thumbnail picture an item of the photos and videos row gets (its place in the row), or null. */
    fun pictureIndex(id: ClipId): Int? =
        id.value
            .removePrefix("m")
            .takeIf { id.value.startsWith("m") }
            ?.toIntOrNull()

    /** The video, with [count] items on the photos and videos row (400 make a 20-minute video: under 1 dp each at Fit all). */
    fun long(count: Int = 60): Project {
        val ids = SequentialIds("h")
        val items =
            (0 until count).map { i ->
                val id = ClipId("m$i")
                when {
                    i == 45 -> VideoClip(id, media("v$i"), sourceDurationMs = 1200)
                    i % 6 == 3 -> VideoClip(id, media("v$i"), sourceDurationMs = 3000)
                    else -> PhotoClip(id, media("p$i"), 3000)
                }
            }
        var p =
            ProjectFactory
                .fromPreset(ProjectId("long"), RenderHarness.preset, PresetMedia(frameMs = 20_000), ids)
                .addToMain(items, ids = ids)
                .addTimedClip(TextClip(CAPTION, 60_000, 3000, "Hello"), ids = ids)
                .addTimedClip(AudioClip(MUSIC, media("music"), 150_000, 3000, 3000), AudioRole.MUSIC, ids)
                .addTimedClip(AudioClip(VOICE, media("voice"), 0, 3000, 3000), AudioRole.VOICE, ids)
        // A 3 s piece of the frame at 2:00, cut out of the preset's frame with Split.
        val frame =
            p.tracks
                .single { it.presetRole == PresetRole.FRAME }
                .clips
                .single()
        p = p.splitClip(frame.id, FRAME_PIECE_MS - frame.startMs, ClipId("frame-piece"))
        val piece = p.requireClip(ClipId("frame-piece"))
        check(piece.startMs == FRAME_PIECE_MS) { "The frame piece starts at ${piece.startMs}" }
        check(3000L in requireNotNull(p.splitRange(piece.id))) { "The frame piece can't be cut 3 s in" }
        return p.splitClip(piece.id, 3000, ClipId("frame-rest"))
    }

    /** Actions that do nothing: the screenshots only look. */
    val noActions: EditorActions =
        object : EditorActions {
            override fun back() = Unit

            override fun export() = Unit

            override fun togglePlay() = Unit

            override fun fixPreset() = Unit

            override fun edit(change: Project.() -> Project): Boolean = false

            override fun undo() = Unit

            override fun redo() = Unit

            override fun seek(ms: Long) = Unit

            override fun pickForInsert(
                anchor: ClipId,
                side: InsertSide,
            ) = Unit

            override fun pickForReplace(clipId: ClipId) = Unit

            override fun pickToAdd() = Unit

            override fun insertCard(
                anchor: ClipId,
                side: InsertSide,
                text: String?,
                color: ArgbColor,
            ) = Unit

            override fun playPart(clipId: ClipId) = Unit

            override fun pickForRow(
                trackId: TrackId,
                atMs: Long,
            ) = Unit
        }
}
