package com.itsluminous.clearmovie.render.plan

import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.TrackType

/**
 * A stretch of the video in which a picture-in-picture item shares the
 * picture side by side (cm-split-screen): from [startUs] to [endUs] the main
 * row's photos and videos are drawn into [mainRect], cover-cropped round
 * their middle, and the item takes the rest of its frame window.
 */
internal data class SideBySideSpan(
    val startUs: Long,
    val endUs: Long,
    val mainRect: NormRect,
)

/**
 * The stretches of [project] in which the main row shares the picture, in
 * order and never overlapping, cut to [totalUs]. Every side-by-side item on a
 * picture-in-picture row that is switched on counts; where two play at once,
 * the one drawn on top decides where the main row goes. [roomOf] is an item's
 * frame window, as the item itself is drawn in it.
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
            .filter { it.type == TrackType.VISUAL && it.enabled }
            .flatMap { track -> track.clips.filterIsInstance<MediaClip>().filter { it.pip?.sideBySide != null } }
            .map { clip ->
                val split = clip.pip!!.sideBySide!!
                Triple(
                    clip.startMs * RenderPlanBuilder.US,
                    minOf(clip.endMs * RenderPlanBuilder.US, totalUs),
                    split.otherRect(roomOf(clip)),
                )
            }.filter { (start, end, _) -> end > start }
    if (items.isEmpty()) return emptyList()
    val cuts = items.flatMap { listOf(it.first, it.second) }.distinct().sorted()
    val out = mutableListOf<SideBySideSpan>()
    for ((a, b) in cuts.zipWithNext()) {
        val rect = items.lastOrNull { it.first <= a && it.second >= b }?.third ?: continue
        val last = out.lastOrNull()
        out +=
            if (last != null && last.endUs == a && last.mainRect == rect) {
                out.removeAt(out.lastIndex).copy(endUs = b)
            } else {
                SideBySideSpan(a, b, rect)
            }
    }
    return out
}

/**
 * [part] of a main-row photo, video or card (a picture placed in the frame
 * window, from [startUs] of the video) as the pieces that [spans] draw in
 * their part of the window, and the rest as it was. A cut nearer than
 * [MIN_PIECE_US] to the part's own start or end, or to another cut, is not
 * made: that sliver keeps the place of the piece next to it, so the export
 * never gets a video item a frame or two long. Each piece keeps its place in
 * its clip ([VisualSegment.Picture.clipOffsetUs]), so a transition or
 * animation runs on across the cut.
 */
internal fun halvedBy(
    part: VisualSegment.Picture,
    startUs: Long,
    spans: List<SideBySideSpan>,
): List<VisualSegment.Picture> {
    val window = part.placement as? Placement.Window ?: return listOf(part)
    val endUs = startUs + part.durationUs
    val mine = spans.filter { it.endUs > startUs && it.startUs < endUs }
    if (mine.isEmpty()) return listOf(part)
    // Where the part changes place, and where it goes from there (null: its own place).
    var pieces =
        joined(
            listOf<Pair<Long, NormRect?>>(startUs to null) +
                mine.flatMap { span ->
                    listOfNotNull(maxOf(span.startUs, startUs) to span.mainRect, (span.endUs to null).takeIf { span.endUs < endUs })
                },
        )
    // A stretch too short for a piece of its own goes to the one before it (the first, to the one after it).
    while (pieces.size > 1) {
        val short = pieces.indices.firstOrNull { i -> (pieces.getOrNull(i + 1)?.first ?: endUs) - pieces[i].first < MIN_PIECE_US } ?: break
        pieces =
            if (short == 0) {
                joined(listOf(startUs to pieces[1].second) + pieces.drop(2))
            } else {
                joined(pieces.filterIndexed { i, _ -> i != short })
            }
    }
    return pieces.mapIndexed { i, (at, rect) ->
        val until = pieces.getOrNull(i + 1)?.first ?: endUs
        val piece = part.trimmedFront(at - startUs).copy(durationUs = until - at)
        if (rect == null) piece else piece.copy(placement = Placement.Window(rect, Fit.FILL_CROP, window.rotation))
    }
}

/** [stretches] in time order with one place per moment (the last given wins) and no two in a row at the same place. */
private fun joined(stretches: List<Pair<Long, NormRect?>>): List<Pair<Long, NormRect?>> {
    val out = mutableListOf<Pair<Long, NormRect?>>()
    for (s in stretches) {
        val last = out.lastOrNull()
        when {
            last != null && last.first == s.first -> out[out.lastIndex] = s
            last != null && last.second == s.second -> Unit
            else -> out += s
        }
        // A place given for a moment that the one before it already reached is the same as that one.
        if (out.size > 1 && out[out.lastIndex - 1].second == out.last().second) out.removeAt(out.lastIndex)
    }
    return out
}

/** No piece of a main-row picture cut at a side-by-side item's start or end is shorter than this (a frame and a half). */
internal const val MIN_PIECE_US = 50_000L
