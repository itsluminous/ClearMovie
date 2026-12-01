package com.itsluminous.clearmovie.record

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.record.CaptureSource
import com.itsluminous.clearmovie.data.record.OtherAppClip
import com.itsluminous.clearmovie.data.record.OtherAppRecorder
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.TrackId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Record from another app's session (cm-record-other-app) with the capture replaced by a test
 * source (the emulator's own playback capture needs Android's screen-share question): each
 * Record / Stop is an AAC M4A in the video's folder, a clip that heard nothing keeps no file, and
 * nothing records without a session the editor asked for.
 */
@RunWith(AndroidJUnit4::class)
class OtherAppRecorderDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "other-app-test-${System.nanoTime()}")
    private val files = AppFiles(File(root, "files"), File(root, "cache"))
    private val recordings = VoiceRecordings(files, { error("no microphone") }, exportBusy = { false })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recorder = OtherAppRecorder(recordings, scope) { android.os.SystemClock.elapsedRealtime() }
    private val project = ProjectId("p1")
    private val target = OtherAppTarget(project, TrackId("voice"), 3_000)

    @After
    fun tearDown() {
        runBlocking { withContext(Dispatchers.Main) { recorder.end() } }
        scope.cancel()
        root.deleteRecursively()
    }

    /** Plays [amplitude] of full scale at 440 Hz (0 for silence), in real time, as the playback capture does. */
    private class ToneSource(
        private val amplitude: Double,
        /** How long the capture takes to open (a slow phone's, or a busy CI emulator's). */
        private val openMs: Long = 0,
        /** Whether it gives capture timestamps (Android's playback capture may not); without, arrival times are used. */
        private val stamps: Boolean = false,
    ) : CaptureSource {
        override val sampleRate = 44_100
        override val silenced = false
        private var startNs = 0L
        private var frames = 0L

        @Volatile
        var released = false

        @Volatile
        override var loudest = 0
            private set

        override fun start(): Boolean {
            if (openMs > 0) Thread.sleep(openMs)
            startNs = System.nanoTime()
            return true
        }

        override fun read(buffer: ShortArray): Int {
            if (released) return -1
            val due = startNs + (frames + buffer.size) * 1_000_000_000L / sampleRate
            val wait = due - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            for (i in buffer.indices) {
                val v = (amplitude * Short.MAX_VALUE * sin(2 * PI * 440 * (frames + i) / sampleRate)).toInt()
                buffer[i] = v.toShort()
                if (abs(v) > loudest) loudest = abs(v)
            }
            frames += buffer.size
            return buffer.size
        }

        override fun timestamp(): Pair<Long, Long>? =
            if (!stamps || startNs == 0L) null else frames to startNs + frames * 1_000_000_000L / sampleRate

        override fun release() {
            released = true
        }
    }

    private fun onMain(block: () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }

    private fun recordFor(
        ms: Long,
        source: () -> CaptureSource,
    ): OtherAppClip =
        runBlocking {
            withContext(Dispatchers.Main) {
                recorder.prepare(target)
                assertThat(recorder.begin(source)).isTrue()
                recorder.record()
            }
            Thread.sleep(ms)
            withContext(Dispatchers.Main) { recorder.stop() }
            withTimeout(10_000) { recorder.clips.first() }
        }

    private fun mediaDir(): File? = runCatching { files.projectMediaDir(project) }.getOrNull()

    @Test
    fun aClipOfSoundIsAnAacM4aInTheVideosFolder() {
        val clip = recordFor(1_500) { ToneSource(0.3) }
        assertThat(clip).isInstanceOf(OtherAppClip.Saved::class.java)
        clip as OtherAppClip.Saved
        assertThat(clip.target).isEqualTo(target)
        assertThat(clip.durationMs).isIn(1_200L..2_000L)
        val file = files.copiedFile(project, clip.ref)
        assertThat(file.isFile).isTrue()
        assertThat(file.name).matches("voice-[a-z0-9]+\\.m4a")
        val extractor = MediaExtractor().apply { setDataSource(file.path) }
        try {
            val format = extractor.getTrackFormat(0)
            assertThat(format.getString(MediaFormat.KEY_MIME)).isEqualTo(MediaFormat.MIMETYPE_AUDIO_AAC)
            assertThat(format.getInteger(MediaFormat.KEY_SAMPLE_RATE)).isEqualTo(44_100)
            assertThat(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).isEqualTo(1)
        } finally {
            extractor.release()
        }
        // The session goes on: ready for the next clip.
        assertThat(recorder.state.value).isEqualTo(OtherAppState.Ready(target))
    }

    @Test
    fun aClipThatHeardNothingKeepsNoFile() {
        val clip = recordFor(1_000) { ToneSource(0.0) }
        assertThat(clip).isEqualTo(OtherAppClip.Silent(target))
        assertThat(mediaDir()?.listFiles().orEmpty().filter { it.name.startsWith("voice-") }).isEmpty()
    }

    @Test
    fun endingTheSessionWhileRecordingKeepsTheClipThenStops() {
        val source = ToneSource(0.3)
        runBlocking {
            withContext(Dispatchers.Main) {
                recorder.prepare(target)
                recorder.begin { source }
                recorder.record()
            }
            Thread.sleep(1_000)
            // The recorder turns Off and then runs onDone on the main thread, so this
            // thread can see Off first: wait for onDone too, rather than read a flag.
            val stateAtDone = CompletableDeferred<OtherAppState>()
            withContext(Dispatchers.Main) { recorder.end { stateAtDone.complete(recorder.state.value) } }
            val clip = withTimeout(10_000) { recorder.clips.first() }
            assertThat(clip).isInstanceOf(OtherAppClip.Saved::class.java)
            withTimeout(5_000) { recorder.state.first { it == OtherAppState.Off } }
            assertWithMessage("the state when end() ran its callback")
                .that(withTimeoutOrNull(5_000) { stateAtDone.await() })
                .isEqualTo(OtherAppState.Off)
            assertThat(source.released).isTrue()
        }
    }

    @Test
    fun stopRightAfterRecordGivesOneOutcomeAndLeavesNoFile() {
        val source = ToneSource(0.3)
        runBlocking {
            withContext(Dispatchers.Main) {
                recorder.prepare(target)
                recorder.begin { source }
                recorder.record()
                recorder.stop()
            }
            val clip = withTimeout(10_000) { recorder.clips.first() }
            assertThat(clip).isEqualTo(OtherAppClip.TooShort(target))
            withTimeout(5_000) { recorder.state.first { it == OtherAppState.Ready(target) } }
            withContext(Dispatchers.Main) { recorder.placed() }
            assertThat(recorder.unplaced.value).isEqualTo(0)
        }
        // The capture opened for that take was let go of, and nothing was left in the folder.
        Thread.sleep(500)
        assertThat(source.released).isTrue()
        assertThat(mediaDir()?.listFiles().orEmpty().filter { it.name.startsWith("voice-") }).isEmpty()
    }

    @Test
    fun stopBeforeASlowCaptureOpensIsTooShortAndLeavesNoFile() {
        // Found on CI: the capture opened after Stop, and the encoder's padding was saved as a 47 ms clip.
        for (stamps in listOf(false, true)) stopBeforeASlowCaptureOpens(stamps)
    }

    @Test
    fun aSlowCaptureStillKeepsARealClip() {
        val clip = recordFor(1_500) { ToneSource(0.3, openMs = 400) }
        assertThat(clip).isInstanceOf(OtherAppClip.Saved::class.java)
        // What played once the capture was open: about 1.1 s.
        assertThat((clip as OtherAppClip.Saved).durationMs).isIn(800L..1_600L)
    }

    private fun stopBeforeASlowCaptureOpens(stamps: Boolean) {
        val source = ToneSource(0.3, openMs = 400, stamps = stamps)
        runBlocking {
            withContext(Dispatchers.Main) {
                recorder.prepare(target)
                recorder.begin { source }
                recorder.record()
                recorder.stop()
            }
            val clip = withTimeout(10_000) { recorder.clips.first() }
            assertThat(clip).isEqualTo(OtherAppClip.TooShort(target))
            withTimeout(5_000) { recorder.state.first { it == OtherAppState.Ready(target) } }
            withContext(Dispatchers.Main) {
                recorder.placed()
                recorder.end()
            }
        }
        Thread.sleep(500)
        assertThat(source.released).isTrue()
        assertThat(mediaDir()?.listFiles().orEmpty().filter { it.name.startsWith("voice-") }).isEmpty()
    }

    @Test
    fun nothingRecordsWithoutASessionTheEditorAskedFor() {
        var made = 0
        onMain {
            // Android's answer arriving with no request from the editor starts nothing.
            assertThat(
                recorder.begin {
                    made++
                    ToneSource(0.3)
                },
            ).isFalse()
            recorder.record()
            assertThat(recorder.state.value).isEqualTo(OtherAppState.Off)
            // Declined: the request is dropped, and a later answer starts nothing either.
            recorder.prepare(target)
            recorder.unprepare()
            assertThat(
                recorder.begin {
                    made++
                    ToneSource(0.3)
                },
            ).isFalse()
            recorder.record()
        }
        assertThat(made).isEqualTo(0)
        assertThat(recorder.state.value).isEqualTo(OtherAppState.Off)
    }

    @Test
    fun afterTheSessionEndsRecordDoesNothing() {
        var made = 0
        onMain {
            recorder.prepare(target)
            recorder.begin {
                made++
                ToneSource(0.3)
            }
            recorder.end()
            recorder.record()
        }
        assertThat(made).isEqualTo(0)
        assertThat(recorder.state.value).isEqualTo(OtherAppState.Off)
    }
}
