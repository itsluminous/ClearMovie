package com.itsluminous.clearmovie.domain.waveform

import com.itsluminous.clearmovie.domain.model.Speed
import kotlin.math.log10

/**
 * What a sound item plays, for its waveform (cm-audio-waveform): the part of
 * its file ([trimStartMs] to [trimEndMs], repeated with [repeat]) and the
 * item's own [volumeDb] and fades, as the export applies them. The file is
 * the one that plays (the voice made for a voice item, when it has one). A
 * frame's sound (cm-frame-item-controls) also has its [speed] and, repeating,
 * where in its part it starts ([phaseMs], file ms).
 */
data class SoundShape(
    val trimStartMs: Long,
    val trimEndMs: Long,
    val repeat: Boolean,
    val volumeDb: Double,
    val fadeInMs: Long,
    val fadeOutMs: Long,
    val speed: Speed = Speed.X1,
    val phaseMs: Long = 0,
)

/** File ms played per ms of the item, at its speed. */
private val SoundShape.rate: Double get() = speed.numerator.toDouble() / speed.denominator

/**
 * The level of each bar of a sound item's waveform (cm-audio-waveform). A
 * bar covers a stretch of the timeline; its level is the loudest bucket of
 * the file under that stretch, as heard: plus the item's volume and its
 * fade at the bar's middle (the export's fades rise and fall in amplitude,
 * so the same curve is used). Heights go from silent at [FLOOR_DB] to full
 * at 0 dBFS on a decibel scale, which is how loudness is heard: a quiet part
 * is drawn small but seen, silence flat. Pure, so it is tested on the JVM.
 */
object WaveformPlan {
    /** How long a repeated sound fades out before each join, and back in after it (RenderPlanBuilder.REPEAT_FADE_US). */
    const val REPEAT_DIP_MS = 2000.0

    /** At or below this, heard, a bar is flat. */
    const val FLOOR_DB = -50.0

    /**
     * The height (0 flat .. 1 full) of the bar covering timeline [fromMs] to
     * [toMs] of an item spanning [startMs] to [endMs] with [shape], or 0 for
     * a bar outside the item.
     */
    fun level(
        peaks: Peaks,
        shape: SoundShape,
        startMs: Long,
        endMs: Long,
        fromMs: Double,
        toMs: Double,
    ): Float {
        val a = maxOf(fromMs, startMs.toDouble())
        val b = minOf(toMs, endMs.toDouble())
        if (b <= a) return 0f
        val o1 = a - startMs
        val o2 = b - startMs
        val raw = rawDb(peaks, shape, o1, o2)
        if (raw <= Peaks.SILENT_DB) return 0f
        val length = (endMs - startMs).toDouble()
        // The fades at the bar's middle; a repeat's dip at the bar's point farthest from the join, so a wide bar
        // over a join (Fit all) still shows the sound on either side of it.
        val heard = raw + shape.volumeDb + fadeDb(shape, (o1 + o2) / 2, length, dipFrom = o1, dipTo = o2)
        return heightOf(heard)
    }

    /**
     * [shape] while its item's start is drawn at [shownStartMs] instead of
     * [startMs] (its start handle being dragged): an item played straight
     * through keeps its sound where it is in time, so its file starts that
     * much later (as the model's resize does); a repeated one starts its range
     * at the new start.
     */
    fun shownShape(
        shape: SoundShape,
        startMs: Long,
        shownStartMs: Long,
    ): SoundShape =
        if (shape.repeat || shownStartMs == startMs) {
            shape
        } else {
            shape.copy(trimStartMs = (shape.trimStartMs + ((shownStartMs - startMs) * shape.rate).toLong()).coerceAtLeast(0))
        }

    /** The height for a heard level [db] (dBFS). */
    fun heightOf(db: Double): Float = ((db - FLOOR_DB) / -FLOOR_DB).coerceIn(0.0, 1.0).toFloat()

    /** The loudest level of the file under item time [o1] to [o2] (ms from the item's start). */
    private fun rawDb(
        peaks: Peaks,
        shape: SoundShape,
        o1: Double,
        o2: Double,
    ): Double {
        val trim = shape.trimStartMs.toDouble()
        // Item time as file time from the part's start, at its speed (and where a repeating frame starts in its part).
        val f1 = shape.phaseMs + o1 * shape.rate
        val f2 = shape.phaseMs + o2 * shape.rate
        // Played straight through: the item's length decides how much (a handle being dragged past the old end too).
        if (!shape.repeat) return peaks.maxDb(us(trim + f1), us(trim + f2))
        val range = (shape.trimEndMs - shape.trimStartMs).toDouble()
        if (range <= 0) return Peaks.SILENT_DB
        // A repeated range: the bar may cross a join, so it reads the end of one copy and the start of the next.
        if (f2 - f1 >= range) return peaks.maxDb(us(trim), us(trim + range))
        val s1 = f1 % range
        val s2 = s1 + (f2 - f1)
        return if (s2 <= range) {
            peaks.maxDb(us(trim + s1), us(trim + s2))
        } else {
            maxOf(peaks.maxDb(us(trim + s1), us(trim + range)), peaks.maxDb(us(trim), us(trim + s2 - range)))
        }
    }

    /** The fades' gain (dB, 0 or less) at [atMs] into an item [lengthMs] long. */
    internal fun fadeDb(
        shape: SoundShape,
        atMs: Double,
        lengthMs: Double,
        dipFrom: Double = atMs,
        dipTo: Double = atMs,
    ): Double {
        var amp = 1.0
        val fadeIn = minOf(shape.fadeInMs.toDouble(), lengthMs)
        val fadeOut = minOf(shape.fadeOutMs.toDouble(), lengthMs)
        if (fadeIn > 0 && atMs < fadeIn) amp *= (atMs / fadeIn).coerceIn(0.0, 1.0)
        if (fadeOut > 0 && atMs > lengthMs - fadeOut) amp *= ((lengthMs - atMs) / fadeOut).coerceIn(0.0, 1.0)
        // A repeated range dips to silence at each join, out and back in, as the export plays it: the first join where
        // the part first ends (sooner when it starts part way in), then one each pass.
        val pass = (shape.trimEndMs - shape.trimStartMs) / shape.rate
        val first = (shape.trimEndMs - shape.trimStartMs - shape.phaseMs) / shape.rate
        if (shape.repeat && pass > 0 && first < lengthMs) {
            val half = minOf(REPEAT_DIP_MS, pass / 4)
            val k = Math.round((atMs - first) / pass)
            val join = first + k * pass
            if (k >= 0 && join < lengthMs && half > 0) {
                val far = maxOf(kotlin.math.abs(dipFrom - join), kotlin.math.abs(dipTo - join))
                amp *= (far / half).coerceIn(0.0, 1.0)
            }
        }
        return if (amp <= 0.0) Peaks.SILENT_DB else 20 * log10(amp)
    }

    private fun us(ms: Double): Long = (ms * 1000).toLong()
}
