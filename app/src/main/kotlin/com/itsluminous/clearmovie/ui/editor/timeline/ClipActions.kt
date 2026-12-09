package com.itsluminous.clearmovie.ui.editor.timeline

/** An action button in the contextual bar (ARCHITECTURE section 11.2). */
enum class EditAction {
    TRIM,
    DURATION,
    VOLUME,
    SPLIT,
    SPEED,
    LOOP,
    FIT,
    ROTATE,
    REPLACE,
    DUPLICATE,
    MOVE_LEFT,
    MOVE_RIGHT,
    JOIN,
    DELETE,
    EDIT_TEXT,
    COLOUR,
    TRANSITION,
    ANIMATION,
    PLAY,
    SKIP,
    ADD_MEDIA,
    ZOOM_OUT,
    ZOOM_IN,
    FIT_ALL,

    /** cm-spread-all: in Fit all's place after Fit all, back to the zoom a new video opens with. */
    SPREAD_ALL,

    // cm-tracks: rows, and items on rows other than MAIN.
    ADD_ROW,
    ADD_HERE,
    SHOW_ON_TOP,
    BRING_FORWARD,
    SEND_BACKWARD,
    SHOW_AT_BOTTOM,
    MOVE_ROW_UP,
    MOVE_ROW_DOWN,
    REMOVE_ROW,

    /** A switch: the row's sound is off. */
    MUTE_ROW,

    /**
     * Lower for talk, on a music, frame or photo-and-video row (or an item on one): opens its popup (on or off, and how
     * low); shows whether it is on.
     */
    LOWER_MUSIC,

    /** A switch: the preset frame is shown. */
    FRAME_ON,
    MOVE_EARLIER,
    MOVE_LATER,
    MOVE_TO_ROW,
    FADE,
    POSITION,

    /** cm-split-screen: how a Two pictures row's item and the main row's share the picture (its panel). */
    SIDE_BY_SIDE,

    /** cm-pip-shapes: a picture in picture's shape (a rectangle held either way, a circle or a cloud). */
    SHAPE,

    /** cm-captions: a caption attached to the selected photo or video. */
    ADD_CAPTION,

    /** cm-voice-choice: a voice item's voice and words. */
    CHANGE_VOICE,

    /** cm-timeline-handles: a caption with a side detached covers its photo or video whole again. */
    FOLLOW_ITEM,

    /** cm-frame-area: the colour keyed out of a frame, and where photos and videos go while it shows. */
    KEY_COLOUR,
    PICTURE_AREA,
}

/** What is selected, as far as the bar is concerned. */
enum class SelectionKind {
    NOTHING,
    PHOTO,
    VIDEO,
    TEXT_CARD,
    COLOUR_CARD,
    INTRO,
    ENDING,

    /** A photo or video on a picture-in-picture row. */
    PIP_PHOTO,
    PIP_VIDEO,

    /** A caption on a text row. */
    TEXT,

    /** Music, a voice or a sound. */
    SOUND,

    /** The preset frame. */
    FRAME,

    /** An extra overlay video on a frame row. */
    OVERLAY,
}

/**
 * One button: [enabled] is false where the action can't apply here (Move
 * left on the first item). [checked] makes it a switch, on or off; with
 * [opensPanel] it only shows that state, and a tap opens its popup instead
 * of switching it.
 */
data class BarAction(
    val action: EditAction,
    val enabled: Boolean = true,
    val checked: Boolean? = null,
    val opensPanel: Boolean = false,
)

/** What a selected row allows, for [ClipActions.forRow]. */
data class RowFacts(
    val isMain: Boolean,
    val isVisual: Boolean,
    val isSound: Boolean,
    val isMusic: Boolean,
    val isPresetFrame: Boolean,
    val removable: Boolean,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
    val canGoForward: Boolean,
    val canGoBackward: Boolean,
    val muted: Boolean,
    val enabled: Boolean,
    val lowerWhenTalking: Boolean,
    /** A frame row with a frame whose video has sound (cm-frame-audio): Lower for talk applies to it. */
    val hasFrameSound: Boolean = false,
    /** A frame row of the user's. */
    val isFrameRow: Boolean = false,
    /** A photo-and-video row holding a video (cm-voice-ducking): its videos' sound is lowered under voices. */
    val hasVideoSound: Boolean = false,
)

/** What a selected item on a row other than MAIN allows, for [ClipActions.forTimed]. */
data class TimedFacts(
    val canMoveEarlier: Boolean,
    val canMoveLater: Boolean,
    /** Items on rows the preset manages stay on their row and keep their time. */
    val fixed: Boolean,
    val isMusic: Boolean = false,
    val lowerWhenTalking: Boolean = true,
    val frameOn: Boolean = true,
    /** A caption with a side detached from its photo or video (Match item). */
    val canFollow: Boolean = false,
    /** A frame whose video has its own sound (cm-frame-audio): it has a Volume and Lower for talk. */
    val hasSound: Boolean = false,
    /** A picture-in-picture row with a video that may sound (cm-voice-ducking): its videos have Lower for talk. */
    val hasVideoSound: Boolean = false,
    /** A sound on a voice row (cm-voice-choice): it can be said in another voice. */
    val isVoice: Boolean = false,
    /** Its file can't be opened: Replace comes first, then Delete where the item has one. */
    val missing: Boolean = false,
    /**
     * Split (cm-split-all-audio-video), right after Trim on a video or a sound: null where it is not
     * offered (a preset's own item), false greyed out where the item is too short to cut.
     */
    val split: Boolean? = null,
    /** A frame's Loop (cm-frame-item-controls): whether it repeats to fill its time. */
    val loop: Boolean = true,
    /** A frame's Duplicate: false, greyed, where its row has no room right after it. */
    val canDuplicate: Boolean = true,
    /**
     * An item on a Two pictures row (cm-split-screen): it fills its part of the picture, so it has Two pictures (how
     * the two share it) in place of Fill or fit, and no Position.
     */
    val sideBySide: Boolean = false,
)

/**
 * The bar's actions per selection, most-used first (ARCHITECTURE section
 * 11.2). A photo offers Fill or fit second, after its length (cm-fit-type),
 * then Add caption (section 11.2's "Add text"), then Rotate
 * (cm-rotate-video), then Position (cm-place-others: zoom and place it in its
 * picture area, as a drag and pinch on the preview do). A video, MAIN or picture in picture, has Split right
 * after Trim, then Add caption, Rotate and Fill or fit
 * (cm-split-all-audio-video), then Position: Rotate stays fourth on every photo and video
 * bar, so it is in the same place on each and whole without scrolling on a
 * 360 dp phone at the default text size, which shows four and a half
 * buttons (at 1.3x text and larger the buttons widen and it is half shown);
 * a video's Fill or fit, after Add caption, is the half-shown fifth. Music,
 * sounds and voice items have Split right after Trim too, except the
 * preset's own (an older project's frame music, the closing message) and a repeating sound. The preset's intro and
 * ending have none of a video's controls: they are the preset's own pictures, not the user's photos and videos. A
 * frame has a video's controls after its own (cm-frame-item-controls), but none of those that place a picture among
 * the photos and videos. A video's Lower for talk (its row's, under
 * voices; null [lowerWhenTalking] when its row has no video that may sound)
 * comes after its other changes, before the moves. Transition (into the next item) is greyed out on an item with
 * nothing after it ([hasNext]). A MAIN item's "Move to another row" is left
 * out: the model moves items only between rows of one kind, and MAIN is the
 * only row of its kind.
 */
object ClipActions {
    fun forSelection(
        kind: SelectionKind,
        missing: Boolean = false,
        canMoveLeft: Boolean = true,
        canMoveRight: Boolean = true,
        canJoin: Boolean = false,
        hasNext: Boolean = true,
        canZoomIn: Boolean = true,
        canZoomOut: Boolean = true,
        canSpread: Boolean = false,
        lowerWhenTalking: Boolean? = true,
        canSplit: Boolean = true,
        splitScreen: Boolean = false,
    ): List<BarAction> {
        val moves = listOf(BarAction(EditAction.MOVE_LEFT, canMoveLeft), BarAction(EditAction.MOVE_RIGHT, canMoveRight))
        val effects = listOf(BarAction(EditAction.TRANSITION, hasNext), BarAction(EditAction.ANIMATION))
        // A main-row item that shares the picture with a Two pictures row's item (cm-split-screen): how they share it.
        val shared = listOfNotNull(BarAction(EditAction.SIDE_BY_SIDE).takeIf { splitScreen })
        val list =
            when (kind) {
                SelectionKind.NOTHING -> {
                    // The one place for zoom (with pinching): next to Fit all, which after it is pressed gives its place to
                    // Spread all while the whole video shows (cm-spread-all): one button there, never both.
                    listOf(
                        BarAction(EditAction.ADD_MEDIA),
                        BarAction(EditAction.ZOOM_OUT, canZoomOut),
                        BarAction(EditAction.ZOOM_IN, canZoomIn),
                        if (canSpread) BarAction(EditAction.SPREAD_ALL) else BarAction(EditAction.FIT_ALL, canZoomOut),
                        BarAction(EditAction.ADD_ROW),
                    )
                }

                SelectionKind.PHOTO -> {
                    listOf(EditAction.DURATION, EditAction.FIT, EditAction.ADD_CAPTION, EditAction.ROTATE, EditAction.POSITION)
                        .map(::BarAction) + shared + effects + listOf(EditAction.REPLACE, EditAction.DUPLICATE).map(::BarAction) +
                        moves + BarAction(EditAction.DELETE)
                }

                SelectionKind.VIDEO -> {
                    listOf(BarAction(EditAction.TRIM), BarAction(EditAction.SPLIT, canSplit)) +
                        listOf(EditAction.ADD_CAPTION, EditAction.ROTATE, EditAction.FIT, EditAction.POSITION).map(::BarAction) + shared +
                        effects +
                        listOf(
                            EditAction.VOLUME,
                            EditAction.SPEED,
                            EditAction.LOOP,
                            EditAction.REPLACE,
                            EditAction.DUPLICATE,
                        ).map(::BarAction) + listOfNotNull(lowerWhenTalking?.let(::lowerMusic)) + moves +
                        listOfNotNull(BarAction(EditAction.JOIN).takeIf { canJoin }) +
                        BarAction(EditAction.DELETE)
                }

                SelectionKind.TEXT_CARD -> {
                    listOf(EditAction.EDIT_TEXT, EditAction.DURATION).map(::BarAction) + shared + effects +
                        listOf(EditAction.COLOUR, EditAction.DUPLICATE).map(::BarAction) +
                        moves + BarAction(EditAction.DELETE)
                }

                SelectionKind.COLOUR_CARD -> {
                    listOf(EditAction.COLOUR, EditAction.DURATION).map(::BarAction) + shared + effects +
                        listOf(EditAction.EDIT_TEXT, EditAction.DUPLICATE).map(::BarAction) +
                        moves + BarAction(EditAction.DELETE)
                }

                // The intro leads into the first item, so it has a Transition; nothing follows the ending.
                SelectionKind.INTRO -> {
                    listOf(BarAction(EditAction.PLAY), BarAction(EditAction.TRANSITION, hasNext)) +
                        listOf(EditAction.REPLACE, EditAction.SKIP).map(::BarAction)
                }

                SelectionKind.ENDING -> {
                    listOf(EditAction.PLAY, EditAction.REPLACE, EditAction.SKIP).map(::BarAction)
                }

                else -> {
                    emptyList()
                }
            }
        // A photo or video that is gone: Replace and Delete come first, the rest stay usable.
        if (!missing) return list
        val first = list.filter { it.action == EditAction.REPLACE || it.action == EditAction.DELETE }
        return first.sortedBy { it.action != EditAction.REPLACE } + (list - first.toSet())
    }

    /** The actions for an item on a row other than MAIN, most-used first. */
    fun forTimed(
        kind: SelectionKind,
        facts: TimedFacts,
    ): List<BarAction> {
        val moves =
            if (facts.fixed) {
                emptyList()
            } else {
                listOf(
                    BarAction(EditAction.MOVE_EARLIER, facts.canMoveEarlier),
                    BarAction(EditAction.MOVE_LATER, facts.canMoveLater),
                    BarAction(EditAction.MOVE_TO_ROW),
                )
            }
        val delete = listOf(BarAction(EditAction.DELETE))
        // A frame's look, then Position (cm-place-others): where it shows and how big, as a drag and pinch on the preview.
        val frameLook = listOf(BarAction(EditAction.KEY_COLOUR), BarAction(EditAction.PICTURE_AREA), BarAction(EditAction.POSITION))
        val trim = listOf(BarAction(EditAction.TRIM)) + listOfNotNull(facts.split?.let { BarAction(EditAction.SPLIT, it) })
        val replace = listOf(BarAction(EditAction.REPLACE))
        val list =
            when (kind) {
                SelectionKind.TEXT -> {
                    listOf(BarAction(EditAction.EDIT_TEXT)) +
                        listOfNotNull(BarAction(EditAction.FOLLOW_ITEM).takeIf { facts.canFollow }) +
                        BarAction(EditAction.ANIMATION) + moves + delete
                }

                // On a Two pictures row (cm-split-screen) the item fills its part of the picture: Two pictures takes Fill or
                // fit's place, and it has no Position.
                SelectionKind.PIP_PHOTO -> {
                    if (facts.sideBySide) {
                        listOf(EditAction.DURATION, EditAction.SIDE_BY_SIDE, EditAction.ADD_CAPTION, EditAction.ROTATE).map(::BarAction)
                    } else {
                        listOf(
                            EditAction.DURATION,
                            EditAction.FIT,
                            EditAction.ADD_CAPTION,
                            EditAction.ROTATE,
                            EditAction.POSITION,
                            EditAction.SHAPE,
                        ).map(::BarAction)
                    } +
                        replace +
                        moves +
                        delete
                }

                // A picture-in-picture video always has its Split (greyed where it can't be cut), so Rotate stays fourth.
                SelectionKind.PIP_VIDEO -> {
                    listOf(BarAction(EditAction.TRIM), BarAction(EditAction.SPLIT, facts.split == true)) +
                        if (facts.sideBySide) {
                            listOf(EditAction.ADD_CAPTION, EditAction.ROTATE, EditAction.SIDE_BY_SIDE, EditAction.VOLUME).map(::BarAction)
                        } else {
                            listOf(
                                EditAction.ADD_CAPTION,
                                EditAction.ROTATE,
                                EditAction.FIT,
                                EditAction.VOLUME,
                                EditAction.POSITION,
                                EditAction.SHAPE,
                            ).map(::BarAction)
                        } +
                        listOfNotNull(lowerMusic(facts.lowerWhenTalking).takeIf { facts.hasVideoSound }) + replace + moves +
                        delete
                }

                // Replace (cm-music-access) picks another sound file for the item and keeps its settings.
                SelectionKind.SOUND -> {
                    listOfNotNull(BarAction(EditAction.CHANGE_VOICE, opensPanel = true).takeIf { facts.isVoice }) +
                        trim + listOf(EditAction.VOLUME, EditAction.FADE).map(::BarAction) +
                        listOfNotNull(lowerMusic(facts.lowerWhenTalking).takeIf { facts.isMusic }) +
                        // A preset's own sound (its frame music) stays the preset's, as it has no Split either.
                        (if (facts.fixed) emptyList() else replace) + moves + delete
                }

                // The preset's frame: its Show frame switch and look, then a video's controls (cm-frame-item-controls).
                SelectionKind.FRAME -> {
                    listOf(BarAction(EditAction.FRAME_ON, checked = facts.frameOn)) + frameLook + frameControls(facts) +
                        listOf(
                            BarAction(EditAction.MOVE_EARLIER, facts.canMoveEarlier),
                            BarAction(EditAction.MOVE_LATER, facts.canMoveLater),
                        ) +
                        delete
                }

                // A spoken ending, the closing message (cm-ending-audio): the ending's Play, Replace and Skip with the
                // sound's own controls. It stays at the end of the video, so it has no moves (nor Split).
                SelectionKind.ENDING -> {
                    val all =
                        listOf(EditAction.PLAY, EditAction.VOLUME, EditAction.TRIM, EditAction.FADE, EditAction.REPLACE, EditAction.SKIP)
                    // A file that is gone: Replace first, as on MAIN.
                    (if (facts.missing) listOf(EditAction.REPLACE) + (all - EditAction.REPLACE) else all).map(::BarAction)
                }

                // A frame the user added: its look, then a video's controls (cm-frame-item-controls), then the moves.
                SelectionKind.OVERLAY -> {
                    frameLook + frameControls(facts) + moves + delete
                }

                else -> {
                    forSelection(kind)
                }
            }
        // A sound or picture-in-picture item whose file can't be opened: Replace and Delete come first, as on MAIN.
        if (!facts.missing || kind !in REPLACED_FIRST) return list
        val first = list.filter { it.action == EditAction.REPLACE || it.action == EditAction.DELETE }
        return first.sortedBy { it.action != EditAction.REPLACE } + (list - first.toSet())
    }

    private val REPLACED_FIRST =
        setOf(SelectionKind.SOUND, SelectionKind.PIP_PHOTO, SelectionKind.PIP_VIDEO, SelectionKind.FRAME, SelectionKind.OVERLAY)

    /**
     * A frame's controls after its look, as a video's (cm-frame-item-controls): Trim, Split, Rotate, then its sound's
     * Volume and Fade where its video has sound, Speed, Loop (a switch: on, it repeats to
     * fill its time), Replace and Duplicate, then its row's Lower for talk where it has sound. No Add caption, Fill or
     * fit, Transition or Animation: a frame is drawn over the photos and videos, not one of them.
     */
    private fun frameControls(facts: TimedFacts): List<BarAction> =
        listOf(BarAction(EditAction.TRIM), BarAction(EditAction.SPLIT, facts.split == true), BarAction(EditAction.ROTATE)) +
            listOfNotNull(
                BarAction(EditAction.VOLUME).takeIf { facts.hasSound },
                BarAction(EditAction.FADE).takeIf { facts.hasSound },
            ) +
            listOf(
                BarAction(EditAction.SPEED),
                BarAction(EditAction.LOOP, checked = facts.loop),
                BarAction(EditAction.REPLACE),
                BarAction(EditAction.DUPLICATE, facts.canDuplicate),
            ) +
            listOfNotNull(lowerMusic(facts.lowerWhenTalking).takeIf { facts.hasSound })

    /** Lower for talk: shows whether it is on, and opens its popup. */
    private fun lowerMusic(on: Boolean) = BarAction(EditAction.LOWER_MUSIC, checked = on, opensPanel = true)

    /** The actions for a selected row (its icon was tapped): Add here, its sound, where it is drawn, where it is on screen. */
    fun forRow(row: RowFacts): List<BarAction> =
        buildList {
            add(BarAction(if (row.isMain) EditAction.ADD_MEDIA else EditAction.ADD_HERE))
            // A frame row muted earlier keeps its switch, so it can be turned back on, sound or not.
            if (row.isSound || row.hasFrameSound || (row.isFrameRow && row.muted)) add(BarAction(EditAction.MUTE_ROW, checked = row.muted))
            if (row.isMusic || row.hasFrameSound || row.hasVideoSound) add(lowerMusic(row.lowerWhenTalking))
            if (row.isPresetFrame) add(BarAction(EditAction.FRAME_ON, checked = row.enabled))
            if (row.isVisual) {
                add(BarAction(EditAction.SHOW_ON_TOP, row.canGoForward))
                add(BarAction(EditAction.BRING_FORWARD, row.canGoForward))
                add(BarAction(EditAction.SEND_BACKWARD, row.canGoBackward))
                add(BarAction(EditAction.SHOW_AT_BOTTOM, row.canGoBackward))
            }
            add(BarAction(EditAction.MOVE_ROW_UP, row.canMoveUp))
            add(BarAction(EditAction.MOVE_ROW_DOWN, row.canMoveDown))
            if (row.removable) add(BarAction(EditAction.REMOVE_ROW))
        }
}
