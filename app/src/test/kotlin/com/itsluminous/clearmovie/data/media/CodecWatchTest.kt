package com.itsluminous.clearmovie.data.media

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class CodecWatchTest {
    private var now = 0L
    private val stall = 10_000_000_000L

    @Test
    fun `a codec that keeps moving buffers is never stopped`() {
        val watch = CodecWatch(stallNs = stall, clock = { now })
        repeat(10_000) {
            now += 50_000_000
            watch.progressed()
            watch.check()
        }
        assertThat(now).isGreaterThan(stall * 40)
    }

    /** Polls every 10 ms for [ns], as a loop waiting on its codec does. */
    private fun poll(
        watch: CodecWatch,
        ns: Long,
    ) {
        val end = now + ns
        while (now < end) {
            now = minOf(end, now + 10_000_000)
            watch.check()
        }
    }

    @Test
    fun `no progress for the stall time stops the loop`() {
        val watch = CodecWatch(stallNs = stall, clock = { now })
        poll(watch, stall)
        now += 1
        val e = assertThrows(CodecStalledException::class.java) { watch.check() }
        assertThat(e).hasMessageThat().contains("no progress for 10000 ms")
    }

    @Test
    fun `the stall time counts from the last progress`() {
        val watch = CodecWatch(stallNs = stall, clock = { now })
        poll(watch, stall - 1)
        watch.progressed()
        poll(watch, stall)
        now += 1
        assertThrows(CodecStalledException::class.java) { watch.check() }
    }

    @Test
    fun `a loop that keeps going past its total time is stopped though it moves`() {
        val total = 60_000_000_000L
        val watch = CodecWatch(stallNs = stall, totalNs = total, clock = { now })
        while (now < total) {
            now += 1_000_000_000
            watch.progressed()
            watch.check()
        }
        now += 1
        watch.progressed()
        val e = assertThrows(CodecStalledException::class.java) { watch.check() }
        assertThat(e).hasMessageThat().contains("still running after 60000 ms")
    }

    @Test
    fun `time the loop did not run, the app frozen in the background, never counts as a stall`() {
        val watch = CodecWatch(stallNs = stall, totalNs = 30 * stall, clock = { now })
        repeat(100) {
            now += 60_000_000_000
            watch.check()
            now += 10_000_000
            watch.progressed()
        }
        assertThat(now).isGreaterThan(30 * stall)
    }

    @Test
    fun `a codec whose every call blocks for seconds still ends`() {
        val watch = CodecWatch(stallNs = stall, clock = { now })
        var polls = 0
        val e =
            assertThrows(CodecStalledException::class.java) {
                while (true) {
                    now += 5_000_000_000
                    polls++
                    watch.check()
                }
            }
        assertThat(e).hasMessageThat().startsWith("no progress")
        // Each blocked turn counts at most MAX_GAP_NS.
        assertThat(polls).isEqualTo((stall / CodecWatch.MAX_GAP_NS + 1).toInt())
    }

    @Test
    fun `one freeze, however long, never stalls a recording's encoder`() {
        val watch = CodecWatch(stallNs = com.itsluminous.clearmovie.data.record.VoiceRecorder.ENCODER_STALL_NS, clock = { now })
        watch.progressed()
        now += 3_600_000_000_000
        watch.check()
        now += 10_000_000
        watch.progressed()
        watch.check()
        assertThat(CodecWatch.MAX_GAP_NS).isLessThan(com.itsluminous.clearmovie.data.record.VoiceRecorder.ENCODER_STALL_NS)
    }

    @Test
    fun `a stall is an IllegalStateException, which every caller already handles`() {
        assertThat(CodecStalledException("x")).isInstanceOf(IllegalStateException::class.java)
    }
}
