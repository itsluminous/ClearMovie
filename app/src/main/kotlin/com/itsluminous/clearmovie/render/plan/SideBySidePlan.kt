package com.itsluminous.clearmovie.render.plan

import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.Project

/**
 * A stretch of the video in which a picture-in-picture item on a Two pictures
 * row shares the picture (cm-split-screen): from [startUs] to [endUs] item
 * [decider] takes [itemRect] of its frame window and the main row's photos
 * and videos are drawn into [mainRect], each cover-cropped round its middle.
 */
internal data class SideBySideSpan(
    val startUs: Long,
    val endUs: Long,
    val mainRect: NormRect,
    val itemRect: NormRect = mainRect,
    val decider: ClipId? = null,
)

/**
 * The stretches of [project] in which the main row shares the picture, in
 * order and never overlapping, cut to [totalUs]. Every item on a Two pictures
 * row that is switched on counts; where two play at once, the one drawn on top
 * decides where both parts go (the other is drawn in its part, under it).
 * [roomOf] is an item's frame window, as the item itself is drawn in it.
 * Neighbouring stretches of one item stay apart only where it changes, so a
 * line dragged to match another item's never changes how the main row is cut.
 */
internal fun sideBySideSpans(
    project: Project,
    totalUs: Long,
    roomOf: (MediaClip) -> NormRect,
): List<SideBySideSpan> {
    // Bottom row first: a later one is drawn over it, so it wins where both play.
    val items =
        project.stacking
            .mapNotNull { project.track(it) }
            .filter { it.sharesPicture && it.enabled }
            .flatMap { track -> track.clips.filterIsInstance<MediaClip>().filter { it.pip?.sideBySide != null } }
            .map { clip ->
                val split = clip.pip!!.sideBySide!!
                val room = roomOf(clip)
                val start = clip.startMs * RenderPlanBuilder.US
                val end = minOf(clip.endMs * RenderPlanBuilder.US, totalUs)
                SideBySideSpan(start, end, split.otherRect(room), split.ownRect(room), clip.id)
            }.filter { it.endUs > it.startUs }
    if (items.isEmpty()) return emptyList()
    val cuts = items.flatMap { listOf(it.startUs, it.endUs) }.distinct().sorted()
    val out = mutableListOf<SideBySideSpan>()
    for ((a, b) in cuts.zipWithNext()) {
        val top = items.lastOrNull { it.startUs <= a && it.endUs >= b } ?: continue
        val last = out.lastOrNull()
        out +=
            if (last != null && last.endUs == a && last.decider == top.decider) {
                out.removeAt(out.lastIndex).copy(endUs = b)
            } else {
                top.copy(startUs = a, endUs = b)
            }
    }
    return out
}

/**
 * [part] (a picture from [startUs] of the video) as the pieces [spans] draw:
 * in each stretch it plays through, at [placeIn] of that stretch, and the rest
 * at its own place ([placeIn] given null). A cut nearer than [MIN_PIECE_US] to
 * the part's own start or end, or to another cut, is not made: that sliver
 * keeps the place of the piece before it (the first one, to the one after
 * it), so the export never gets a video item a frame or two long. Each piece
 * keeps its place in its clip ([VisualSegment.Picture.clipOffsetUs]), so a
 * transition or animation runs on across the cut. Neighbouring pieces with the
 * same [SideBySideSpan.decider] are one piece.
 */
internal fun piecesBy(
    part: VisualSegment.Picture,
    startUs: Long,
    spans: List<SideBySideSpan>,
    placeIn: (SideBySideSpan?) -> Placement?,
): List<VisualSegment.Picture> {
    val endUs = startUs + part.durationUs
    val pieces = pieceStarts(startUs, endUs, spans) ?: return listOf(part)
    return pieces.mapIndexed { i, (at, span) ->
        val until = pieces.getOrNull(i + 1)?.first ?: endUs
        val piece = part.trimmedFront(at - startUs).copy(durationUs = until - at)
        placeIn(span)?.let { piece.copy(placement = it) } ?: piece
    }
}

/**
 * The stretch of [spans] a picture playing from [startUs] to [endUs] is drawn in at [us], as [piecesBy] cuts it (a
 * sliver too short for a piece of its own keeps its neighbour's place): null where it has its own place. The editor's
 * touch layer holds the picture where the export draws it with this (cm-place-others).
 */
internal fun spanAt(
    startUs: Long,
    endUs: Long,
    spans: List<SideBySideSpan>,
    us: Long,
): SideBySideSpan? = pieceStarts(startUs, endUs, spans)?.lastOrNull { it.first <= us }?.second

/** Every place a picture playing from [startUs] to [endUs] is drawn in, as [piecesBy] cuts it: null is its own place. */
internal fun spansOver(
    startUs: Long,
    endUs: Long,
    spans: List<SideBySideSpan>,
): List<SideBySideSpan?> = pieceStarts(startUs, endUs, spans)?.map { it.second } ?: listOf(null)

/** Where a picture from [startUs] to [endUs] changes place, and the stretch it is in from there; null when it never does. */
private fun pieceStarts(
    startUs: Long,
    endUs: Long,
    spans: List<SideBySideSpan>,
): List<Pair<Long, SideBySideSpan?>>? {
    val mine = spans.filter { it.endUs > startUs && it.startUs < endUs }
    if (mine.isEmpty()) return null
    // Where the part changes place, and the stretch it is in from there (null: its own place).
    var pieces =
        joined(
            listOf<Pair<Long, SideBySideSpan?>>(startUs to null) +
                mine.flatMap { span ->
                    listOfNotNull(maxOf(span.startUs, startUs) to span, (span.endUs to null).takeIf { span.endUs < endUs })
                },
        )
    // A stretch too short for a piece of its own goes to the one before it (the first, to the one after it).
    while (pieces.size > 1) {
        val short =
            pieces.indices.firstOrNull { i -> (pieces.getOrNull(i + 1)?.first ?: endUs) - pieces[i].first < MIN_PIECE_US } ?: break
        pieces =
            if (short == 0) {
                joined(listOf(startUs to pieces[1].second) + pieces.drop(2))
            } else {
                joined(pieces.filterIndexed { i, _ -> i != short })
            }
    }
    return pieces
}

/**
 * [part] of a main-row photo, video or card (placed in the frame window) as the pieces [spans] draw in their part
 * of the window, cover-cropped, and the rest at its own place. A photo or video zoomed and moved in its window
 * (cm-place-others) is zoomed and moved the same way in its part. See [piecesBy].
 */
internal fun halvedBy(
    part: VisualSegment.Picture,
    startUs: Long,
    spans: List<SideBySideSpan>,
): List<VisualSegment.Picture> {
    val window = part.placement as? Placement.Window ?: return listOf(part)
    return piecesBy(
        part,
        startUs,
        spans,
    ) { span -> span?.let { Placement.Window(it.mainRect, Fit.FILL_CROP, window.rotation, window.view) } }
}

/**
 * [part] of side-by-side item [id] as its pieces: in its own part of the window, and where another item drawn over
 * it decides, in that item's part, under it, so it never covers the main row's pictures. See [piecesBy].
 */
internal fun sideItemPieces(
    id: ClipId,
    part: VisualSegment.Picture,
    startUs: Long,
    spans: List<SideBySideSpan>,
): List<VisualSegment.Picture> {
    val pip = part.placement as? Placement.Pip ?: return listOf(part)
    val others = spans.filter { it.decider != id }
    return piecesBy(part, startUs, others) { span -> span?.let { pip.copy(rect = it.itemRect) } }
}

/** [stretches] in time order with one place per moment (the last given wins) and no two in a row in the same stretch. */
private fun joined(stretches: List<Pair<Long, SideBySideSpan?>>): List<Pair<Long, SideBySideSpan?>> {
    val out = mutableListOf<Pair<Long, SideBySideSpan?>>()
    for (s in stretches) {
        val last = out.lastOrNull()
        when {
            last != null && last.first == s.first -> out[out.lastIndex] = s
            last != null && last.second?.decider == s.second?.decider && (last.second == null) == (s.second == null) -> Unit
            else -> out += s
        }
        if (out.size > 1 && out[out.lastIndex - 1].second?.decider == out.last().second?.decider &&
            (out[out.lastIndex - 1].second == null) == (out.last().second == null)
        ) {
            out.removeAt(out.lastIndex)
        }
    }
    return out
}

/** No piece of a picture cut at a side-by-side item's start or end is shorter than this (a frame and a half). */
internal const val MIN_PIECE_US = 50_000L
