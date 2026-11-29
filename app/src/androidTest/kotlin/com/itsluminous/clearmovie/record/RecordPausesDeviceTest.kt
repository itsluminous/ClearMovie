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
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_DISCARD_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PAUSE_BOTH_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PAUSE_VOICE_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_RESUME_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_RESUME_VOICE_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_STOP_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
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
    }

    @After
    fun tearDown() {
        RecordModule.testMics = null
        VoiceRecordingController.onSample = null
        h.cleanUp()
    }

    /** Clicks "said" on the microphone recording then, as the preview shows each of [marksUs]. */
    private fun clickAt(marksUs: List<Long>) {
        val clicked = mutableSetOf<Long>()
        var last: Pair<Long, Long>? = null
        VoiceRecordingController.onSample = { wall, pos ->
            positionUs = pos
            val before = last
            last = wall to pos
            if (before != null && pos > before.second) {
                for (m in marksUs) {
                    if (m !in clicked && before.second < m && pos >= m) {
                        val at = before.first + (wall - before.first) * (m - before.second) / (pos - before.second)
                        mics.last().clicksAtNs += at
                        clicked += m
                        Log.i(ExportHarness.TAG, "Mark ${m / 1000} ms shown at $at ns")
                    }
                }
            }
        }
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

    private fun tap(tag: String) {
        waitFor(hasTestTag(tag), COUNTDOWN_TIMEOUT_MS)
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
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
        clickAt(listOf(1_000_000L, 5_000_000L))
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecordVoice()
            waitForPicture(2_000_000)
            tap(RECORDING_PAUSE_VOICE_TAG)
            // The microphone goes at once; the video plays on.
            compose.waitUntil(TIMEOUT_MS) { mics.first().released }
            waitFor(hasText(h.context.getString(R.string.record_voice_paused)))
            waitForPicture(4_000_000)
            tap(RECORDING_RESUME_VOICE_TAG)
            waitFor(hasTestTag(RECORDING_PAUSE_VOICE_TAG), COUNTDOWN_TIMEOUT_MS)
            assertThat(mics).hasSize(2)
            waitForPicture(6_000_000)
            tap(RECORDING_STOP_TAG)
            compose.waitUntil(TIMEOUT_MS) { clips().size == 2 }
            assertThat(mics.all { it.released }).isTrue()
            val (first, second) = clips().sortedBy { it.startMs }
            Log.i(ExportHarness.TAG, "Items: ${first.startMs}+${first.durationMs} ms, ${second.startMs}+${second.durationMs} ms")
            assertThat(first.startMs).isEqualTo(0)
            assertThat(first.durationMs).isIn(Range.closed(1_700L, 2_500L))
            // The second starts where the picture was when the microphone was on again, a little after 4 s.
            assertThat(second.startMs).isIn(Range.closed(3_900L, 4_800L))
            assertThat(second.durationMs).isIn(Range.closed(1_000L, 2_400L))
            // No voice item covers the time the voice was paused.
            assertThat(second.startMs - (first.startMs + first.durationMs)).isAtLeast(1_400)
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
        RenderHarness.report("record-pauses-voice: clicks at ${onsets.map { "%.1f".format(it) }} ms, wanted 1000 and 5000")
        assertThat(onsets).hasSize(2)
        assertWithMessage("click at ${onsets[0]} ms").that(abs(onsets[0] - 1_000)).isAtMost(MAX_OFFSET_MS)
        assertWithMessage("click at ${onsets[1]} ms").that(abs(onsets[1] - 5_000)).isAtMost(MAX_OFFSET_MS)
        // The voice where it was said, and none between the items.
        val gapFrom = first.startMs + first.durationMs + 100
        val gapTo = second.startMs - 100
        assertThat(rms(pcm, 200, first.durationMs - 100)).isGreaterThan(VOICE_RMS)
        assertThat(rms(pcm, gapFrom, gapTo)).isLessThan(SILENT_RMS)
        assertThat(rms(pcm, second.startMs + 100, second.startMs + second.durationMs - 100)).isGreaterThan(VOICE_RMS)
    }

    @Test
    fun pauseBothKeepsOneItemLinedUpAcrossThePause() {
        clickAt(listOf(1_000_000L, 3_000_000L))
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecordVoice()
            waitForPicture(2_000_000)
            tap(RECORDING_PAUSE_BOTH_TAG)
            compose.waitUntil(TIMEOUT_MS) { mics.first().released }
            waitFor(hasText(h.context.getString(R.string.record_paused)))
            val held = positionUs
            // Held for 2 s: the picture does not move, and none of it is recorded.
            Thread.sleep(2_000)
            assertThat(positionUs).isEqualTo(held)
            tap(RECORDING_RESUME_TAG)
            waitFor(hasTestTag(RECORDING_PAUSE_BOTH_TAG), COUNTDOWN_TIMEOUT_MS)
            assertThat(mics).hasSize(2)
            waitForPicture(4_000_000)
            tap(RECORDING_STOP_TAG)
            compose.waitUntil(TIMEOUT_MS) { clips().isNotEmpty() }
            assertThat(mics.all { it.released }).isTrue()
            val clip = clips().single()
            Log.i(ExportHarness.TAG, "Item: ${clip.startMs}+${clip.durationMs} ms")
            assertThat(clip.startMs).isEqualTo(0)
            // 4 s of picture, not the 6 s the recording took: the pause is not in it.
            assertThat(clip.durationMs).isIn(Range.closed(3_700L, 4_700L))
        }
        val pcm = export("record-pauses-both")
        val clip = clips().single()
        val onsets = clickOnsetsMs(pcm)
        RenderHarness.report("record-pauses-both: clicks at ${onsets.map { "%.1f".format(it) }} ms, wanted 1000 and 3000")
        assertThat(onsets).hasSize(2)
        assertWithMessage("click at ${onsets[0]} ms").that(abs(onsets[0] - 1_000)).isAtMost(MAX_OFFSET_MS)
        assertWithMessage("click at ${onsets[1]} ms").that(abs(onsets[1] - 3_000)).isAtMost(MAX_OFFSET_MS)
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
                waitForPicture(3_000_000)
                tap(RECORDING_RESUME_VOICE_TAG)
                waitFor(hasTestTag(RECORDING_PAUSE_VOICE_TAG), COUNTDOWN_TIMEOUT_MS)
                waitForPicture(4_500_000)
                assertThat(audio.requestAudioFocus(ring)).isEqualTo(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
                // The preview pauses for the call, so the recording ends there, keeping both items, and says so.
                compose.waitUntil(TIMEOUT_MS) { clips().size == 2 }
                waitFor(hasText(h.context.getString(R.string.record_kept)))
                assertThat(mics.all { it.released }).isTrue()
                val (first, second) = clips().sortedBy { it.startMs }
                assertThat(first.startMs).isEqualTo(0)
                assertThat(second.startMs).isAtLeast(2_900)
                assertThat(second.startMs + second.durationMs).isAtMost(5_800)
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
            waitForPicture(1_500_000)
            tap(RECORDING_PAUSE_VOICE_TAG)
            compose.waitUntil(TIMEOUT_MS) { mics.first().released }
            waitForPicture(2_500_000)
            tap(RECORDING_PAUSE_BOTH_TAG)
            waitFor(hasText(h.context.getString(R.string.record_paused)))
            Thread.sleep(1_000)
            // Resume plays the video on as it was before Pause both: the voice paused, no microphone opened.
            tap(RECORDING_RESUME_TAG)
            waitFor(hasTestTag(RECORDING_RESUME_VOICE_TAG), COUNTDOWN_TIMEOUT_MS)
            waitFor(hasText(h.context.getString(R.string.record_voice_paused)))
            val at = positionUs
            compose.waitUntil(TIMEOUT_MS) { positionUs >= at + 500_000 }
            assertThat(mics).hasSize(1)
            // Resume voice: a new item from there.
            tap(RECORDING_RESUME_VOICE_TAG)
            waitFor(hasTestTag(RECORDING_PAUSE_VOICE_TAG), COUNTDOWN_TIMEOUT_MS)
            assertThat(mics).hasSize(2)
            waitForPicture(positionUs + 1_500_000)
            tap(RECORDING_STOP_TAG)
            compose.waitUntil(TIMEOUT_MS) { clips().size == 2 }
            val (first, second) = clips().sortedBy { it.startMs }
            Log.i(ExportHarness.TAG, "Items: ${first.startMs}+${first.durationMs} ms, ${second.startMs}+${second.durationMs} ms")
            assertThat(first.durationMs).isIn(Range.closed(1_200L, 2_000L))
            assertThat(second.startMs).isAtLeast(3_000)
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
            waitForPicture(2_500_000)
            tap(RECORDING_RESUME_VOICE_TAG)
            waitFor(hasTestTag(RECORDING_PAUSE_BOTH_TAG), COUNTDOWN_TIMEOUT_MS)
            waitForPicture(3_000_000)
            tap(RECORDING_PAUSE_BOTH_TAG)
            waitFor(hasTestTag(RECORDING_RESUME_TAG))
            // Cancel, and Throw away if it asks first (3 s or more said).
            compose.onNodeWithTag(RECORDING_CANCEL_TAG).performSemanticsAction(SemanticsActions.OnClick)
            Thread.sleep(500)
            if (compose.onAllNodes(hasTestTag(RECORDING_DISCARD_TAG)).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag(RECORDING_DISCARD_TAG).performClick()
            }
            compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(RECORDING_PANEL_TAG)).fetchSemanticsNodes().isEmpty() }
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
        const val VIDEO_MS = 10_000L
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val COUNTDOWN_TIMEOUT_MS = 15_000L

        /** A slow microphone (sound to app), so a click can still be placed after the preview is read. */
        const val MIC_LATENCY_NS = 120_000_000L

        /** How far a word may land from its picture in the export (about two frames at 30 a second). */
        const val MAX_OFFSET_MS = 60.0
        const val CLICK_LEVEL = 0.3f

        /** The microphone's hum (0.02 full scale) as exported, and digital silence. */
        const val VOICE_RMS = 0.004
        const val SILENT_RMS = 0.001
    }
}
