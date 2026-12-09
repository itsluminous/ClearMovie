package com.itsluminous.clearmovie.domain.model

/**
 * Brings a project back to its canonical form after an edit. Every edit
 * ends here, so the rules below hold after any change:
 * - MAIN clips have `startMs = 0`; a NONE transition is stored as null; the
 *   last MAIN clip owns no transition.
 * - With **Apply to all** set, every MAIN junction has that transition,
 *   except the cut between two continuous halves of a split, which never
 *   gets one (section 6.4).
 * - Each transition is fitted to the clips it joins (at most half the shorter
 *   one), or dropped when it no longer fits.
 * - Clips anchored to the frame span follow the MAIN row, and the closing
 *   message ends with the video (`pinnedToEnd`).
 * - A clip an anchored clip grew over is moved to another row, so rows
 *   never overlap.
 * - Captions attached to a photo or video follow it (see `Attachments`); one
 *   that lands on another caption moves to another text row.
 * - START and END animations, and a sound's fades, fit inside their clip.
 *
 * It is a pure function of the project (a row it has to create gets an id
 * derived from the clip it holds), and idempotent: normalising a normalised
 * project changes nothing.
 */
fun Project.normalized(): Project = normalized(relocate = true)

/**
 * With [relocate] false, a clip an anchored clip would grow over is left
 * where it is (so the result may still overlap and fail validation). Loading
 * a stored project uses that: it may re-derive values, but never moves the
 * user's clips, and it stays cheap on hostile input.
 */
internal fun Project.normalized(relocate: Boolean): Project =
    normalizeMain()
        .normalizeAttachments(relocate)
        .normalizeAnchors(relocate)
        .normalizeFits()
        .normalizeSideBySide()

/**
 * Every photo or video on a row that shares the picture with the main row (cm-split-screen) is shown side by side,
 * as the video's shape suits ([SideBySide.forShape]) until its layout is chosen, and none on a small-picture row is,
 * so an item moved between the two kinds of row takes the new row's way. Its corner, size and place are kept. A
 * row of another kind loses the flag.
 */
private fun Project.normalizeSideBySide(): Project {
    val mismatched = { t: Track ->
        (t.type != TrackType.VISUAL && t.sideBySide != null) ||
            (
                t.type == TrackType.VISUAL &&
                    t.clips.any { it is MediaClip && it.pip != null && (it.pip?.sideBySide != null) != t.sharesPicture }
            )
    }
    if (tracks.none(mismatched)) return this
    val start = SideBySide.forShape(shape.aspect)
    return copy(
        tracks =
            tracks.map { t ->
                if (!mismatched(t)) {
                    t
                } else if (t.type != TrackType.VISUAL) {
                    // Only a photo-and-video row can share the picture: the flag on any other row means nothing.
                    t.copy(sideBySide = null)
                } else {
                    t.copy(
                        clips =
                            t.clips.map { c ->
                                val pip = (c as? MediaClip)?.pip ?: return@map c
                                when {
                                    t.sharesPicture && pip.sideBySide == null -> c.withPip(pip.copy(sideBySide = start))
                                    !t.sharesPicture && pip.sideBySide != null -> c.withPip(pip.copy(sideBySide = null))
                                    else -> c
                                }
                            },
                    )
                }
            },
    )
}

/** Two neighbouring halves of one split, still continuous: the cut between them takes no transition. */
internal fun isContinuousSplit(
    a: Clip,
    b: Clip,
): Boolean =
    a is VideoClip &&
        b is VideoClip &&
        a.splitGroup != null &&
        a.splitGroup == b.splitGroup &&
        a.media == b.media &&
        a.trimEndMs == b.trimStartMs

private fun Project.normalizeMain(): Project {
    // Only MAIN-capable clips are fitted; anything else on MAIN is left for
    // validate() to report, never dropped.
    val clips = main.clips.filterIsInstance<MainClip>()
    val forAll = transitionForAll?.takeUnless { it.kind == TransitionKind.NONE }
    val fixed =
        clips.mapIndexed { i, clip ->
            val next = clips.getOrNull(i + 1)
            val wanted =
                when {
                    next == null -> null
                    forAll != null && !isContinuousSplit(clip, next) -> forAll
                    else -> clip.transitionToNext
                }
            val fitted = if (next != null) Timeline.fit(wanted, clip.durationMs, next.durationMs) else null
            val placed = if (clip.startMs != 0L) clip.withStartMs(0) as MainClip else clip
            if (placed.transitionToNext == fitted) placed else placed.withTransition(fitted)
        }
    val byId = fixed.associateBy { it.id }
    return withTrackClips(main.id, main.clips.map { byId[it.id] ?: it }).copy(transitionForAll = forAll)
}

internal val Clip.anchor: SpanAnchor?
    get() =
        when (this) {
            is OverlayClip -> anchor
            is AudioClip -> anchor
            else -> null
        }

private fun Project.normalizeAnchors(relocate: Boolean): Project {
    if (tracks.none { t -> t.clips.any { it.anchor != null } }) return this
    // Spans depend only on MAIN, which this step never changes: work each out once.
    val spans = SpanCache(this)
    val anchored = mutableListOf<Pair<TrackId, Clip>>()
    val newTracks =
        tracks.mapNotNull { track ->
            if (track.clips.none { it.anchor != null }) return@mapNotNull track
            val kept =
                track.clips.mapNotNull { clip ->
                    val anchor = clip.anchor ?: return@mapNotNull clip
                    val span = spans[anchor] ?: return@mapNotNull null
                    clip.following(span).also { anchored += track.id to it }
                }
            // Like any delete, a row left empty by a dropped clip goes too.
            if (kept.isEmpty() && track.isRemovable) null else track.copy(clips = kept.sortedBy { it.startMs })
        }
    val remaining = newTracks.map { it.id }.toSet()
    var project = copy(tracks = newTracks, stacking = stacking.filter { it in remaining })
    if (relocate) {
        for ((trackId, clip) in anchored) {
            if (project.track(trackId) != null) project = project.moveAsideFrom(trackId, clip)
        }
    }
    return project
}

/** [Project.anchorSpan] worked out once per distinct anchor. */
internal class SpanCache(
    private val project: Project,
) {
    private val spans = HashMap<SpanAnchor, Pair<Long, Long>?>()

    operator fun get(anchor: SpanAnchor): Pair<Long, Long>? =
        if (spans.containsKey(anchor)) spans[anchor] else project.anchorSpan(anchor).also { spans[anchor] = it }
}

/** The dragged sides of an anchored clip, as distances from its span's edges (cm-timeline-handles), start then end. */
internal val Clip.detachedSides: Pair<Long?, Long?>
    get() =
        when (this) {
            is OverlayClip -> detachedStartOffsetMs to detachedEndOffsetMs
            is AudioClip -> detachedStartOffsetMs to detachedEndOffsetMs
            else -> null to null
        }

/**
 * An anchored clip placed on [span], each detached side at its distance from that edge of the span. The closing
 * message instead takes the span's end ([pinnedToEnd]).
 */
internal fun Clip.following(span: Pair<Long, Long>): Clip {
    if (this is AudioClip && anchor == SpanAnchor.Ending) return pinnedToEnd(span.first, span.second)
    val (ds, de) = detachedSides
    if (ds == null && de == null) return respanned(span.first, span.second)
    val (start, end) = sidesOn(span, ds, de)
    return respanned(start, end)
}

/**
 * The closing message on a video from [videoStart] to [videoEnd] (cm-ending-audio): it ends with the video and plays
 * all of its sound before that, over the last items; a video shorter than its sound has it from the start, cut at the
 * end. It keeps no dragged side.
 */
internal fun AudioClip.pinnedToEnd(
    videoStart: Long,
    videoEnd: Long,
): AudioClip {
    val length = minOf(trimEndMs - trimStartMs, videoEnd - videoStart).coerceAtLeast(0L)
    return copy(startMs = videoEnd - length, durationMs = length, detachedStartOffsetMs = null, detachedEndOffsetMs = null)
}

/** The clip moved to [start] and stretched to [end] (capped at its media when it does not repeat). */
internal fun Clip.respanned(
    start: Long,
    end: Long,
): Clip {
    val span = end - start
    return when (this) {
        is OverlayClip -> copy(startMs = start, durationMs = if (repeat) span else minOf(span, onceMs))
        is AudioClip -> copy(startMs = start, durationMs = if (repeat) span else minOf(span, trimEndMs - trimStartMs))
        else -> this
    }
}

/** Moves every other clip on row [trackId] that overlaps [keep] to another row of the same type. */
private fun Project.moveAsideFrom(
    trackId: TrackId,
    keep: Clip,
): Project {
    val track = track(trackId)!!
    val keepOnly = track.copy(clips = listOf(keep))
    val inTheWay = track.clips.filter { it.id != keep.id && !keepOnly.isFree(it.startMs, it.endMs) }
    if (inTheWay.isEmpty()) return this
    var project = withTrackClips(trackId, track.clips - inTheWay.toSet())
    for (clip in inTheWay) {
        val p = project
        project = p.placeTimed(clip, preferred = null, role = track.audioRole, ids = { p.freshTrackId(clip.id).value }).first
    }
    return project
}

/** `row-<clip id>`, with `-2`, `-3`... when taken: a stable id for a row normalisation has to create. */
private fun Project.freshTrackId(forClip: ClipId): TrackId {
    val base = "row-" + forClip.value.take(MAX_BASE)
    var candidate = base
    var n = 1
    while (tracks.any { it.id.value == candidate }) candidate = "$base-${++n}"
    return TrackId(candidate)
}

private const val MAX_BASE = 54

private fun Project.normalizeFits(): Project =
    copy(tracks = tracks.map { track -> track.copy(clips = track.clips.map { it.withFittedAnimations().withFittedFades() }) })

/**
 * START and END animations shortened to fit the clip together. Each is first
 * capped at the clip; if together they are still too long, the longer one
 * gives way to the shorter, then both share the clip equally, and if even
 * that is under the minimum only the START animation is kept. The result
 * depends only on the clip, never on the order the animations were set.
 */
internal fun Clip.withFittedAnimations(): Clip {
    if (this is AudioClip || animations.isEmpty) return this
    val a = animations
    val d = durationMs
    var s =
        a.start
            ?.durationMs
            ?.coerceIn(Anim.MIN_MS, Anim.MAX_MS)
            ?.coerceAtMost(d)
    var e =
        a.end
            ?.durationMs
            ?.coerceIn(Anim.MIN_MS, Anim.MAX_MS)
            ?.coerceAtMost(d)
    if (s != null && e != null && s + e > d) {
        when {
            s <= e && d - s >= Anim.MIN_MS -> {
                e = d - s
            }

            e < s && d - e >= Anim.MIN_MS -> {
                s = d - e
            }

            d / 2 >= Anim.MIN_MS -> {
                s = d / 2
                e = d / 2
            }

            else -> {
                e = null
            }
        }
    }

    fun fit(
        anim: Anim?,
        length: Long?,
    ): Anim? =
        when {
            anim == null || length == null || length < Anim.MIN_MS -> null
            length == anim.durationMs -> anim
            else -> anim.copy(durationMs = length)
        }
    // Only a start animation repeats, and its wait stays in range (cm-more-animations): a damaged file is repaired, not refused.
    val start =
        fit(a.start, s)?.let { anim ->
            val r = anim.repeat ?: return@let anim
            val hold = r.holdMs.coerceIn(AnimRepeat.MIN_HOLD_MS, AnimRepeat.MAX_HOLD_MS)
            if (hold == r.holdMs) anim else anim.copy(repeat = AnimRepeat(hold))
        }
    val fitted =
        a.copy(
            start = start,
            end = fit(a.end, e)?.let { if (it.repeat == null) it else it.copy(repeat = null) },
            during = a.during?.let { if (it.repeat == null) it else it.copy(repeat = null) },
        )
    return if (fitted == a) this else withAnimations(fitted)
}

/** A sound's fades (a frame's sound's too) shortened, in proportion, to fit inside it together. */
internal fun Clip.withFittedFades(): Clip {
    val (fadeInMs, fadeOutMs) =
        when (this) {
            is AudioClip -> fadeInMs to fadeOutMs
            is OverlayClip -> fadeInMs to fadeOutMs
            else -> return this
        }
    if (durationMs <= 0 || fadeInMs + fadeOutMs <= durationMs) return this
    val total = fadeInMs + fadeOutMs
    val fadeIn = fadeInMs * durationMs / total
    val fadeOut = minOf(fadeOutMs, durationMs - fadeIn)
    return when (this) {
        is AudioClip -> copy(fadeInMs = fadeIn, fadeOutMs = fadeOut)
        is OverlayClip -> copy(fadeInMs = fadeIn, fadeOutMs = fadeOut)
    }
}
