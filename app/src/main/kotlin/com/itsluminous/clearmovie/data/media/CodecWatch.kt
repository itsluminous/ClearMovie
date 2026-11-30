package com.itsluminous.clearmovie.data.media

/**
 * Ends a `MediaCodec` loop whose codec stops making progress, so a decode or
 * encode can never wait forever. Progress is an input buffer handed out and
 * queued, or an output buffer (or a new output format) returned. [check]
 * throws [CodecStalledException] once there has been none for [stallNs], or
 * once the whole loop has run longer than [totalNs].
 *
 * Both count only the time the loop was running: a gap between two calls
 * longer than [MAX_GAP_NS] (the app frozen in the background, a debugger, a
 * starved thread) counts as [MAX_GAP_NS], so a working decode is never cut
 * off by time it did not get. The price: a codec whose calls block instead
 * of timing out still ends, but after `stallNs / MAX_GAP_NS + 1` checks (6
 * for the default), however long each loop turn blocks; and a loop whose
 * turns each take longer than [MAX_GAP_NS] reaches [totalNs] later than the
 * clock says.
 *
 * This bounds polling loops only: a native codec call that itself never
 * returns is not ended by it.
 */
internal class CodecWatch(
    private val stallNs: Long = STALL_NS,
    private val totalNs: Long = Long.MAX_VALUE,
    private val clock: () -> Long = System::nanoTime,
) {
    private var lastTickNs = clock()
    private var activeNs = 0L
    private var progressAtNs = 0L

    /** The codec took an input buffer or gave an output buffer. */
    fun progressed() {
        tick()
        progressAtNs = activeNs
    }

    /** Throws [CodecStalledException] when the codec stalled or the loop ran out of time. */
    fun check() {
        tick()
        val idle = activeNs - progressAtNs
        if (idle > stallNs) throw CodecStalledException("no progress for ${idle / NS_PER_MS} ms")
        if (activeNs > totalNs) throw CodecStalledException("still running after ${totalNs / NS_PER_MS} ms", totalTime = true)
    }

    private fun tick() {
        val now = clock()
        activeNs += (now - lastTickNs).coerceIn(0, MAX_GAP_NS)
        lastTickNs = now
    }

    companion object {
        /**
         * 10 s without any buffer moving. A working codec moves one every few
         * milliseconds (each poll waits 10 ms), so only a broken one gets here.
         */
        const val STALL_NS = 10_000_000_000L

        /** The most one gap between calls counts: a poll takes milliseconds, so a longer gap is time the loop was not running. */
        const val MAX_GAP_NS = 2_000_000_000L
        private const val NS_PER_MS = 1_000_000L
    }
}

/** A codec stopped making progress, or a loop ran out of time; an [IllegalStateException], as the platform's codec errors are. */
internal class CodecStalledException(
    message: String,
    /** The loop ran out of time, as opposed to its codec making no progress. */
    val totalTime: Boolean = false,
) : IllegalStateException(message)
