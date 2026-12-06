package com.itsluminous.clearmovie.ui.editor.timeline

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.CardClip
import com.itsluminous.clearmovie.domain.model.EndingClip
import com.itsluminous.clearmovie.domain.model.EndingKind
import com.itsluminous.clearmovie.domain.model.IntroClip
import com.itsluminous.clearmovie.domain.model.MainClip
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.VideoClip
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Which pictures a thumbnail strip shows (ARCHITECTURE section 11.7):
 * one per cell, at the file time under the cell's middle. The zoom is
 * rounded to whole steps of [BUCKET_RATIO] so a small change reuses the same
 * pictures, and at most [MAX_FRAMES] distinct pictures are asked for per item.
 */
object ThumbPlan {
    const val BUCKET_RATIO = 1.5
    const val MAX_FRAMES = 16
    const val MAX_CELLS = 64
    const val SETTLE_MS = 150L

    fun bucketOf(msPerDp: Double): Int = (ln(msPerDp) / ln(BUCKET_RATIO)).roundToInt()

    fun msPerDpOf(bucket: Int): Double = BUCKET_RATIO.pow(bucket)

    /**
     * How many pictures across [widthDp]: the nearest whole number of [cellDp] cells, each then stretched or
     * shrunk a little to fill it, so a photo a little wider than one cell is one picture, not one and a sliver of
     * a second (a 3 s photo at the editor's opening zoom, cm-timeline-default-zoom).
     */
    fun cells(
        widthDp: Double,
        cellDp: Double,
    ): Int = (widthDp / cellDp).roundToInt().coerceIn(1, MAX_CELLS)

    /**
     * The file time (ms) each cell shows; photos and cards have one picture (0). [cellDp] is the width each cell
     * is drawn at (the item's width over [cells]), so the cells span the whole item even when [MAX_CELLS] makes
     * them wider than planned (a long video).
     */
    fun frameTimes(
        clip: MainClip,
        cells: Int,
        cellDp: Double,
        msPerDp: Double,
    ): List<Long> {
        val window = window(clip, cellDp, msPerDp) ?: return List(cells) { 0L }
        val from = window.fromMs
        val length = window.toMs - from
        val speed = window.speed
        val loops = (clip as? VideoClip)?.loops ?: 1
        val loopTimeline = clip.durationMs.toDouble() / loops
        val quantum = window.stepMs
        return List(cells) { i ->
            val timeline = ((i + 0.5) * cellDp * msPerDp) % loopTimeline
            val source = (timeline * speed).coerceIn(0.0, length - 1.0)
            val q = floor(source / quantum) * quantum + quantum / 2
            from + q.coerceAtMost(length - 1.0).toLong()
        }
    }

    /**
     * The part of its file a strip's pictures come from ([fromMs] up to [toMs], file time), the item's [speed],
     * and the file time one picture stands for at this zoom ([stepMs]: one cell, at least 100 ms, and long enough
     * for at most [MAX_FRAMES] pictures). Null for a photo, a card or a spoken ending, which show one picture.
     */
    data class Window(
        val fromMs: Long,
        val toMs: Long,
        val speed: Double,
        val stepMs: Double,
    )

    fun window(
        clip: MainClip,
        cellDp: Double,
        msPerDp: Double,
    ): Window? {
        val (from, to, speed) =
            when (clip) {
                is VideoClip -> Triple(clip.trimStartMs, clip.trimEndMs, clip.speed.numerator.toDouble() / clip.speed.denominator)
                is IntroClip -> Triple(0L, clip.durationMs, 1.0)
                is EndingClip -> if (clip.kind == EndingKind.VIDEO) Triple(0L, clip.durationMs, 1.0) else return null
                else -> return null
            }
        val length = (to - from).coerceAtLeast(1)
        return Window(from, from + length, speed, maxOf(100.0, cellDp * msPerDp * speed, length.toDouble() / MAX_FRAMES))
    }

    /**
     * The loaded picture a cell planned for file time [target] shows (cm-trim-thumb-delay): its own, or else
     * the one nearest it within half a step and inside the part of the file shown, which is as close as a picture
     * planned for it would be. So a trim, which moves every cell's time a little, keeps the pictures of the part
     * still shown and asks only for the cells that now show a part no picture was loaded for. Null when the cell
     * needs a picture of its own.
     */
    fun reuse(
        target: Long,
        window: Window?,
        loaded: Collection<Long>,
    ): Long? {
        if (target in loaded) return target
        if (window == null) return null
        val half = window.stepMs / 2
        return loaded
            .filter { it >= window.fromMs && it < window.toMs && abs(it - target) < half }
            .minByOrNull { abs(it - target) }
    }
}

/**
 * An item's pictures across its tile. While a pinch is under way the
 * pictures already loaded (for the previous zoom) are drawn stretched; once
 * the zoom has held still for [ThumbPlan.SETTLE_MS] the strip asks for the
 * pictures of the new zoom.
 *
 * The pictures loaded belong to the item and its file, not to its other
 * settings, so a trim, a new length or speed, or the items before it moving
 * never blank the tile (cm-trim-thumb-delay). Each cell keeps a loaded
 * picture close enough to its time ([ThumbPlan.reuse]); one that has none
 * shows the nearest loaded picture until its own arrives. After a trim the
 * strip asks for those once the item has held still for
 * [ThumbPlan.SETTLE_MS], since a trim handle moves it on every frame.
 */
@Composable
fun ThumbStripContent(
    clip: MainClip,
    widthDp: Double,
    msPerDp: Double,
    thumbnail: ThumbSource,
    modifier: Modifier,
    pool: StripPool? = null,
) {
    if (clip is CardClip) {
        CardThumb(clip, modifier)
        return
    }
    BoxWithConstraints(modifier) {
        val cellDp = (maxHeight.value * 4.0 / 3).coerceAtLeast(32.0)
        val bucket = ThumbPlan.bucketOf(msPerDp)
        var settled by remember(clip.id) { mutableStateOf(bucket) }
        // The scale itself when the zoom settled: the number of pictures follows the width the item is drawn at,
        // not its zoom step's (a step spans 1.5 times), or a 3 s photo at the opening zoom on a phone held
        // sideways would be planned 117 dp wide and drawn as two half pictures.
        val latestMsPerDp by rememberUpdatedState(msPerDp)
        var settledScale by remember(clip.id) { mutableStateOf(msPerDp) }
        // Settled again when the live width would take another number of pictures, even within one zoom step (a
        // pinch that ends in the step it started in); a photo's pictures are all the same one, so this loads nothing.
        val liveCells = ThumbPlan.cells(clip.durationMs / msPerDp, cellDp)
        LaunchedEffect(bucket, liveCells) {
            delay(ThumbPlan.SETTLE_MS)
            settled = bucket
            settledScale = latestMsPerDp
        }
        // Planned for the settled zoom only, so a pinch in progress asks for nothing new: the
        // cells are stretched to the live width until the zoom holds still.
        val settledMsPerDp = ThumbPlan.msPerDpOf(settled)
        val cells = ThumbPlan.cells(clip.durationMs / settledScale, cellDp)
        // Each cell's time from the width it is drawn at: past MAX_CELLS a cell is wider than planned, and a long
        // video's last cells would otherwise show pictures from its first part.
        val drawnCellDp = clip.durationMs / settledMsPerDp / cells
        val times = remember(clip, cells, settled) { ThumbPlan.frameTimes(clip, cells, drawnCellDp, settledMsPerDp) }
        val window = remember(clip, cells, settled) { ThumbPlan.window(clip, drawnCellDp, settledMsPerDp) }
        val media = clip.stripMedia()
        // A new strip (a split's second part, a duplicate, a deleted item brought back) starts from the pictures
        // already loaded for its file, so it never starts blank.
        val loaded =
            remember(clip.id, media) {
                mutableStateMapOf<Long, Bitmap>().apply { if (media != null) pool?.seed(media, times, window, this) }
            }
        // The part of the file the pictures were last asked for (not state: nothing is drawn from it).
        val askedFor = remember(clip.id, media) { arrayOfNulls<LongRange>(1) }
        // The item as it is when a picture is asked for (its file never changes under this strip), and the plan
        // as it is when an effect ends: one cancelled while a picture decoded ends after the next has started.
        val latestClip by rememberUpdatedState(clip)
        val latestTimes by rememberUpdatedState(times)
        val latestWindow by rememberUpdatedState(window)
        LaunchedEffect(clip.id, media, times, window) {
            val range = window?.let { it.fromMs until it.toMs }
            // After a trim the strip waits for the item to hold still: a trim handle changes the times on every
            // frame, and each start over would leave the picture being decoded unused. A new zoom has waited already.
            if (askedFor[0] != null && askedFor[0] != range) delay(ThumbPlan.SETTLE_MS)
            askedFor[0] = range
            try {
                for (t in times.distinct()) {
                    if (ThumbPlan.reuse(t, window, loaded.keys) == null) {
                        thumbnail(latestClip, t)?.let {
                            loaded[t] = it
                            if (media != null) pool?.put(media, t, it)
                        }
                    }
                }
            } finally {
                // Only the pictures the cells draw now are kept, also when the item changed again before all came
                // (the loader's own cache holds recent ones).
                loaded.keys.retainAll(drawnTimes(latestTimes, latestWindow, loaded.keys).filterNotNull().toSet())
            }
        }
        val plan = "$settled:$cells"
        val drawn by remember(loaded, times, window) { derivedStateOf { drawnTimes(times, window, loaded.keys) } }
        Row(
            Modifier.fillMaxSize().semantics {
                thumbPlan = plan
                thumbDrawn = drawn
            },
        ) {
            val cellWidth = (widthDp / cells).coerceAtLeast(1.0)
            for (i in 0 until cells) {
                val bitmap = drawn[i]?.let { loaded[it] }
                Box(Modifier.width(cellWidth.dp).fillMaxHeight()) {
                    if (bitmap != null) {
                        Image(
                            bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The pictures the timeline's strips have loaded lately, by file (cm-trim-thumb-delay): a new strip for a file
 * already shown fills its cells from here before it asks for any. At most [capacity] pictures, the least lately
 * used dropped first. They are the loader's own pictures, but the two drop theirs on their own, so the pool can
 * hold up to [capacity] pictures the loader no longer does (about 7 MB at the strips' size). Main thread only:
 * the strips use it from composition and from their effects, which resume on the main thread.
 */
class StripPool(
    private val capacity: Int = CAPACITY,
) {
    private val pictures = LinkedHashMap<Pair<MediaRef, Long>, Bitmap>(capacity, 0.75f, true)

    fun put(
        media: MediaRef,
        ms: Long,
        bitmap: Bitmap,
    ) {
        pictures[media to ms] = bitmap
        while (pictures.size > capacity) pictures.remove(pictures.keys.first())
    }

    /** Puts into [into] the pooled picture each of [times] would reuse ([ThumbPlan.reuse]) for [media]. */
    fun seed(
        media: MediaRef,
        times: List<Long>,
        window: ThumbPlan.Window?,
        into: MutableMap<Long, Bitmap>,
    ) {
        val pooled = pictures.keys.filter { it.first == media }.map { it.second }
        if (pooled.isEmpty()) return
        for (t in times.distinct()) {
            val at = ThumbPlan.reuse(t, window, pooled) ?: continue
            pictures[media to at]?.let { into[at] = it }
        }
    }

    companion object {
        /** As many as the editor's strip loader keeps. */
        const val CAPACITY = 96
    }
}

/** The file a strip's pictures come from; null for a card, which has none. */
private fun MainClip.stripMedia(): MediaRef? =
    when (this) {
        is MediaClip -> media
        is IntroClip -> media
        is EndingClip -> media
        else -> null
    }

/** The file time of the picture each cell draws: its own or a reused one, else the nearest loaded one. */
private fun drawnTimes(
    times: List<Long>,
    window: ThumbPlan.Window?,
    loaded: Collection<Long>,
): List<Long?> = times.map { t -> ThumbPlan.reuse(t, window, loaded) ?: nearestTime(loaded, t, window) }

/**
 * The time of the loaded picture nearest [t], from the part of the file shown when there is one there: the
 * picture drawn until the cell's own arrives (a coarser zoom's, or, when none is inside, one a trim has just cut
 * off, which is still the closest likeness of that part).
 */
private fun nearestTime(
    loaded: Collection<Long>,
    t: Long,
    window: ThumbPlan.Window?,
): Long? {
    val inside = window?.let { w -> loaded.filter { it >= w.fromMs && it < w.toMs } }.orEmpty()
    return inside.ifEmpty { loaded }.minByOrNull { abs(it - t) }
}

@Composable
private fun CardThumb(
    clip: CardClip,
    modifier: Modifier,
) {
    val colour = Color(clip.color.argb.toInt())
    val textColour = if (colour.luminance() > 0.5f) Color.Black else Color.White
    Box(modifier.background(colour), contentAlignment = Alignment.Center) {
        val text = clip.text
        if (!text.isNullOrBlank()) {
            Text(
                text,
                color = textColour,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                // Read as part of the item's description (TalkBack reads a description, not merged text).
                modifier = Modifier.padding(horizontal = 6.dp).clearAndSetSemantics { },
            )
        }
    }
}

/** The zoom step and cell count a strip is drawn for ("bucket:cells"): for tests, never read aloud. */
val ThumbPlanKey = SemanticsPropertyKey<String>("ThumbPlan")
var SemanticsPropertyReceiver.thumbPlan by ThumbPlanKey

/**
 * The file time of the picture each cell of a strip draws, null where it draws none and the tile's own colour
 * shows: for tests, never read aloud.
 */
val ThumbDrawnKey = SemanticsPropertyKey<List<Long?>>("ThumbDrawn")
var SemanticsPropertyReceiver.thumbDrawn by ThumbDrawnKey
