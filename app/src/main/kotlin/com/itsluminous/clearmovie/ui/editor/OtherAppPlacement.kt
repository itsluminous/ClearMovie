package com.itsluminous.clearmovie.ui.editor

import com.itsluminous.clearmovie.data.record.OtherAppClip
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.IdSource
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.record.OtherAppTake
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What the editor says about a clip recorded from another app (cm-record-other-app). */
enum class OtherAppNote {
    /** It heard nothing: the sound playing may not be recorded (the Gemini app's own speech). */
    SILENT,

    /** Android did not start the capture, or the file could not be written. */
    FAILED,

    /** Stopped straight away. */
    TOO_SHORT,

    /** No video left where it would go. */
    NO_ROOM,

    /** Longer than the video left: only part plays (the note carries how much). */
    CUT,
}

/**
 * Puts the clips of a Record from another app session on this editor's
 * video (cm-record-other-app), each as it is stopped and as one undo step:
 * the first at the playhead the session started from, on the voice row whose
 * "+" started it when that row is free, else on a free voice row or a new
 * one, and each next one where the one before ended ([OtherAppTake.nextStart]).
 * A clip is cut where the video ends, as a voice recording is; its file keeps
 * the whole of it, so Trim brings the rest back once the video is longer.
 * A clip's file that does not go on the timeline is removed with the
 * video's other unused recordings ([com.itsluminous.clearmovie.data.record.VoiceRecordings.sweepUnused])
 * when the editor leaves or opens the video. Main thread.
 */
internal class OtherAppPlacement(
    private val scope: CoroutineScope,
    private val projectId: ProjectId,
    clips: Flow<OtherAppClip>,
    /** The video's length now, or null before it is known. */
    private val videoEndMs: () -> Long?,
    /** Puts [clip] on the timeline, on [row] if free; one change. False when refused. */
    private val place: (AudioClip, TrackId?) -> Boolean,
    private val onPlaced: (ClipId) -> Unit,
    private val onNote: (OtherAppNote, Long) -> Unit,
    /** Each clip taken, placed or not ([com.itsluminous.clearmovie.data.record.OtherAppRecorder.placed]). */
    private val handled: () -> Unit = {},
    private val ids: IdSource = RandomIds,
) {
    /** Where the next clip of the session goes; reset when a new session is asked for. */
    private var cursorMs: Long? = null
    private var session: OtherAppTarget? = null

    init {
        scope.launch {
            clips.collect {
                try {
                    handle(it)
                } finally {
                    handled()
                }
            }
        }
    }

    /** A new session for this video starts at [target]. */
    fun started(target: OtherAppTarget) {
        session = target
        cursorMs = target.atMs
    }

    private fun handle(clip: OtherAppClip) {
        val target = clip.target
        if (target.projectId != projectId) {
            // Another video's clip (it cannot be on screen now): its file goes when that video is opened next.
            return
        }
        if (session != target) started(target)
        when (clip) {
            is OtherAppClip.Saved -> placeSaved(clip)
            is OtherAppClip.Silent -> onNote(OtherAppNote.SILENT, 0)
            is OtherAppClip.TooShort -> onNote(OtherAppNote.TOO_SHORT, 0)
            is OtherAppClip.Failed -> onNote(OtherAppNote.FAILED, 0)
        }
    }

    private fun placeSaved(clip: OtherAppClip.Saved) {
        val end = videoEndMs()
        val start = end?.let { OtherAppTake.nextStart(cursorMs ?: clip.target.atMs, clip.target.atMs, it) }
        val audio = if (end != null && start != null) recordingClip(ids.clipId(), clip.ref, start, clip.durationMs, end) else null
        if (audio == null) {
            onNote(if (end == null || start == null) OtherAppNote.NO_ROOM else OtherAppNote.TOO_SHORT, 0)
            return
        }
        // Refused: said already ("That can't be done").
        if (!place(audio, clip.target.row)) return
        cursorMs = audio.startMs + audio.durationMs
        onPlaced(audio.id)
        if (audio.durationMs + CUT_SLACK_MS < clip.durationMs) onNote(OtherAppNote.CUT, audio.durationMs)
    }

    private companion object {
        /** Shorter than the file by less than this is not worth a note (the encoder's last moment). */
        const val CUT_SLACK_MS = 250L
    }
}
