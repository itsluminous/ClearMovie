package com.itsluminous.clearmovie.data.media

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.data.preset.AndroidMediaProbe
import com.itsluminous.clearmovie.data.record.VoiceRecorder
import com.itsluminous.clearmovie.data.voice.AudioPcm
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaExtractor
import org.robolectric.shadows.util.DataSource
import java.io.File
import kotlin.concurrent.thread

/**
 * Every decode and encode loop ends when its codec stops making progress
 * (tag run 46246812458: a test's setUp waited 45 minutes in the loudness
 * check after the emulator's codec service failed). Each call runs on a
 * thread of its own with no coroutine timeout, as in a test's setUp or an
 * export, so only the loop's own deadline can end it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [StalledMediaCodec::class])
class StalledCodecTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun codecs() {
        StalledMediaCodec.reset()
        val copy = ShadowMediaCodec.CodecConfig(BUFFER_BYTES, BUFFER_BYTES) { input, output -> output.put(input) }
        ShadowMediaCodec.addDecoder(MediaFormat.MIMETYPE_AUDIO_AAC, copy)
        ShadowMediaCodec.addEncoder(MediaFormat.MIMETYPE_AUDIO_AAC, copy)
    }

    @After
    fun reset() {
        ShadowMediaCodec.clearCodecs()
        ShadowMediaExtractor.reset()
        DataSource.reset()
        StalledMediaCodec.reset()
    }

    @Test
    fun `the loudness check ends when the decoder never hands out an input buffer`() {
        StalledMediaCodec.inputsBeforeStall = 0
        val uri = audioLink()
        val result = endsWithin { runBlocking { AndroidMediaProbe().loudnessOf(context, uri) } }
        assertThat(result.getOrThrow()).isNull()
        assertStalled()
    }

    @Test
    fun `the loudness check ends when the decoder takes input but never gives output`() {
        StalledMediaCodec.inputsBeforeStall = 4
        val uri = audioLink()
        val result = endsWithin { runBlocking { AndroidMediaProbe().loudnessOf(context, uri) } }
        assertThat(result.getOrThrow()).isNull()
        assertStalled()
    }

    /** Null because the deadline fired, not because something else failed first. */
    private fun assertStalled() {
        assertThat(
            ShadowLog.getLogsForTag("AndroidMediaProbe").map { it.msg }.single(),
        ).startsWith("Loudness not measured: no progress for")
    }

    @Test
    fun `decoding a recording for the voice tools ends when the decoder stalls`() {
        StalledMediaCodec.inputsBeforeStall = 0
        val file = temp.newFile("voice.m4a")
        ShadowMediaExtractor.addTrack(DataSource.toDataSource(file.path), audioFormat(), ByteArray(TRACK_BYTES))
        val result = endsWithin { AudioPcm.decode(file, 16_000, 60_000) }
        assertThat(result.exceptionOrNull()).isInstanceOf(CodecStalledException::class.java)
    }

    @Test
    fun `encoding a voice ends when the encoder never hands out an input buffer`() {
        StalledMediaCodec.inputsBeforeStall = 0
        val encoder = VoiceRecorder.AacEncoder(File(temp.root, "voice.m4a"), 48_000)
        val result =
            endsWithin(atLeastNs = VoiceRecorder.ENCODER_STALL_NS) {
                try {
                    encoder.open()
                    encoder.feed(0, ShortArray(VoiceRecorder.CHUNK_FRAMES), from = 0, end = null)
                } finally {
                    encoder.release()
                }
            }
        assertThat(result.exceptionOrNull()).isInstanceOf(CodecStalledException::class.java)
    }

    private fun audioLink(): Uri {
        val uri = Uri.fromFile(temp.newFile("sound.m4a"))
        ShadowMediaExtractor.addTrack(DataSource.toDataSource(context, uri, null), audioFormat(), ByteArray(TRACK_BYTES))
        return uri
    }

    private fun audioFormat() = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48_000, 2)

    /** [block]'s outcome, failing the test when it is still running after [ENDS_WITHIN_MS]. */
    private fun <T> endsWithin(
        atLeastNs: Long = CodecWatch.STALL_NS,
        block: () -> T,
    ): Result<T> {
        var outcome: Result<T>? = null
        val start = System.nanoTime()
        val worker = thread(isDaemon = true, name = "stalled-codec") { outcome = runCatching(block) }
        worker.join(ENDS_WITHIN_MS)
        assertWithMessage("still waiting on the codec after $ENDS_WITHIN_MS ms").that(worker.isAlive).isFalse()
        // It waited out the stall deadline: it did not end early for another reason.
        assertThat(System.nanoTime() - start).isAtLeast(atLeastNs)
        assertWithMessage("codecs released").that(StalledMediaCodec.released.get()).isEqualTo(StalledMediaCodec.created.get())
        assertThat(StalledMediaCodec.created.get()).isEqualTo(1)
        return checkNotNull(outcome)
    }

    private companion object {
        const val BUFFER_BYTES = 4096
        const val TRACK_BYTES = 1 shl 20

        /** Well above the codec watch's no-progress deadline, well below a CI job's timeout. */
        const val ENDS_WITHIN_MS = 45_000L
    }
}
