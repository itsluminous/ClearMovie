package com.itsluminous.clearmovie.domain.waveform

/**
 * Builds [Peaks] from decoded sound as it comes (cm-audio-waveform), keeping
 * only the levels: a running sum of squares for the bucket being filled and
 * one byte per bucket already done, so an hour-long file never holds more
 * than its 360 KB of levels. Feed each decoded buffer with its presentation
 * time ([add]); a buffer that starts later than the last one ended leaves
 * the buckets between silent, as the file plays them.
 */
class PeaksBuilder(
    sampleRate: Int,
    channels: Int,
    private val bucketUs: Int = Peaks.BUCKET_US,
) {
    init {
        require(sampleRate in 8000..192_000 && channels in 1..8) { "unsupported audio format" }
    }

    private var rate = sampleRate
    private var channels = channels
    private var levels = ByteArray(INITIAL)
    private var count = 0

    /** The bucket being filled, its sum of squares and samples. */
    private var bucket = 0L
    private var sum = 0.0
    private var samples = 0

    /** Samples read per channel since the time last set by a buffer's own time. */
    private var framesSinceStamp = 0L
    private var stampUs = 0L

    /** The decoder's sample rate changed (a new output format): later buffers are timed at [sampleRate]. */
    fun setRate(sampleRate: Int) = setFormat(sampleRate, channels)

    /** The decoder's output changed: later buffers have [channels] channels and are timed at [sampleRate]. */
    fun setFormat(
        sampleRate: Int,
        channels: Int,
    ) {
        require(sampleRate in 8000..192_000 && channels in 1..8) { "unsupported audio format" }
        stampUs += framesSinceStamp * 1_000_000 / rate
        framesSinceStamp = 0
        rate = sampleRate
        this.channels = channels
    }

    /**
     * Adds [count] interleaved samples in -1..1 from [data], the first of
     * them at [ptsUs] of the file (a negative time, the decoder's priming,
     * is dropped). Samples past [Peaks.MAX_BUCKETS] are ignored.
     */
    fun add(
        data: FloatArray,
        count: Int,
        ptsUs: Long,
    ) = addFrames(count / channels, ptsUs) { from, to ->
        var s = 0.0
        for (i in from * channels until to * channels) {
            val x = data[i].toDouble()
            s += x * x
        }
        s
    }

    /** As [add], for 16-bit samples (a decoder's usual output), read without turning each into a float first. */
    fun addPcm16(
        data: ShortArray,
        count: Int,
        ptsUs: Long,
    ) = addFrames(count / channels, ptsUs) { from, to ->
        var s = 0L
        for (i in from * channels until to * channels) {
            val x = data[i].toInt()
            s += x * x
        }
        s * PCM16_SCALE
    }

    /**
     * Adds [frames] frames starting at [ptsUs], a bucket's worth at a time:
     * [squares] gives the sum of squares of frames `from until to` of the
     * buffer, so the time is worked out once per bucket, not per sample.
     */
    private inline fun addFrames(
        frames: Int,
        ptsUs: Long,
        squares: (Int, Int) -> Double,
    ) {
        // A buffer's own time wins over counting, unless it is a little behind (a decoder's rounding).
        val counted = stampUs + framesSinceStamp * 1_000_000 / rate
        if (ptsUs > counted + bucketUs || ptsUs < counted - bucketUs) {
            stampUs = ptsUs
            framesSinceStamp = 0
        }
        var f = 0
        while (f < frames) {
            val atUs = stampUs + framesSinceStamp * 1_000_000 / rate
            if (atUs < 0) {
                // Before the file's start: skip to the frame at 0.
                val zero = ceilDiv(-stampUs * rate, 1_000_000) - framesSinceStamp
                val skip = zero.coerceIn(1, (frames - f).toLong()).toInt()
                framesSinceStamp += skip
                f += skip
                continue
            }
            val b = atUs / bucketUs
            if (b != bucket) moveTo(b)
            // Up to the first frame of the next bucket.
            val next = ceilDiv(((b + 1) * bucketUs - stampUs) * rate, 1_000_000) - framesSinceStamp
            val n = next.coerceIn(1, (frames - f).toLong()).toInt()
            sum += squares(f, f + n)
            samples += n * channels
            framesSinceStamp += n
            f += n
        }
    }

    private fun moveTo(next: Long) {
        if (next < bucket) {
            // Back in time (a decoder's odd stamp): carry on in the current bucket.
            return
        }
        flush()
        bucket = next
    }

    /** Closes the current bucket and leaves any skipped ones silent. */
    private fun flush() {
        if (bucket >= Peaks.MAX_BUCKETS) return
        val index = bucket.toInt()
        ensure(index + 1)
        val db = if (samples > 0) Peaks.dbOfMeanSquare(sum / samples) else Peaks.SILENT_DB
        levels[index] = Peaks.quantize(db)
        if (index + 1 > count) count = index + 1
        sum = 0.0
        samples = 0
    }

    private fun ensure(size: Int) {
        if (size <= levels.size) return
        var n = levels.size
        while (n < size) n = minOf(n * 2, Peaks.MAX_BUCKETS)
        levels = levels.copyOf(n)
    }

    /** The levels so far, the bucket being filled included; null when no sound was added. */
    fun build(): Peaks? {
        if (samples > 0) flush()
        if (count == 0) return null
        return Peaks(bucketUs, levels.copyOf(count))
    }

    private companion object {
        /** A minute of buckets to start with; grown by doubling. */
        const val INITIAL = 6000

        /** A 16-bit sample's square in units of full scale. */
        const val PCM16_SCALE = 1.0 / (32768.0 * 32768.0)

        fun ceilDiv(
            a: Long,
            b: Long,
        ): Long = Math.floorDiv(a + b - 1, b)
    }
}
