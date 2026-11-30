package com.itsluminous.clearmovie.domain.waveform

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class PeaksTest {
    @Test
    fun `levels round to within half a step and silence is zero`() {
        for (db in listOf(-99.0, -60.0, -33.3, -6.0, -0.2)) {
            assertThat(Peaks.dbOf(Peaks.quantize(db))).isWithin(0.2).of(db)
        }
        assertThat(Peaks.quantize(-100.0)).isEqualTo(0.toByte())
        assertThat(Peaks.quantize(Double.NaN)).isEqualTo(0.toByte())
        assertThat(Peaks.dbOf(0)).isEqualTo(Peaks.SILENT_DB)
        // Louder than full scale (a boosted file) is full.
        assertThat(Peaks.dbOf(Peaks.quantize(6.0))).isWithin(0.2).of(0.0)
    }

    @Test
    fun `the loudest level of any range matches reading every bucket`() {
        val random = Random(7)
        for (n in listOf(1, 2, 3, 17, 64, 1000, 4097)) {
            val bytes = ByteArray(n) { random.nextInt(256).toByte() }
            val peaks = Peaks(Peaks.BUCKET_US, bytes)
            repeat(300) {
                val a = random.nextInt(n)
                val b = random.nextInt(a + 1, n + 1)
                val expected = (a until b).maxOf { bytes[it].toInt() and 0xFF }
                val got = peaks.maxDb(a.toLong() * Peaks.BUCKET_US, b.toLong() * Peaks.BUCKET_US)
                assertThat(got).isEqualTo(Peaks.dbOf(expected.toByte()))
            }
        }
    }

    @Test
    fun `a range touching part of a bucket counts it, and outside the file is silent`() {
        val peaks = Peaks(Peaks.BUCKET_US, byteArrayOf(0, 100, 0, (-56).toByte()))
        // 15 ms to 16 ms is inside bucket 1.
        assertThat(peaks.maxDb(15_000, 16_000)).isEqualTo(Peaks.dbOf(100))
        assertThat(peaks.maxDb(0, 10_000)).isEqualTo(Peaks.SILENT_DB)
        assertThat(peaks.maxDb(0, 40_000)).isEqualTo(Peaks.dbOf((-56).toByte()))
        assertThat(peaks.maxDb(40_000, 90_000)).isEqualTo(Peaks.SILENT_DB)
        assertThat(peaks.maxDb(-50_000, -10_000)).isEqualTo(Peaks.SILENT_DB)
        assertThat(peaks.maxDb(20_000, 20_000)).isEqualTo(Peaks.SILENT_DB)
        assertThat(peaks.durationUs).isEqualTo(40_000)
    }

    @Test
    fun `an hour at 10 ms is 360 000 levels`() {
        val peaks = Peaks(Peaks.BUCKET_US, ByteArray(360_000) { (it % 251).toByte() })
        assertThat(peaks.durationUs).isEqualTo(3_600_000_000L)
        assertThat(peaks.maxDb(0, peaks.durationUs)).isEqualTo(Peaks.dbOf(250.toByte()))
    }
}

class PeaksBuilderTest {
    private val rate = 44_100

    private fun tone(
        seconds: Double,
        amplitude: Double,
        channels: Int,
    ): FloatArray {
        val frames = (seconds * rate).toInt()
        return FloatArray(frames * channels) { i -> (amplitude * sin(2 * PI * 440 * (i / channels) / rate)).toFloat() }
    }

    @Test
    fun `silence, a quiet tone and a loud tone read at their RMS levels`() {
        val b = PeaksBuilder(rate, 2)
        val silence = FloatArray(rate * 2)
        val quiet = tone(1.0, 0.0316, 2) // -30 dBFS peak, -33 dBFS RMS
        val loud = tone(1.0, 0.5, 2) // -6 dBFS peak, -9 dBFS RMS
        b.add(silence, silence.size, 0)
        b.add(quiet, quiet.size, 1_000_000)
        b.add(loud, loud.size, 2_000_000)
        val p = checkNotNull(b.build())
        assertThat(p.size).isWithin(1).of(300)
        assertThat(p.maxDb(0, 990_000)).isEqualTo(Peaks.SILENT_DB)
        assertThat(p.maxDb(1_010_000, 1_990_000)).isWithin(0.5).of(-33.0)
        assertThat(p.maxDb(2_010_000, 2_990_000)).isWithin(0.5).of(-9.0)
    }

    @Test
    fun `a buffer that starts later leaves the gap silent, and priming before zero is dropped`() {
        val b = PeaksBuilder(rate, 1)
        val loud = tone(0.5, 0.5, 1)
        b.add(loud, loud.size, -500_000)
        b.add(loud, loud.size, 1_000_000)
        val p = checkNotNull(b.build())
        assertThat(p.maxDb(0, 990_000)).isEqualTo(Peaks.SILENT_DB)
        assertThat(p.maxDb(1_000_000, 1_500_000)).isWithin(0.5).of(-9.0)
    }

    @Test
    fun `a new sample rate keeps the time`() {
        val b = PeaksBuilder(rate, 1)
        val loud = tone(1.0, 0.5, 1)
        b.add(loud, loud.size, 0)
        b.setRate(22_050)
        val half = FloatArray(22_050) { 0.5f }
        // Stamped as the counting says: one second in.
        b.add(half, half.size, 1_000_000)
        val p = checkNotNull(b.build())
        assertThat(p.maxDb(1_000_000, 2_000_000)).isWithin(0.5).of(-6.0)
        assertThat(p.size).isWithin(1).of(200)
    }

    @Test
    fun `16-bit samples read the same as floats, in buffers of any size`() {
        val random = Random(3)
        val frames = rate * 3
        val shorts = ShortArray(frames * 2) { (random.nextInt(65536) - 32768).toShort() }
        val floats = FloatArray(shorts.size) { shorts[it] / 32768f }
        val a = PeaksBuilder(rate, 2)
        val b = PeaksBuilder(rate, 2)
        var at = 0
        var us = 0L
        // Buffers of odd sizes, so bucket edges fall inside them.
        while (at < frames) {
            val n = minOf(1 + random.nextInt(3000), frames - at)
            a.add(floats.copyOfRange(at * 2, (at + n) * 2), n * 2, us)
            b.addPcm16(shorts.copyOfRange(at * 2, (at + n) * 2), n * 2, us)
            at += n
            us = at * 1_000_000L / rate
        }
        val pa = checkNotNull(a.build())
        val pb = checkNotNull(b.build())
        assertThat(pb.size).isEqualTo(pa.size)
        assertThat(pa.size).isWithin(1).of(300)
        for (i in 0 until pa.size) assertThat(pb.dbAt(i)).isWithin(0.5).of(pa.dbAt(i))
    }

    @Test
    fun `a stream that goes from mono to stereo carries on`() {
        val b = PeaksBuilder(rate, 1)
        val mono = tone(1.0, 0.5, 1)
        b.add(mono, mono.size, 0)
        b.setFormat(rate, 2)
        val stereo = tone(1.0, 0.0316, 2)
        b.add(stereo, stereo.size, 1_000_000)
        val p = checkNotNull(b.build())
        assertThat(p.maxDb(100_000, 900_000)).isWithin(0.5).of(-9.0)
        assertThat(p.maxDb(1_100_000, 1_900_000)).isWithin(0.5).of(-33.0)
        assertThat(p.size).isWithin(1).of(200)
    }

    @Test
    fun `nothing added builds nothing`() {
        assertThat(PeaksBuilder(rate, 1).build()).isNull()
    }
}

class PeaksCodecTest {
    private val id = SourceId("content://media/external/audio/media/12", 123_456, 1_700_000_000_000)
    private val peaks = Peaks(Peaks.BUCKET_US, ByteArray(500) { it.toByte() })

    private fun bytes(): ByteArray = ByteArrayOutputStream().also { PeaksCodec.write(it, id, peaks) }.toByteArray()

    @Test
    fun `a written file reads back the same`() {
        val (readId, readPeaks) = checkNotNull(PeaksCodec.read(ByteArrayInputStream(bytes())))
        assertThat(readId).isEqualTo(id)
        assertThat(readPeaks.bytes()).isEqualTo(peaks.bytes())
        assertThat(readPeaks.bucketUs).isEqualTo(Peaks.BUCKET_US)
        assertThat(PeaksCodec.readSource(ByteArrayInputStream(bytes()))).isEqualTo(id)
    }

    @Test
    fun `a cut, padded or foreign file is not trusted`() {
        val good = bytes()
        assertThat(PeaksCodec.read(ByteArrayInputStream(good.copyOf(good.size - 1)))).isNull()
        assertThat(PeaksCodec.read(ByteArrayInputStream(good + byteArrayOf(1)))).isNull()
        assertThat(PeaksCodec.read(ByteArrayInputStream(byteArrayOf(1, 2, 3)))).isNull()
        val foreign = good.copyOf().also { it[0] = 0 }
        assertThat(PeaksCodec.read(ByteArrayInputStream(foreign))).isNull()
        assertThat(PeaksCodec.readSource(ByteArrayInputStream(foreign))).isNull()
        // A count far past the longest file the app takes.
        val huge = good.copyOf()
        val countAt = good.size - 500 - 4
        huge[countAt] = 0x7F
        assertThat(PeaksCodec.read(ByteArrayInputStream(huge))).isNull()
    }

    @Test
    fun `the cache name is a hash of the whole identity`() {
        val name = id.cacheName()
        assertThat(name).matches("[0-9a-f]{64}\\.wave")
        assertThat(name).doesNotContain("media")
        assertThat(id.copy(sizeBytes = 1).cacheName()).isNotEqualTo(name)
        assertThat(id.copy(modifiedMs = 1).cacheName()).isNotEqualTo(name)
        assertThat(id.copy().cacheName()).isEqualTo(name)
    }
}
