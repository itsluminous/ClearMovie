package com.itsluminous.clearmovie.ui.editor.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.domain.waveform.SoundShape
import com.itsluminous.clearmovie.domain.waveform.WaveformPlan
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** The sound a sound item plays, for its waveform (cm-audio-waveform): the file that plays and how. */
@Immutable
data class RowSound(
    val media: MediaRef,
    val shape: SoundShape,
)

/**
 * Where the timeline gets a sound file's levels (cm-audio-waveform). [cached]
 * answers at once from memory (or null), so an item scrolled back into view
 * draws its waveform straight away; [load] reads them from the phone's cache
 * or works them out, off the main thread, and is null when the file can't be
 * read. [NONE] draws no waveform at all (the preset screens, tests).
 */
@Stable
interface WaveformSource {
    val enabled: Boolean get() = true

    fun cached(media: MediaRef): Peaks?

    suspend fun load(media: MediaRef): Peaks?

    companion object {
        val NONE: WaveformSource =
            object : WaveformSource {
                override val enabled: Boolean get() = false

                override fun cached(media: MediaRef): Peaks? = null

                override suspend fun load(media: MediaRef): Peaks? = null
            }
    }
}

/** The editor's waveform source; the timeline reads it, so no screen between them has to pass it on. */
val LocalWaveforms = staticCompositionLocalOf { WaveformSource.NONE }

/** A sound item's waveform, for tests: [waveState] says whether it is still being read, drawn, or has none. */
fun waveTag(id: ClipId) = "timeline_wave_${id.value}"

/** What a waveform shows: its levels are being read, are drawn, or the file has none (it can't be read). */
enum class WaveState { LOADING, READY, NONE }

private sealed interface Wave {
    data object Loading : Wave

    data class Ready(
        val media: MediaRef,
        val peaks: Peaks,
    ) : Wave

    data object Unreadable : Wave
}

/**
 * A sound item's waveform (cm-audio-waveform), drawn inside its item under
 * its icon and words: one thin bar every [BAR_STEP_DP], as tall as the sound
 * is loud where it is heard ([WaveformPlan]), on a hairline that shows where
 * it is silent. The bars are fixed to the item's sound, a whole number of
 * pixels apart, so they move with it without shimmering as the timeline
 * scrolls, and only the part laid out is drawn. Until the levels are read a
 * faint flat band shows instead; a file that can't be read shows nothing.
 *
 * [itemXDp] is the item's start on the row (dp, as drawn: while dragged,
 * with the drag); [boxLeftDp] where its laid-out box starts; [shownStartMs]
 * to [shownEndMs] its span as drawn (a handle being dragged), [startMs] its
 * start in the model.
 */
@Composable
internal fun SoundWave(
    id: ClipId,
    sound: RowSound,
    startMs: Long,
    shownStartMs: Long,
    shownEndMs: Long,
    itemXDp: Double,
    boxLeftDp: Double,
    msPerDp: Double,
    color: Color,
) {
    val source = LocalWaveforms.current
    if (!source.enabled) return
    val first = remember(sound.media, source) { source.cached(sound.media) }
    // Kept while another file is read for the item (a voice made for it): the old bars stay until the new ones come.
    val wave by produceState<Wave>(first?.let { Wave.Ready(sound.media, it) } ?: Wave.Loading, sound.media, source) {
        // Asked again even when the levels are in memory: the file may have changed since they were read. A file
        // that gives none is asked again a little later, a few times (a failure that may pass, such as a codec
        // busy with an export, is not remembered; one with no sound answers at once each time).
        // Bars already drawn for another file (the recording, before the voice made for it) are dropped: only this
        // file's levels are drawn, the placeholder meanwhile.
        if ((value as? Wave.Ready)?.media != sound.media) value = Wave.Loading
        for (attempt in 0..RETRIES) {
            val loaded = source.load(sound.media)
            if (loaded != null) {
                value = Wave.Ready(sound.media, loaded)
                return@produceState
            }
            // Gone, changed beyond reading, or failing for now: never the old bars; the placeholder while it is tried again.
            value = if (attempt < RETRIES) Wave.Loading else Wave.Unreadable
            if (attempt < RETRIES) delay(RETRY_MS * (attempt + 1))
        }
    }
    val state =
        when (wave) {
            Wave.Loading -> WaveState.LOADING
            is Wave.Ready -> WaveState.READY
            Wave.Unreadable -> WaveState.NONE
        }
    if (state == WaveState.NONE) return
    val shape = WaveformPlan.shownShape(sound.shape, startMs, shownStartMs)
    // The timeline time where the bars start: the file's own start for a sound played straight through (it stays
    // put while its start handle moves), the item's start for a repeated one.
    val anchorMs = if (shape.repeat) shownStartMs.toDouble() else (shownStartMs - shape.trimStartMs).toDouble()
    val d = LocalDensity.current.density
    val boxLeftPx = (boxLeftDp * d).roundToInt()
    val padPx = with(LocalDensity.current) { ITEM_PAD_DP.dp.roundToPx() }
    Canvas(
        Modifier
            .fillMaxSize()
            .padding(vertical = WAVE_INSET_DP.dp)
            .testTag(waveTag(id))
            .semantics { waveState = state },
    ) {
        val contentLeftPx = boxLeftPx + padPx
        val msPerPx = msPerDp / d
        val stepPx = maxOf(2, (BAR_STEP_DP * d).roundToInt())
        val barPx = maxOf(1, stepPx - maxOf(1, (BAR_GAP_DP * d).roundToInt()))
        val hair = maxOf(1f, (HAIRLINE_DP * d).roundToInt().toFloat())
        val mid = size.height / 2
        // The item's span in this canvas, whole pixels as the item itself is placed.
        val spanLeft = ((itemXDp * d).roundToInt() - contentLeftPx).toFloat().coerceAtLeast(0f)
        val spanRight =
            (((itemXDp + (shownEndMs - shownStartMs) / msPerDp) * d).roundToInt() - contentLeftPx).toFloat().coerceAtMost(size.width)
        if (spanRight <= spanLeft) return@Canvas
        val ready = wave as? Wave.Ready
        if (ready == null) {
            // Not read yet: a faint flat band, plainly not the sound itself.
            val h = size.height * PLACEHOLDER_HEIGHT
            drawRoundRect(
                color.copy(alpha = color.alpha * PLACEHOLDER_ALPHA),
                topLeft = Offset(spanLeft, mid - h / 2),
                size = Size(spanRight - spanLeft, h),
                cornerRadius = CornerRadius(h / 2),
            )
            return@Canvas
        }
        drawRect(color.copy(alpha = color.alpha * BASELINE_ALPHA), Offset(spanLeft, mid - hair / 2), Size(spanRight - spanLeft, hair))
        val originPx = ((itemXDp + (anchorMs - shownStartMs) / msPerDp) * d).roundToInt() - contentLeftPx
        val stepMs = stepPx * msPerPx
        val k0 = floor((spanLeft - originPx) / stepPx).toLong()
        val k1 = ceil((spanRight - originPx) / stepPx).toLong()
        for (k in k0..k1) {
            val left = originPx + k * stepPx.toFloat()
            val x1 = maxOf(left, spanLeft)
            val x2 = minOf(left + barPx, spanRight)
            if (x2 <= x1) continue
            val fromMs = anchorMs + k * stepMs
            val level = WaveformPlan.level(ready.peaks, shape, shownStartMs, shownEndMs, fromMs, fromMs + stepMs)
            if (level <= 0f) continue
            val h = maxOf(hair, (level * size.height).roundToInt().toFloat())
            drawRect(color, Offset(x1, mid - h / 2), Size(x2 - x1, h))
        }
    }
}

/** A waveform that could not be read is asked for again this many times, [RETRY_MS] apart and growing. */
private const val RETRIES = 3
private const val RETRY_MS = 20_000L

/** The item's own horizontal padding inside its laid-out box (TimedRowContent). */
private const val ITEM_PAD_DP = 1.0

/** Room above and below the bars inside the item. */
private const val WAVE_INSET_DP = 4.0

/** One bar every 3 dp: 2 dp of bar and 1 dp of gap. */
private const val BAR_STEP_DP = 3.0
private const val BAR_GAP_DP = 1.0
private const val HAIRLINE_DP = 0.5

/** The hairline is a little fainter than the bars; the placeholder fainter still, and a third of the height. */
private const val BASELINE_ALPHA = 0.7f
private const val PLACEHOLDER_ALPHA = 0.25f
private const val PLACEHOLDER_HEIGHT = 0.3f

/** Whether a waveform is still being read, drawn, or has none: for tests, never read aloud. */
val WaveStateKey = SemanticsPropertyKey<WaveState>("WaveState")
var SemanticsPropertyReceiver.waveState by WaveStateKey
