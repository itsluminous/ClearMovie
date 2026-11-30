package com.itsluminous.clearmovie.domain.waveform

import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * A sound file's level over its time (cm-audio-waveform), for the waveform
 * drawn on its items: one level per [bucketUs] of the file, the RMS of every
 * sample in it on every channel, in dBFS, stored as one byte each ([quantize]).
 * An hour of sound at the 10 ms buckets the app uses is 360 000 bytes, and the
 * same again for the [maxDb] lookup table, so a long song stays small.
 *
 * Pure Kotlin, so it is tested on the JVM.
 */
class Peaks(
    val bucketUs: Int,
    private val levels: ByteArray,
) {
    init {
        require(bucketUs in MIN_BUCKET_US..MAX_BUCKET_US) { "Bad bucket length" }
        require(levels.size <= MAX_BUCKETS) { "Too many buckets" }
    }

    /** How many buckets there are. */
    val size: Int get() = levels.size

    /** The time the levels cover. */
    val durationUs: Long get() = levels.size.toLong() * bucketUs

    /** The bytes as stored, for writing the cache. */
    fun bytes(): ByteArray = levels.copyOf()

    /** Bucket [i]'s level in dBFS ([SILENT_DB] for silence). */
    fun dbAt(i: Int): Double = dbOf(levels[i])

    /**
     * Each level [k] (k >= 1) of the table holds the loudest byte of 2^k
     * buckets, so the loudest stretch of any range is read in about 2 log2(n)
     * steps however long it is: an hour-long song at Fit all costs no more to
     * draw than a short voice clip.
     */
    private val table: List<ByteArray> by lazy {
        val out = ArrayList<ByteArray>()
        out += levels
        var prev = levels
        while (prev.size > 1) {
            val next = ByteArray(prev.size / 2) { i -> maxByte(prev[2 * i], prev[2 * i + 1]) }
            out += next
            prev = next
        }
        out
    }

    /**
     * The loudest level (dBFS) between [fromUs] and [toUs] of the file, or
     * [SILENT_DB] for a range outside it (the file ends earlier than its
     * item says, or the range is empty). A bucket counts when the range
     * touches any of it.
     */
    fun maxDb(
        fromUs: Long,
        toUs: Long,
    ): Double {
        if (toUs <= fromUs || levels.isEmpty()) return SILENT_DB
        val a = (fromUs.coerceAtLeast(0) / bucketUs).coerceAtMost(levels.size.toLong()).toInt()
        val b = ((toUs + bucketUs - 1) / bucketUs).coerceIn(0, levels.size.toLong()).toInt()
        if (b <= a) return SILENT_DB
        return dbOf(maxBucket(a, b))
    }

    /** The loudest byte of buckets [from] until [to], by the largest aligned blocks the table has. */
    private fun maxBucket(
        from: Int,
        to: Int,
    ): Byte {
        val t = table
        var best = 0
        var i = from
        while (i < to) {
            var k = 0
            // The largest block that starts at i, is aligned to its size and ends by [to].
            while (k + 1 < t.size && i % (2 shl k) == 0 && i + (2 shl k) <= to && (i shr (k + 1)) < t[k + 1].size) k++
            val v = t[k][i shr k].toInt() and 0xFF
            if (v > best) best = v
            i += 1 shl k
        }
        return best.toByte()
    }

    companion object {
        /** At or below this a bucket is silent (byte 0). */
        const val SILENT_DB = -100.0

        /** The bucket length the app uses: 10 ms, about a third of a bar at the timeline's closest zoom. */
        const val BUCKET_US = 10_000

        const val MIN_BUCKET_US = 1_000
        const val MAX_BUCKET_US = 1_000_000

        /** At most 24 hours (the longest file the app takes) of 10 ms buckets. */
        const val MAX_BUCKETS = 24 * 60 * 60 * 100

        private const val STEPS_PER_DB = 2.55

        /** [db] (dBFS) as one byte: 0 is silence, 255 is 0 dBFS or louder, about 0.4 dB a step. */
        fun quantize(db: Double): Byte {
            if (db.isNaN() || db <= SILENT_DB) return 0
            return ((db - SILENT_DB) * STEPS_PER_DB).roundToInt().coerceIn(0, 255).toByte()
        }

        /** The dBFS of byte [b]. */
        fun dbOf(b: Byte): Double {
            val v = b.toInt() and 0xFF
            return if (v == 0) SILENT_DB else SILENT_DB + v / STEPS_PER_DB
        }

        /** The dBFS of a mean square [meanSquare] of samples in -1..1. */
        fun dbOfMeanSquare(meanSquare: Double): Double = if (meanSquare <= 0.0) SILENT_DB else 10 * log10(meanSquare)

        private fun maxByte(
            a: Byte,
            b: Byte,
        ): Byte = if ((a.toInt() and 0xFF) >= (b.toInt() and 0xFF)) a else b
    }
}
