package com.itsluminous.clearmovie.record

import android.Manifest
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.record.MicSources
import com.itsluminous.clearmovie.di.RecordModule
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.record.RecordingTake
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_DISCARD_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PAUSE_BOTH_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PAUSE_VOICE_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_RESUME_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_RESUME_VOICE_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_STOP_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.RecordingUi
import com.itsluminous.clearmovie.ui.editor.VoiceRecordingController
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_MAIN_ROW_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.rowAddTag
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The two pauses of Record voice (cm-record-pauses), through the editor:
 * Pause voice lets go of the microphone while the video plays on, and Resume
 * voice records a new item from there, so the voice row has two items and
 * nothing between them; Pause both holds the microphone and the video, and
 * Resume carries the same item on, lined up. The emulator has nothing to
 * speak into: each microphone is a [FakeMic] whose hum is the voice, and
 * which "says" a click as the preview shows a mark, so the export shows
 * where each word lands. The exports are kept in `render-tests/`.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class RecordPausesDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val voiceRow = TrackId("voice")
    private lateinit var project: Project
    private val mics = CopyOnWriteArrayList<FakeMic>()

    @Volatile
    private var positionUs = 0L

    /** What the recording panel shows now, straight from the controller. */
    @Volatile
    private var panel: RecordingUi? = null

    @Before
    fun setUp() {
        h.setUp()
        project =
            ProjectFactory
                .blank(ProjectId(RandomIds.next()))
                .addToMain(listOf(h.photo(VIDEO_MS)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
        assertThat(runBlocking { h.app.projectRepository.createDraft(project, inEditor = true) }).isTrue()
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            h.context.packageName,
            Manifest.permission.RECORD_AUDIO,
        )
        // A new microphone each time one is opened (after Resume voice or Resume), as the app's are.
        RecordModule.testMics = MicSources { FakeMic(latencyNs = MIC_LATENCY_NS).also { mics += it } }
        VoiceRecordingController.onState = { panel = it }
    }

    @After
    fun tearDown() {
        RecordModule.testMics = null
        VoiceRecordingController.onSample = null
        VoiceRecordingController.onState = null
        h.cleanUp()
    }

    /** The marks to click at (more can be added while recording), and when the picture showed each. */
    private val marksUs = CopyOnWriteArrayList<Long>()
    private val markWallNs = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /** The latest reading of the preview: when, and where the picture was. */
    @Volatile
    private var lastReading = 0L to 0L

    /**
     * Clicks "said" on the microphone recording then, as the preview shows each of [marks] (and any
     * added to [marksUs] later). The moment the picture showed a mark is worked out from the latest
     * readings of the preview (each says when it would show the mark at steady playback; the median
     * is taken), so it is as exact on a slow phone, which reads less often, as on a fast one.
     */
    private fun clickAt(marks: List<Long>) {
        marksUs += marks
        val clicked = mutableSetOf<Long>()
        val readings = ArrayDeque<Pair<Long, Long>>()
        VoiceRecordingController.onSample = { wall, pos ->
            positionUs = pos
            lastReading = wall to pos
            val before = readings.lastOrNull()
            // A run starts anew after a pause: only readings of this run count.
            if (before != null && pos < before.second) readings.clear()
            readings.addLast(wall to pos)
            while (readings.size > MARK_READINGS) readings.removeFirst()
            if (before != null && pos > before.second) {
                for (m in marksUs) {
                    if (m !in clicked && before.second < m && pos >= m) {
                        val moving =
                            readings
                                .toList()
                                .zipWithNext()
                                .filter { (a, b) -> b.second > a.second }
                                .map { it.second }
                        val at = moving.map { (w, p) -> w + (m - p) * 1000 }.sorted().let { it[it.size / 2] }
                        mics.last().clicksAtNs += at
                        clicked += m
                        markWallNs[m] = at
                        Log.i(ExportHarness.TAG, "Mark ${m / 1000} ms shown at $at ns, from ${moving.size} readings")
                    }
                }
            }
        }
    }

    /**
     * Checks the click for mark [markUs] lands on its picture in the export. A word goes where it
     * was said in time, as in any recording, so where the preview played slower than the clock
     * since its item started (the reading [itemStart]; a slow phone's preview falls behind) the
     * word lands that much later than its picture, and where it ran faster, that much earlier.
     * Only that, in its own direction, is allowed beyond [MAX_OFFSET_MS].
     */
    private fun assertClickAt(
        onsetMs: Double,
        markUs: Long,
        itemStart: Pair<Long, Long>,
    ) {
        val wall = requireNotNull(markWallNs[markUs]) { "mark ${markUs / 1000} ms was never shown" }
        val driftMs = (wall - itemStart.first) / 1_000_000.0 - (markUs - itemStart.second) / 1000.0
        val offsetMs = onsetMs - markUs / 1000.0
        assertWithMessage("click at $onsetMs ms for the picture at ${markUs / 1000} ms (preview drift $driftMs ms)")
            .that(offsetMs)
            .isIn(Range.closed(minOf(0.0, driftMs) - MAX_OFFSET_MS, maxOf(0.0, driftMs) + MAX_OFFSET_MS))
    }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeoutMs: Long = TIMEOUT_MS,
    ) = compose.waitUntil(timeoutMs) {
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: ComposeNotIdleException) {
            false
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }
    }

    /**
     * Waits, without waiting for the screen to be idle, until the panel shows [mode] with its pauses
     * ready (null: no panel). While the preview plays, Compose on CI's Android 10 emulator is seldom
     * idle, so the tests read the recording's state from the controller and touch the screen for
     * the taps (tried again until it idles) and the words it shows.
     */
    private fun waitForPanel(
        mode: RecordingTake.Mode?,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            val now = panel
            val ok =
                if (mode == null) {
                    now == null
                } else {
                    now is RecordingUi.Recording && now.mode == mode && now.ready && !now.starting
                }
            if (ok) return
            if (System.currentTimeMillis() > end) throw AssertionError("The panel did not show $mode in time; it shows $now")
            Thread.sleep(20)
        }
    }

    /** Where the picture was, and when (the monotonic clock), just before and just after the last [tap] landed. */
    private var tapBeforeUs = 0L
    private var tapAfterUs = 0L
    private var tapBeforeNs = 0L
    private var tapAfterNs = 0L

    /** When the picture showed [atUs], from a reading of it taken while it played steadily. */
    private fun showedNs(
        reading: Pair<Long, Long>,
        atUs: Long,
    ): Long = reading.first - (reading.second - atUs) * 1000

    private fun msBetween(
        fromNs: Long,
        toNs: Long,
    ): Long = (toNs - fromNs) / 1_000_000

    /**
     * Taps the panel's button [tag], once the panel shows [mode] with its pauses ready. The tap
     * itself needs the screen idle for a moment, and the button drawn ready, which can come a
     * little after the controller's state on a slow phone, so it is tried again until then.
     */
    private fun tap(
        tag: String,
        mode: RecordingTake.Mode = RecordingTake.Mode.VOICE,
    ) {
        waitForPanel(mode)
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (true) {
            tapBeforeUs = positionUs
            tapBeforeNs = System.nanoTime()
            try {
                compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
                tapAfterUs = positionUs
                tapAfterNs = System.nanoTime()
                return
            } catch (e: ComposeNotIdleException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: AssertionError) {
                // The screen has not drawn the state the controller is in yet (the button, ready): soon.
                if (System.currentTimeMillis() > end) throw e
                Thread.sleep(50)
            }
        }
    }

    private fun waitForPicture(us: Long) = compose.waitUntil(TIMEOUT_MS) { positionUs >= us }

    private fun openRecordVoice() {
        waitFor(hasTestTag(PREVIEW_TAG), LAUNCH_TIMEOUT_MS)
        waitFor(hasTestTag(TIMELINE_MAIN_ROW_TAG))
        Thread.sleep(500)
        if (compose.onAllNodes(hasTestTag(rowAddTag(voiceRow.value))).fetchSemanticsNodes().isEmpty()) {
            waitFor(hasTestTag(TIMELINE_ROWS_TOGGLE_TAG))
            compose.onNodeWithTag(TIMELINE_ROWS_TOGGLE_TAG).performClick()
        }
        waitFor(hasTestTag(rowAddTag(voiceRow.value)))
        compose.onNodeWithTag(rowAddTag(voiceRow.value)).performSemanticsAction(SemanticsActions.OnClick)
        waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
    }

    private fun clips(): List<AudioClip> =
        runBlocking { h.app.projectRepository.read(project.id) }
            ?.track(voiceRow)
            ?.clips
            ?.filterIsInstance<AudioClip>()
            .orEmpty()

    /** Exports the video and keeps it as [name]; its sound, decoded. */
    private fun export(name: String): RenderHarness.Pcm {
        val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.SMALL, name) {} }
        val done = (outcome as ExportOutcome.Done).done
        h.exported(done.uri)
        return RenderHarness.decodeAudio(h.keep(done.uri, "$name.mp4"))
    }

    @Test
    fun pauseVoiceMakesTwoItemsLinedUpWithNothingBetweenThem() {
        clickAt(listOf(1_000_000L))
        var pausedFromNs = 0L
        var pausedAtNs = 0L
        var pausedAtUs = 0L
        var resumedAtUs = 0L
        var firstStart = 0L to 0L
        var secondStart = 0L to 0L
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecordVoice()
            waitForPanel(RecordingTake.Mode.VOICE)
            firstStart = lastReading
            waitForPicture(1_500_000)
            tap(RECORDING_PAUSE_VOICE_TAG)
            pausedFromNs = tapBeforeNs
            pausedAtNs = tapAfterNs
            pausedAtUs = tapAfterUs
            // The microphone goes at once; the video plays on.
            compose.waitUntil(TIMEOUT_MS) { mics.first().released }
            waitForPanel(RecordingTake.Mode.VIDEO_ONLY)
            waitFor(hasText(h.context.getString(R.string.record_voice_paused)))
            waitForPicture(pausedAtUs + 1_200_000)
            tap(RECORDING_RESUME_VOICE_TAG, RecordingTake.Mode.VIDEO_ONLY)
            val resumeTappedUs = tapBeforeUs
            waitForPanel(RecordingTake.Mode.VOICE)
            secondStart = lastReading
            resumedAtUs = positionUs
            assertThat(resumedAtUs).isAtLeast(resumeTappedUs)
            assertThat(mics).hasSize(2)
            // A word just into the second item, a little ahead of where the picture is now.
            marksUs += positionUs + 600_000
            waitForPicture(resumedAtUs + 1_200_000)
            tap(RECORDING_STOP_TAG)
            compose.waitUntil(TIMEOUT_MS) { clips().size == 2 }
            assertThat(mics.all { it.released }).isTrue()
            val (first, second) = clips().sortedBy { it.startMs }
            Log.i(
                ExportHarness.TAG,
                "Items: ${first.startMs}+${first.durationMs} ms, ${second.startMs}+${second.durationMs} ms; " +
                    "voice paused by ${pausedAtUs / 1000} ms, on again by ${resumedAtUs / 1000} ms",
            )
            assertThat(first.startMs).isEqualTo(0)
            // The first lasts from the picture's start until the tap landed (and its last 46 ms after), by the
            // clock: a word goes where it was said in time, so a slow phone's lagging preview does not shorten it.
            val firstFromNs = showedNs(firstStart, 0)
            assertThat(first.durationMs).isAtLeast(msBetween(firstFromNs, pausedFromNs) - LATEST_READING_MS)
            assertThat(first.durationMs).isAtMost(msBetween(firstFromNs, pausedAtNs) + LATEST_READING_MS)
            // The second starts where the picture was when the microphone was on again; nothing covers the gap.
            assertThat(second.startMs).isAtLeast(first.startMs + first.durationMs + 500)
            assertThat(second.startMs).isAtLeast(resumeTappedUs / 1000 - LATEST_READING_MS)
            assertThat(second.startMs).isAtMost(resumedAtUs / 1000 + LATEST_READING_MS)
            assertThat(second.durationMs).isAtLeast(800)
            assertThat(clips().all { VoiceRecordingFiles.isRecording((it.media as MediaRef.Copied).relPath) }).isTrue()

            // One Undo takes both away: the whole recording is one step.
            waitFor(hasContentDescription(h.context.getString(R.string.action_undo)))
            compose.onNode(hasContentDescription(h.context.getString(R.string.action_undo))).performClick()
            compose.waitUntil(TIMEOUT_MS) { clips().isEmpty() }
            compose.onNode(hasContentDescription(h.context.getString(R.string.action_redo))).performClick()
            compose.waitUntil(TIMEOUT_MS) { clips().size == 2 }
        }
        val pcm = export("record-pauses-voice")
        val (first, second) = clips().sortedBy { it.startMs }
        val onsets = clickOnsetsMs(pcm)
        RenderHarness.report("record-pauses-voice: clicks at ${onsets.map { "%.1f".format(it) }} ms, wanted ${marksUs.map { it / 1000 }}")
        assertThat(onsets).hasSize(2)
        assertClickAt(onsets[0], marksUs[0], firstStart)
        assertClickAt(onsets[1], marksUs[1], secondStart)
        // The voice where it was said, and none between the items.
        val gapFrom = first.startMs + first.durationMs + 100
        val gapTo = second.startMs - 100
        assertThat(rms(pcm, 200, first.durationMs - 100)).isGreaterThan(VOICE_RMS)
        assertThat(rms(pcm, gapFrom, gapTo)).isLessThan(SILENT_RMS)
        assertThat(rms(pcm, second.startMs + 100, second.startMs + second.durationMs - 100)).isGreaterThan(VOICE_RMS)
    }

    @Test
    fun pauseBothKeepsOneItemLinedUpAcrossThePause() {
        clickAt(listOf(1_000_000L))
        var heldUs = 0L
        var firstStart = 0L to 0L
        var afterResume = 0L to 0L
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecordVoice()
            waitForPanel(RecordingTake.Mode.VOICE)
            firstStart = lastReading
            waitForPicture(1_500_000)
            tap(RECORDING_PAUSE_BOTH_TAG)
            val heldFromNs = tapBeforeNs
            val heldAtNs = tapAfterNs
            compose.waitUntil(TIMEOUT_MS) { mics.first().released }
            waitForPanel(RecordingTake.Mode.PAUSED)
            waitFor(hasText(h.context.getString(R.string.record_paused)))
            heldUs = positionUs
            // Held for 2 s: the picture does not move (the controller still reads it), and none of it is recorded.
            Thread.sleep(2_000)
            assertThat(positionUs).isEqualTo(heldUs)
            tap(RECORDING_RESUME_TAG, RecordingTake.Mode.PAUSED)
            waitForPanel(RecordingTake.Mode.VOICE)
            afterResume = lastReading
            assertThat(mics).hasSize(2)
            // A word just after the picture moved on again, a little ahead of where it is now.
            marksUs += maxOf(heldUs, positionUs) + 600_000
            waitForPicture(heldUs + 1_200_000)
            val stopAtUs = positionUs
            tap(RECORDING_STOP_TAG)
            val stopFromNs = tapBeforeNs
            val stopAtNs = tapAfterNs
            compose.waitUntil(TIMEOUT_MS) { clips().isNotEmpty() }
            assertThat(mics.all { it.released }).isTrue()
            val clip = clips().single()
            Log.i(
                ExportHarness.TAG,
                "Item: ${clip.startMs}+${clip.durationMs} ms; held at ${heldUs / 1000} ms, stopped at ${stopAtUs / 1000} ms",
            )
            assertThat(clip.startMs).isEqualTo(0)
            // As long as the voice was recorded, by the clock: from the start to the pause, then from the picture
            // moving again to Stop. The 2 s and more it was held are not in it.
            val before = msBetween(showedNs(firstStart, 0), heldFromNs) to msBetween(showedNs(firstStart, 0), heldAtNs)
            val after = msBetween(showedNs(afterResume, heldUs), stopFromNs) to msBetween(showedNs(afterResume, heldUs), stopAtNs)
            assertThat(clip.durationMs).isAtLeast(before.first + after.first - LATEST_READING_MS)
            assertThat(clip.durationMs).isAtMost(before.second + after.second + LATEST_READING_MS)
        }
        val pcm = export("record-pauses-both")
        val clip = clips().single()
        val onsets = clickOnsetsMs(pcm)
        RenderHarness.report("record-pauses-both: clicks at ${onsets.map { "%.1f".format(it) }} ms, wanted ${marksUs.map { it / 1000 }}")
        assertThat(onsets).hasSize(2)
        assertClickAt(onsets[0], marksUs[0], firstStart)
        assertClickAt(onsets[1], marksUs[1], afterResume)
        // One item with the voice all through it: no silence where it was paused.
        var at = 200L
        while (at + 250 < clip.durationMs - 100) {
            assertWithMessage("voice at $at ms").that(rms(pcm, at, at + 250)).isGreaterThan(VOICE_RMS)
            at += 250
        }
    }

    @Test
    fun aCallAfterResumeVoiceEndsTheRecordingAndKeepsBothItems() {
        clickAt(emptyList())
        val audio = h.context.getSystemService(AudioManager::class.java)
        val ring =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                ).setOnAudioFocusChangeListener { }
                .build()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                openRecordVoice()
                waitForPicture(1_500_000)
                tap(RECORDING_PAUSE_VOICE_TAG)
                waitForPanel(RecordingTake.Mode.VIDEO_ONLY)
                waitForPicture(3_000_000)
                tap(RECORDING_RESUME_VOICE_TAG, RecordingTake.Mode.VIDEO_ONLY)
                waitForPanel(RecordingTake.Mode.VOICE)
                waitForPicture(positionUs + 1_000_000)
                val callAtUs = positionUs
                assertThat(audio.requestAudioFocus(ring)).isEqualTo(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
                // The preview pauses for the call, so the recording ends there, keeping both items, and says so.
                compose.waitUntil(TIMEOUT_MS) { clips().size == 2 }
                waitFor(hasText(h.context.getString(R.string.record_kept)))
                assertThat(mics.all { it.released }).isTrue()
                val (first, second) = clips().sortedBy { it.startMs }
                assertThat(first.startMs).isEqualTo(0)
                assertThat(second.startMs).isAtLeast(2_900)
                // Ended at the call, not seconds later.
                assertThat(second.startMs + second.durationMs).isAtMost(callAtUs / 1000 + 1_300)
            }
        } finally {
            audio.abandonAudioFocusRequest(ring)
        }
    }

    @Test
    fun pauseBothAfterPauseVoiceResumesTheVideoWithTheMicrophoneStillOff() {
        clickAt(emptyList())
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecordVoice()
            waitForPanel(RecordingTake.Mode.VOICE)
            val firstStart = lastReading
            waitForPicture(1_500_000)
            tap(RECORDING_PAUSE_VOICE_TAG)
            val pausedFromNs = tapBeforeNs
            val pausedAtNs = tapAfterNs
            val pausedAtUs = tapAfterUs
            compose.waitUntil(TIMEOUT_MS) { mics.first().released }
            waitForPanel(RecordingTake.Mode.VIDEO_ONLY)
            waitForPicture(pausedAtUs + 1_000_000)
            tap(RECORDING_PAUSE_BOTH_TAG, RecordingTake.Mode.VIDEO_ONLY)
            waitForPanel(RecordingTake.Mode.PAUSED)
            Thread.sleep(1_000)
            // Resume plays the video on as it was before Pause both: the voice paused, no microphone opened.
            tap(RECORDING_RESUME_TAG, RecordingTake.Mode.PAUSED)
            waitForPanel(RecordingTake.Mode.VIDEO_ONLY)
            waitFor(hasText(h.context.getString(R.string.record_voice_paused)))
            val at = positionUs
            compose.waitUntil(TIMEOUT_MS) { positionUs >= at + 500_000 }
            assertThat(mics).hasSize(1)
            // Resume voice: a new item from there.
            tap(RECORDING_RESUME_VOICE_TAG, RecordingTake.Mode.VIDEO_ONLY)
            waitForPanel(RecordingTake.Mode.VOICE)
            assertThat(mics).hasSize(2)
            waitForPicture(positionUs + 1_500_000)
            tap(RECORDING_STOP_TAG)
            compose.waitUntil(TIMEOUT_MS) { clips().size == 2 }
            val (first, second) = clips().sortedBy { it.startMs }
            Log.i(ExportHarness.TAG, "Items: ${first.startMs}+${first.durationMs} ms, ${second.startMs}+${second.durationMs} ms")
            val firstFromNs = showedNs(firstStart, 0)
            assertThat(first.durationMs).isAtLeast(msBetween(firstFromNs, pausedFromNs) - LATEST_READING_MS)
            assertThat(first.durationMs).isAtMost(msBetween(firstFromNs, pausedAtNs) + LATEST_READING_MS)
            assertThat(second.startMs).isAtLeast(first.startMs + first.durationMs + 500)
            assertThat(mics.all { it.released }).isTrue()
        }
    }

    @Test
    fun cancelWhilePausedKeepsNothingAndLeavesNoFile() {
        clickAt(emptyList())
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecordVoice()
            waitForPicture(1_500_000)
            tap(RECORDING_PAUSE_VOICE_TAG)
            waitForPanel(RecordingTake.Mode.VIDEO_ONLY)
            tap(RECORDING_RESUME_VOICE_TAG, RecordingTake.Mode.VIDEO_ONLY)
            waitForPanel(RecordingTake.Mode.VOICE)
            waitForPicture(positionUs + 500_000)
            tap(RECORDING_PAUSE_BOTH_TAG)
            waitForPanel(RecordingTake.Mode.PAUSED)
            // Cancel, and Throw away if it asks first (3 s or more said); paused, the screen is idle.
            compose.onNodeWithTag(RECORDING_CANCEL_TAG).performSemanticsAction(SemanticsActions.OnClick)
            Thread.sleep(500)
            if (compose.onAllNodes(hasTestTag(RECORDING_DISCARD_TAG)).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag(RECORDING_DISCARD_TAG).performClick()
            }
            waitForPanel(null)
            compose.waitUntil(TIMEOUT_MS) { mics.all { it.released } }
            assertThat(clips()).isEmpty()
            val dir = h.app.appFiles.projectMediaDir(project.id)
            compose.waitUntil(TIMEOUT_MS) { dir.list().orEmpty().none { it.startsWith(VoiceRecordingFiles.PREFIX) } }
        }
    }

    /** Where each loud click starts in [pcm], in ms. */
    private fun clickOnsetsMs(pcm: RenderHarness.Pcm): List<Double> {
        val onsets = mutableListOf<Double>()
        var i = 0
        while (i < pcm.mono.size) {
            if (abs(pcm.mono[i]) > CLICK_LEVEL) {
                onsets += i * 1000.0 / pcm.sampleRate
                i += pcm.sampleRate / 10
            } else {
                i++
            }
        }
        return onsets
    }

    /** The sound's level from [fromMs] to [toMs], leaving the clicks out. */
    private fun rms(
        pcm: RenderHarness.Pcm,
        fromMs: Long,
        toMs: Long,
    ): Double {
        val from = (fromMs * pcm.sampleRate / 1000).toInt().coerceIn(0, pcm.mono.size)
        val to = (toMs * pcm.sampleRate / 1000).toInt().coerceIn(from, pcm.mono.size)
        var sum = 0.0
        var n = 0
        for (i in from until to) {
            val v = pcm.mono[i]
            if (abs(v) > CLICK_LEVEL / 2) continue
            sum += v * v
            n++
        }
        return if (n == 0) 0.0 else sqrt(sum / n)
    }

    private companion object {
        /** Long enough that a slow phone's test still has video to record over at every step. */
        const val VIDEO_MS = 30_000L

        /** Generous: on CI's Android 10 emulator a tap can take seconds to land while the preview plays. */
        const val TIMEOUT_MS = 30_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val COUNTDOWN_TIMEOUT_MS = 30_000L

        /** A slow microphone (sound to app), so a click can still be placed after the preview is read, on a slow phone too. */
        const val MIC_LATENCY_NS = 400_000_000L

        /**
         * How far the test's readings of the picture and the clock can be from the moment a tap
         * landed or an item started (a reading of the controller's, more on a slow phone), and an
         * item's own last 46 ms.
         */
        const val LATEST_READING_MS = 250L

        /** Readings of the preview a mark's moment is worked out from. */
        const val MARK_READINGS = 8

        /** How far a word may land from its picture in the export (about two frames at 30 a second). */
        const val MAX_OFFSET_MS = 60.0
        const val CLICK_LEVEL = 0.3f

        /** The microphone's hum (0.02 full scale) as exported, and digital silence. */
        const val VOICE_RMS = 0.004
        const val SILENT_RMS = 0.001
    }
}
