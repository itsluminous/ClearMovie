package com.itsluminous.clearmovie.ui.editor

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.Clip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.EndingClip
import com.itsluminous.clearmovie.domain.model.EndingKind
import com.itsluminous.clearmovie.domain.model.IntroClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ResizeRange
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.Track
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.bringForward
import com.itsluminous.clearmovie.domain.model.bringToTop
import com.itsluminous.clearmovie.domain.model.canFollowItem
import com.itsluminous.clearmovie.domain.model.duplicateFrame
import com.itsluminous.clearmovie.domain.model.duplicateFrameRoom
import com.itsluminous.clearmovie.domain.model.followItem
import com.itsluminous.clearmovie.domain.model.isPinnedToEnd
import com.itsluminous.clearmovie.domain.model.moveRow
import com.itsluminous.clearmovie.domain.model.nudgeClip
import com.itsluminous.clearmovie.domain.model.nudgedStart
import com.itsluminous.clearmovie.domain.model.playedMedia
import com.itsluminous.clearmovie.domain.model.resizeRanges
import com.itsluminous.clearmovie.domain.model.rotate
import com.itsluminous.clearmovie.domain.model.sendBackward
import com.itsluminous.clearmovie.domain.model.sendToBottom
import com.itsluminous.clearmovie.domain.model.setFrameLoop
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.domain.model.setTrackEnabled
import com.itsluminous.clearmovie.domain.model.setTrackMuted
import com.itsluminous.clearmovie.domain.model.splitRange
import com.itsluminous.clearmovie.domain.waveform.SoundShape
import com.itsluminous.clearmovie.ui.editor.timeline.BarAction
import com.itsluminous.clearmovie.ui.editor.timeline.ClipActions
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.RowClip
import com.itsluminous.clearmovie.ui.editor.timeline.RowClipKind
import com.itsluminous.clearmovie.ui.editor.timeline.RowFacts
import com.itsluminous.clearmovie.ui.editor.timeline.RowOrder
import com.itsluminous.clearmovie.ui.editor.timeline.RowSound
import com.itsluminous.clearmovie.ui.editor.timeline.RowType
import com.itsluminous.clearmovie.ui.editor.timeline.SelectionKind
import com.itsluminous.clearmovie.ui.editor.timeline.StackPlace
import com.itsluminous.clearmovie.ui.editor.timeline.TimedFacts
import com.itsluminous.clearmovie.ui.editor.timeline.TimelineRow
import com.itsluminous.clearmovie.ui.editor.timeline.rowLook

// Rows and the items on rows other than MAIN, as the editor screen sees them (ROADMAP cm-tracks).

/** How far Earlier and Later move an item. */
const val NUDGE_MS = 500L

/** The kind of row [track] is, for its icon and name. */
fun rowTypeOf(track: Track): RowType =
    when (track.type) {
        TrackType.MAIN -> {
            RowType.MAIN
        }

        TrackType.TEXT -> {
            RowType.TEXT
        }

        TrackType.OVERLAY -> {
            RowType.FRAME
        }

        TrackType.VISUAL -> {
            RowType.PIP
        }

        TrackType.AUDIO -> {
            when (track.audioRole) {
                AudioRole.MUSIC -> RowType.MUSIC
                AudioRole.VOICE -> RowType.VOICE
                else -> RowType.SOUND
            }
        }
    }

/**
 * The rows the timeline shows, in screen order, each with its items, its number among rows of its kind, and its place
 * in the stack. A frame whose video has sound ([framesWithSound]) shows its waveform, as a sound item does.
 */
fun timelineRows(
    project: Project,
    framesWithSound: Set<MediaRef> = emptySet(),
): List<TimelineRow> {
    val types = project.tracks.map(::rowTypeOf)
    return project.tracks.mapIndexed { i, t ->
        val type = types[i]
        val number = if (types.count { it == type } > 1) types.take(i + 1).count { it == type } else null
        val stack = project.stackIndex(t.id).takeIf { it >= 0 }?.let { StackPlace(it, project.stacking.size) }
        TimelineRow(
            key = t.id.value,
            type = type,
            clips =
                if (t.type ==
                    TrackType.MAIN
                ) {
                    emptyList()
                } else {
                    project.resizeRanges(t).let { r -> t.clips.map { rowClip(it, r[it.id], framesWithSound) } }
                },
            enabled = t.enabled,
            muted = t.muted,
            number = number,
            stack = stack,
            fixed = t.presetRole != null,
            heard = t.playsSound,
        )
    }
}

private fun rowClip(
    c: Clip,
    resize: ResizeRange?,
    framesWithSound: Set<MediaRef>,
): RowClip =
    RowClip(
        c.id,
        c.startMs,
        c.endMs,
        when (c) {
            is TextClip -> RowClipKind.TEXT
            is VideoClip -> RowClipKind.VIDEO
            is OverlayClip -> RowClipKind.OVERLAY
            is AudioClip -> RowClipKind.SOUND
            else -> RowClipKind.PHOTO
        },
        (c as? TextClip)?.text,
        resize,
        // The closing message says it is the ending: it is not on the photos and videos row (cm-ending-audio).
        ending = c.isPinnedToEnd,
        // What it plays, for its waveform: the voice made for a voice item, else its own file (cm-audio-waveform); a
        // frame's own sound, in step with its picture (cm-frame-item-controls).
        sound =
            when (c) {
                is AudioClip -> {
                    RowSound(c.playedMedia, SoundShape(c.trimStartMs, c.trimEndMs, c.repeat, c.volumeDb, c.fadeInMs, c.fadeOutMs))
                }

                is OverlayClip -> {
                    RowSound(
                        c.media,
                        SoundShape(c.trimStartMs, c.trimEndMs, c.repeat, c.volumeDb, c.fadeInMs, c.fadeOutMs, c.speed, c.phaseMs),
                    ).takeIf { c.media in framesWithSound }
                }

                else -> {
                    null
                }
            },
    )

/** What the bar treats a clip on a row other than MAIN as. */
fun timedKind(
    project: Project,
    clip: Clip,
): SelectionKind =
    when (clip) {
        is TextClip -> SelectionKind.TEXT
        is PhotoClip -> SelectionKind.PIP_PHOTO
        is VideoClip -> SelectionKind.PIP_VIDEO
        is AudioClip -> if (clip.isPinnedToEnd) SelectionKind.ENDING else SelectionKind.SOUND
        is OverlayClip -> if (project.trackOf(clip.id)?.presetRole == PresetRole.FRAME) SelectionKind.FRAME else SelectionKind.OVERLAY
        else -> SelectionKind.NOTHING
    }

/**
 * The bar for an item on a row other than MAIN. [framesWithSound] are the frame videos that have their own sound.
 * A voice item offers Change voice only while Settings' Change voice is on ([changeVoice], cm-voice-toggle). An item
 * in [missing] (its file is gone) puts Replace first where it has one.
 */
fun timedBar(
    project: Project,
    clip: Clip,
    framesWithSound: Set<MediaRef> = emptySet(),
    changeVoice: Boolean = true,
    missing: Set<ClipId> = emptySet(),
): List<BarAction> {
    val track = requireNotNull(project.trackOf(clip.id))
    val facts =
        TimedFacts(
            canMoveEarlier = project.nudgedStart(clip.id, -NUDGE_MS) != null,
            canMoveLater = project.nudgedStart(clip.id, NUDGE_MS) != null,
            fixed = track.presetRole != null,
            isMusic = track.audioRole == AudioRole.MUSIC,
            lowerWhenTalking = track.lowerWhenTalking,
            frameOn = track.enabled,
            canFollow = project.canFollowItem(clip.id),
            hasSound = clip is OverlayClip && project.playsFrameSound(clip, framesWithSound),
            hasVideoSound = track.hasVideoSound(),
            isVoice = changeVoice && clip is AudioClip && track.audioRole == AudioRole.VOICE && track.presetRole == null,
            missing = clip.id in missing,
            split = splitOffer(project, clip, track),
            loop = (clip as? OverlayClip)?.repeat ?: true,
            canDuplicate = clip is OverlayClip && project.duplicateFrameRoom(clip.id) != null,
            sideBySide = (clip as? MediaClip)?.pip?.sideBySide != null,
        )
    return ClipActions.forTimed(timedKind(project, clip), facts)
}

/**
 * Split on a video or a sound off MAIN (cm-split-all-audio-video): null, not offered, on a preset's own item (its
 * frame music, its closing message, wherever that sits) and a sound that repeats; otherwise whether it can be cut.
 */
private fun splitOffer(
    project: Project,
    clip: Clip,
    track: Track,
): Boolean? {
    val offered =
        when (clip) {
            is VideoClip -> true

            is AudioClip -> !clip.repeat && clip.anchor == null

            // A frame always has its Split, the preset's too (cm-frame-item-controls), greyed where it can't be cut.
            is OverlayClip -> return project.splitRange(clip.id) != null

            else -> false
        }
    if (!offered || track.presetRole != null) return null
    return project.splitRange(clip.id) != null
}

/** The bar for a selected row. [framesWithSound] are the frame videos that have their own sound. */
fun rowBar(
    project: Project,
    track: Track,
    shown: List<String> = emptyList(),
    framesWithSound: Set<MediaRef> = emptySet(),
): List<BarAction> {
    val visible = shown.filter { k -> project.tracks.any { it.id.value == k } }
    val screen = visible.indexOf(track.id.value).takeIf { it >= 0 } ?: project.tracks.indexOfFirst { it.id == track.id }
    val last = if (track.id.value in visible) visible.lastIndex else project.tracks.lastIndex
    val stack = project.stackIndex(track.id)
    return ClipActions.forRow(
        RowFacts(
            isMain = track.type == TrackType.MAIN,
            isVisual = track.type.isVisual,
            isSound = track.type == TrackType.AUDIO,
            isMusic = track.audioRole == AudioRole.MUSIC,
            isPresetFrame = track.presetRole == PresetRole.FRAME,
            removable = track.isRemovable,
            canMoveUp = screen > 0,
            canMoveDown = screen in 0 until last,
            canGoForward = stack in 0 until project.stacking.lastIndex,
            canGoBackward = stack > 0,
            muted = track.muted,
            enabled = track.enabled,
            lowerWhenTalking = track.lowerWhenTalking,
            hasFrameSound = track.hasFrameSound(framesWithSound),
            // The preset frame row's Mute shows with its sound (an older project that keeps its frame music row shows
            // none there, so its sound can't play twice).
            isFrameRow = track.type == TrackType.OVERLAY && track.presetRole != PresetRole.FRAME,
            hasVideoSound = track.hasVideoSound(),
        ),
    )
}

/**
 * Whether [clip], a frame, plays its own sound (cm-frame-audio): its video
 * has a sound track ([framesWithSound]). The preset's frame does too since
 * cm-frame-item-controls, except in an older project that keeps its frame
 * music row (the frame row is muted there, and its Mute row says so).
 */
@Suppress("UnusedReceiverParameter")
fun Project.playsFrameSound(
    clip: OverlayClip,
    framesWithSound: Set<MediaRef>,
): Boolean = clip.media in framesWithSound

/** A frame row, the preset's too, with a frame whose video has sound: its Lower for talk and Mute row apply. */
fun Track.hasFrameSound(framesWithSound: Set<MediaRef>): Boolean =
    type == TrackType.OVERLAY && clips.any { it is OverlayClip && it.media in framesWithSound }

/**
 * A photo-and-video row with a video that may sound (cm-voice-ducking): its Lower for talk applies. A video known to
 * have no sound track does not count.
 */
fun Track.hasVideoSound(): Boolean =
    (type == TrackType.MAIN || type == TrackType.VISUAL) &&
        clips.any {
            when (it) {
                is VideoClip -> it.hasSound != false
                is IntroClip -> true
                is EndingClip -> it.kind == EndingKind.VIDEO
                else -> false
            }
        }

/**
 * Whether [track]'s Lower for talk popup applies: a music row, a frame row whose frames sound, or a photo-and-video
 * row with a video.
 */
fun lowersForTalk(
    track: Track,
    framesWithSound: Set<MediaRef>,
): Boolean = track.audioRole == AudioRole.MUSIC || track.hasFrameSound(framesWithSound) || track.hasVideoSound()

/** The frame videos with their own sound, for the row menu and the popups (cm-frame-audio). */
val LocalFramesWithSound = compositionLocalOf { emptySet<MediaRef>() }

/** The four stacking moves (ARCHITECTURE section 6.2): they change the video, never the screen order. */
enum class StackMove { TO_TOP, FORWARD, BACKWARD, TO_BOTTOM }

fun Project.stack(
    trackId: TrackId,
    move: StackMove,
): Project =
    when (move) {
        StackMove.TO_TOP -> bringToTop(trackId)
        StackMove.FORWARD -> bringForward(trackId)
        StackMove.BACKWARD -> sendBackward(trackId)
        StackMove.TO_BOTTOM -> sendToBottom(trackId)
    }

fun stackMoveOf(action: EditAction): StackMove? =
    when (action) {
        EditAction.SHOW_ON_TOP -> StackMove.TO_TOP
        EditAction.BRING_FORWARD -> StackMove.FORWARD
        EditAction.SEND_BACKWARD -> StackMove.BACKWARD
        EditAction.SHOW_AT_BOTTOM -> StackMove.TO_BOTTOM
        else -> null
    }

/** Rows that [after] draws under the photos and videos and [before] did not: they are hidden while MAIN plays. */
fun newlyBehindMain(
    before: Project,
    after: Project,
): List<TrackId> = after.stacking.filter { after.isBelowMain(it) && before.track(it) != null && !before.isBelowMain(it) }

/**
 * One step up or down among the rows on screen ([shown]; rows folded away
 * keep their places), or of the whole screen order when [shown] does not
 * hold the row.
 */
fun Project.moveRowBy(
    trackId: TrackId,
    step: Int,
    shown: List<String> = emptyList(),
): Project {
    val all = tracks.map { it.id.value }
    val visible = shown.filter { it in all }
    val i = visible.indexOf(trackId.value)
    if (i < 0) {
        val from = tracks.indexOfFirst { it.id == trackId }
        return moveRow(trackId, (from + step).coerceIn(0, tracks.lastIndex))
    }
    return moveRow(trackId, RowOrder.fullIndex(all, visible, trackId.value, (i + step).coerceIn(0, visible.lastIndex)))
}

/** The rows the timeline shows now, for "Move row up" and "Move row down" in the bar and the menus. */
val LocalShownRows = staticCompositionLocalOf { emptyList<String>() }

/** Other rows an item can move to: the same kind (for sound, the same role), not managed by the preset. */
fun Project.moveTargets(clipId: ClipId): List<Track> {
    val from = trackOf(clipId) ?: return emptyList()
    return tracks.filter {
        it.id != from.id && it.type == from.type && it.audioRole == from.audioRole && it.presetRole == null && it.enabled
    }
}

/** A bar action on the selected row. */
internal fun onRowAction(
    action: EditAction,
    track: Track,
    state: EditorScreenState,
    actions: EditorActions,
    restack: (TrackId, StackMove) -> Unit,
    removeRow: (TrackId) -> Unit,
    shown: List<String> = emptyList(),
) {
    stackMoveOf(action)?.let { return restack(track.id, it) }
    when (action) {
        EditAction.ADD_HERE -> state.panel = OpenPanel(Panel.INSERT, trackId = track.id)
        EditAction.MUTE_ROW -> actions.edit { setTrackMuted(track.id, !track.muted) }
        EditAction.LOWER_MUSIC -> state.panel = OpenPanel(Panel.TALK_LOWER, trackId = track.id)
        EditAction.FRAME_ON -> actions.edit { setTrackEnabled(track.id, !track.enabled) }
        EditAction.MOVE_ROW_UP -> actions.edit { moveRowBy(track.id, -1, shown) }
        EditAction.MOVE_ROW_DOWN -> actions.edit { moveRowBy(track.id, 1, shown) }
        EditAction.REMOVE_ROW -> removeRow(track.id)
        else -> Unit
    }
}

/** A bar action on the selected item of a row other than MAIN (Delete is handled by the screen, for its Undo). */
internal fun onTimedAction(
    action: EditAction,
    clip: Clip,
    project: Project,
    state: EditorScreenState,
    actions: EditorActions,
) {
    val id = clip.id
    val track = project.trackOf(id) ?: return
    when (action) {
        EditAction.EDIT_TEXT -> {
            state.panel = OpenPanel(Panel.TEXT, id)
        }

        EditAction.ADD_CAPTION -> {
            startCaption(id, project, actions, state)
        }

        EditAction.ANIMATION -> {
            state.panel = OpenPanel(Panel.ANIMATION, id)
        }

        EditAction.DURATION -> {
            state.panel = OpenPanel(Panel.DURATION, id)
        }

        EditAction.POSITION -> {
            openPipPlace(id, state, actions)
        }

        EditAction.SIDE_BY_SIDE -> {
            openSideBySide(clip, project, state, actions)
        }

        EditAction.FIT -> {
            state.panel = OpenPanel(Panel.FIT, id)
        }

        EditAction.ROTATE -> {
            actions.edit { rotate(id) }
        }

        EditAction.TRIM -> {
            state.panel = OpenPanel(if (clip is AudioClip) Panel.SOUND_TRIM else Panel.TRIM, id)
        }

        EditAction.SPLIT -> {
            state.panel = OpenPanel(Panel.SPLIT, id)
        }

        EditAction.VOLUME -> {
            state.panel = OpenPanel(Panel.VOLUME, id)
        }

        EditAction.FADE -> {
            state.panel = OpenPanel(Panel.FADE, id)
        }

        EditAction.CHANGE_VOICE -> {
            state.panel = OpenPanel(Panel.VOICE, id)
        }

        EditAction.LOWER_MUSIC -> {
            state.panel = OpenPanel(Panel.TALK_LOWER, id, trackId = track.id)
        }

        EditAction.FOLLOW_ITEM -> {
            actions.edit { followItem(id) }
        }

        EditAction.FRAME_ON -> {
            actions.edit { setTrackEnabled(track.id, !track.enabled) }
        }

        EditAction.MOVE_EARLIER -> {
            actions.edit { nudgeClip(id, -NUDGE_MS) }
        }

        EditAction.MOVE_LATER -> {
            actions.edit { nudgeClip(id, NUDGE_MS) }
        }

        EditAction.MOVE_TO_ROW -> {
            state.panel = OpenPanel(Panel.MOVE_TO_ROW, id)
        }

        EditAction.KEY_COLOUR -> {
            state.panel = OpenPanel(Panel.FRAME_COLOUR, id)
        }

        EditAction.PICTURE_AREA -> {
            state.panel = OpenPanel(Panel.FRAME_AREA, id)
        }

        EditAction.PLAY -> {
            actions.playPart(id)
        }

        EditAction.REPLACE -> {
            actions.pickForReplace(id)
        }

        // A frame's video controls (cm-frame-item-controls): Speed opens its panel, Loop is a switch.
        EditAction.SPEED -> {
            state.panel = OpenPanel(Panel.SPEED, id)
        }

        EditAction.LOOP -> {
            (clip as? OverlayClip)?.let { f -> actions.edit { setFrameLoop(id, !f.repeat) } }
        }

        EditAction.DUPLICATE -> {
            if (clip is OverlayClip) actions.edit { duplicateFrame(id) }
        }

        else -> {
            Unit
        }
    }
}

/** The name of an item on a row other than MAIN ("Text", "Photo", "Music"). */
fun timedItemName(
    project: Project?,
    clip: Clip,
): Int =
    when (clip) {
        is TextClip -> R.string.timeline_row_text
        is PhotoClip -> R.string.editor_item_photo
        is VideoClip -> R.string.editor_item_video
        is OverlayClip -> R.string.timeline_row_frame
        else -> if (clip.isPinnedToEnd) R.string.preset_slot_ending else soundName(project, clip)
    }

private fun soundName(
    project: Project?,
    clip: Clip,
): Int = project?.trackOf(clip.id)?.let { rowLook(rowTypeOf(it)).second } ?: R.string.timeline_row_sound

/** Opens the Position panel on [id] (cm-pip-touch): a new visit, whose choices are one undo step, never joined to an earlier one. */
private fun openPipPlace(
    id: ClipId,
    state: EditorScreenState,
    actions: EditorActions,
) {
    actions.endMerge()
    state.panel = OpenPanel(Panel.PIP_PLACE, id)
}

/**
 * Side by side (cm-split-screen): a picture in picture that is small starts sharing the picture at once, half each,
 * on its side, and the panel opens on it; its visit, that first step included, is one undo step (Cancel takes it all
 * back). One already side by side only opens the panel.
 */
private fun openSideBySide(
    clip: Clip,
    project: Project,
    state: EditorScreenState,
    actions: EditorActions,
) {
    val media = clip as? MediaClip ?: return
    val pip = media.pip ?: return
    actions.endMerge()
    if (pip.sideBySide == null) {
        val split = SideBySide.startingFrom(pip, project.shape.aspect)
        actions.editMerged(pipMergeKey(clip.id)) { setPip(clip.id, pip.copy(sideBySide = split)) }
    }
    state.panel = OpenPanel(Panel.SIDE_BY_SIDE, clip.id)
}
