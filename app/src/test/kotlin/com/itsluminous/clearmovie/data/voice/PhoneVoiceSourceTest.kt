package com.itsluminous.clearmovie.data.voice

import android.speech.tts.TextToSpeech
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.PhoneTtsVoice
import com.itsluminous.clearmovie.domain.voice.PhoneVoices
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The phone's own voices (cm-voice-phone-tts): the WAV files engines write, and the source around the engine seam. */
class PhoneVoiceSourceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** A WAV file: [format] 1 (PCM) or 3 (float), with [extra] chunks before the data, and [dataSize] as written (null: the real one). */
    private fun wav(
        samples: ByteArray,
        rate: Int,
        channels: Int,
        bits: Int,
        format: Int = 1,
        extra: ByteArray = ByteArray(0),
        dataSize: Int? = null,
        extensible: Boolean = false,
    ): File {
        val fmtSize = if (extensible) 40 else 16
        val b = ByteBuffer.allocate(12 + 8 + fmtSize + extra.size + 8 + samples.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(0).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(fmtSize)
        b
            .putShort((if (extensible) 0xFFFE else format).toShort())
            .putShort(channels.toShort())
            .putInt(rate)
            .putInt(rate * channels * bits / 8)
        b.putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
        if (extensible) {
            b
                .putShort(22)
                .putShort(bits.toShort())
                .putInt(0)
                .putShort(format.toShort())
            b.put(ByteArray(14))
        }
        b.put(extra)
        b.put("data".toByteArray()).putInt(dataSize ?: samples.size).put(samples)
        return tmp.newFile().also { it.writeBytes(b.array()) }
    }

    private fun shorts(vararg s: Int): ByteArray =
        ByteBuffer
            .allocate(s.size * 2)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                s.forEach { putShort(it.toShort()) }
            }.array()

    @Test
    fun `16-bit mono is read as it is, stereo is mixed, and 8-bit, 24-bit, 32-bit and float are made 16-bit`() {
        val mono = Wav.read(wav(shorts(0, 1000, -1000, 32767), 24_000, 1, 16), 60_000)!!
        assertThat(mono.rate).isEqualTo(24_000)
        assertThat(mono.samples.toList()).containsExactly(0.toShort(), 1000.toShort(), (-1000).toShort(), 32767.toShort()).inOrder()
        val stereo = Wav.read(wav(shorts(1000, 3000, -2000, -4000), 22_050, 2, 16), 60_000)!!
        assertThat(stereo.samples.toList()).containsExactly(2000.toShort(), (-3000).toShort()).inOrder()
        val eight = Wav.read(wav(byteArrayOf(128.toByte(), 255.toByte(), 0), 16_000, 1, 8), 60_000)!!
        assertThat(eight.samples.toList()).containsExactly(0.toShort(), 32512.toShort(), (-32768).toShort()).inOrder()
        val b24 = byteArrayOf(0, 0x10, 0x20, 0, 0, 0x80.toByte())
        assertThat(
            Wav.read(wav(b24, 48_000, 1, 24), 60_000)!!.samples.toList(),
        ).containsExactly(0x2010.toShort(), Short.MIN_VALUE).inOrder()
        val i32 =
            ByteBuffer
                .allocate(4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x40000000)
                .array()
        assertThat(Wav.read(wav(i32, 48_000, 1, 32), 60_000)!!.samples.single()).isEqualTo(0x4000.toShort())
        val floats =
            ByteBuffer
                .allocate(12)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putFloat(0.5f)
                .putFloat(-2f)
                .putFloat(0f)
                .array()
        val f = Wav.read(wav(floats, 24_000, 1, 32, format = 3), 60_000)!!
        assertThat(f.samples.toList()).containsExactly(16383.toShort(), (-32767).toShort(), 0.toShort()).inOrder()
        val ext = Wav.read(wav(shorts(5, 6), 24_000, 1, 16, extensible = true), 60_000)!!
        assertThat(ext.samples.toList()).containsExactly(5.toShort(), 6.toShort()).inOrder()
    }

    @Test
    fun `chunks before the data are skipped, an unset size reads to the end, and the length is capped`() {
        // An odd-sized chunk is padded to an even size.
        val list = "LIST".toByteArray() + byteArrayOf(3, 0, 0, 0, 1, 2, 3, 0)
        assertThat(Wav.read(wav(shorts(7, 8), 24_000, 1, 16, extra = list), 60_000)!!.samples.toList())
            .containsExactly(7.toShort(), 8.toShort())
            .inOrder()
        assertThat(Wav.read(wav(shorts(1, 2, 3), 24_000, 1, 16, dataSize = 0), 60_000)!!.samples).hasLength(3)
        assertThat(Wav.read(wav(shorts(1, 2, 3), 24_000, 1, 16, dataSize = 1_000_000), 60_000)!!.samples).hasLength(3)
        // 1 ms at 8 kHz is 8 samples.
        assertThat(Wav.read(wav(shorts(*IntArray(100)), 8_000, 1, 16), 1)!!.samples).hasLength(8)
    }

    @Test
    fun `a file that is not a WAV this reads gives nothing`() {
        assertThat(Wav.read(tmp.newFile().apply { writeText("not a wav file at all") }, 60_000)).isNull()
        assertThat(Wav.read(tmp.newFile(), 60_000)).isNull()
        assertThat(Wav.read(File(tmp.root, "missing.wav"), 60_000)).isNull()
        // A-law (6), 12-bit PCM, a silly rate, more than stereo or 48 kHz, and no fmt chunk.
        assertThat(Wav.read(wav(shorts(1), 8_000, 1, 8, format = 6), 60_000)).isNull()
        assertThat(Wav.read(wav(shorts(1, 2, 3, 4, 5, 6), 24_000, 3, 16), 60_000)).isNull()
        assertThat(Wav.read(wav(shorts(1, 2), 96_000, 1, 16), 60_000)).isNull()
        assertThat(Wav.read(wav(shorts(1), 8_000, 1, 12), 60_000)).isNull()
        assertThat(Wav.read(wav(shorts(1), 1, 1, 16), 60_000)).isNull()
        val noFmt =
            ByteBuffer
                .allocate(20)
                .order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray())
                .putInt(0)
                .put("WAVE".toByteArray())
        noFmt.put("data".toByteArray()).putInt(0)
        assertThat(Wav.read(tmp.newFile().apply { writeBytes(noFmt.array()) }, 60_000)).isNull()
    }

    @Test
    fun `the features that mark a voice not offline are the platform's own`() {
        assertThat(PhoneVoices.NOT_OFFLINE).containsExactly(
            TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS,
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED,
        )
        // The network settings Google lists on every voice are not among them.
        assertThat(PhoneVoices.NOT_OFFLINE).containsNoneOf(
            TextToSpeech.Engine.KEY_FEATURE_NETWORK_TIMEOUT_MS,
            TextToSpeech.Engine.KEY_FEATURE_NETWORK_RETRIES_COUNT,
        )
    }

    /** An engine seam that records what it was asked; it never writes sound (the encoder needs a device). */
    private class FakeTts(
        private val list: List<PhoneTtsVoice>,
        private val opens: Boolean = true,
        private val known: Boolean = true,
    ) : PhoneTts {
        var listed = 0
        val said = mutableListOf<String>()

        override fun voices(): List<PhoneTtsVoice> {
            listed++
            return list
        }

        override fun open(engine: String): PhoneTts.Session? =
            if (!known) {
                throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
            } else if (!opens) {
                null
            } else {
                object : PhoneTts.Session {
                    override fun say(
                        voice: PhoneVoice,
                        text: String,
                        speed: Float,
                        out: File,
                        poll: () -> Unit,
                    ): Boolean {
                        said += text
                        poll()
                        throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
                    }

                    override fun close() = Unit
                }
            }
    }

    private val files by lazy { AppFiles(tmp.newFolder("files"), tmp.newFolder("cache")) }
    private val recordings by lazy { VoiceRecordings(files, { error("no microphone in this test") }, { false }) }
    private val hindi = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local")

    private var scratches = 0

    private fun source(tts: PhoneTts) = PhoneVoiceSource({ tts }, recordings, File(tmp.root, "scratch-${scratches++}"))

    @Test
    fun `the source offers the engine's offline voices as phone voices, and nothing without an engine`() {
        val tts =
            FakeTts(
                listOf(
                    PhoneTtsVoice("com.google.android.tts", "hi-in-x-hia-local", "hi-IN", false, emptySet(), 400),
                    PhoneTtsVoice("com.google.android.tts", "hi-in-x-hia-network", "hi-IN", true, emptySet(), 400),
                ),
            )
        val s = source(tts)
        assertThat(s.kind).isEqualTo(VoiceChoice.Source.PHONE)
        assertThat(s.voices()).containsExactly(hindi)
        assertThat(source(PhoneTts.NONE).voices()).isEmpty()
        // An engine that could not be read now: not "no voices", but "ask again".
        val broken =
            object : PhoneTts by PhoneTts.NONE {
                override fun voices(): List<PhoneTtsVoice> = error("engine died")
            }
        assertThat(source(broken).voices()).isNull()
        val slow =
            object : PhoneTts by PhoneTts.NONE {
                override fun voices(): List<PhoneTtsVoice>? = null
            }
        assertThat(source(slow).voices()).isNull()
    }

    @Test
    fun `a voice or engine the phone no longer has is told as gone, one not reachable now may be tried again, and nothing is kept`() {
        val tts = FakeTts(emptyList())
        val words = listOf(VoicePhrase(0, "स्वागत है"), VoicePhrase(0, "  "))
        val gone = assertThrows(VoiceFailure::class.java) { source(tts).speak(ProjectId("p"), words, hindi, SpokenLanguage.HINDI, null) {} }
        assertThat(gone.reason).isEqualTo(VoiceFailure.Reason.NO_VOICE)
        // Blank phrases are never sent to the engine.
        assertThat(tts.said).containsExactly("स्वागत है")
        val noEngine =
            assertThrows(VoiceFailure::class.java) {
                source(FakeTts(emptyList(), known = false)).speak(ProjectId("p"), words, hindi, SpokenLanguage.HINDI, null) {}
            }
        assertThat(noEngine.reason).isEqualTo(VoiceFailure.Reason.NO_VOICE)
        // An engine still starting, or busy: Try again is offered.
        val unreachable =
            assertThrows(VoiceFailure::class.java) {
                source(FakeTts(emptyList(), opens = false)).speak(ProjectId("p"), words, hindi, SpokenLanguage.HINDI, null) {}
            }
        assertThat(unreachable.reason).isEqualTo(VoiceFailure.Reason.FAILED)
        assertThat(files.projectMediaDir(ProjectId("p")).listFiles().orEmpty()).isEmpty()
        // Nor is a phrase file left in the scratch folders.
        assertThat(
            tmp.root
                .listFiles()
                .orEmpty()
                .filter { it.name.startsWith("scratch-") }
                .flatMap { it.listFiles().orEmpty().toList() },
        ).isEmpty()
    }

    @Test
    fun `an engine's rate is kept where the AAC encoder takes it, and otherwise raised to the next one`() {
        for (r in listOf(16_000, 22_050, 24_000, 32_000, 44_100, 48_000)) assertThat(PhoneVoiceSource.aacRate(r)).isEqualTo(r)
        assertThat(PhoneVoiceSource.aacRate(8_000)).isEqualTo(16_000)
        assertThat(PhoneVoiceSource.aacRate(11_025)).isEqualTo(16_000)
        assertThat(PhoneVoiceSource.aacRate(23_000)).isEqualTo(24_000)
        assertThat(PhoneVoiceSource.aacRate(36_000)).isEqualTo(44_100)
    }

    @Test
    fun `listing the voices clears a phrase file a stopped job left behind`() {
        val scratch = File(tmp.root, "left").apply { mkdirs() }
        val left = File(scratch, "phrase-1.wav").apply { writeText("words") }
        PhoneVoiceSource({ PhoneTts.NONE }, recordings, scratch).voices()
        assertThat(left.exists()).isFalse()
    }

    @Test
    fun `the source refuses words it cannot say, no words, a stop, and a voice that is not its own`() {
        val tts = FakeTts(emptyList())
        val s = source(tts)
        val words = listOf(VoicePhrase(0, "hello"))
        assertThrows(IllegalArgumentException::class.java) { s.speak(ProjectId("p"), words, hindi, SpokenLanguage.ENGLISH, null) {} }
        assertThrows(IllegalArgumentException::class.java) {
            s.speak(ProjectId("p"), words, VoiceChoice.INDIAN_FEMALE, SpokenLanguage.HINDI, null) {}
        }
        val none =
            assertThrows(
                VoiceFailure::class.java,
            ) { s.speak(ProjectId("p"), listOf(VoicePhrase(0, " ")), hindi, SpokenLanguage.HINDI, null) {} }
        assertThat(none.reason).isEqualTo(VoiceFailure.Reason.NO_WORDS)
        val long =
            assertThrows(VoiceFailure::class.java) { s.speak(ProjectId("p"), words, hindi, SpokenLanguage.HINDI, 11L * 60 * 1000) {} }
        assertThat(long.reason).isEqualTo(VoiceFailure.Reason.TOO_LONG)
        // A stop asked for before the engine starts ends the job there; the engine is never asked.
        assertThrows(IllegalStateException::class.java) {
            s.speak(ProjectId("p"), words, hindi, SpokenLanguage.HINDI, null) { error("stopped") }
        }
        assertThat(tts.said).isEmpty()
    }
}
