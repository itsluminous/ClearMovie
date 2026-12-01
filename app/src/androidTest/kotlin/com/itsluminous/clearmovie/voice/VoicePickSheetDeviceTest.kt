package com.itsluminous.clearmovie.voice

import android.Manifest
import android.app.UiAutomation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.record.MicSource
import com.itsluminous.clearmovie.data.record.MicSources
import com.itsluminous.clearmovie.di.RecordModule
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePick
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_STOP_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.TYPE_WORDS_OPTION
import com.itsluminous.clearmovie.ui.editor.VOICE_CHOICE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_LANGUAGE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PICK_CONTINUE_TAG
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.rowAddTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * The voice sheet (cm-voice-pick-sheet) in the app: a voice row's sheet has no voice to pick;
 * with Change voice on, Record voice asks the language and then the voice (only those that say
 * it), Continue records, the pick is kept with the video and preselected when it is opened again,
 * and the recording exports. With Change voice off, Record voice records at once.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class VoicePickSheetDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val voiceRow = TrackId("voice")

    /** The voice pack's folder: these checks need a phone without it (an emulator). */
    private val packDir: File get() = File(h.context.filesDir, "voice-pack")

    @Before
    fun setUp() {
        h.setUp()
        org.junit.Assume.assumeTrue("needs a phone without the voice pack", packDir.walkTopDown().none { it.isFile })
        automation.grantRuntimePermission(h.context.packageName, Manifest.permission.RECORD_AUDIO)
        RecordModule.testMics = MicSources { ToneMic() }
    }

    @After
    fun tearDown() {
        RecordModule.testMics = null
        h.cleanUp()
        runBlocking { h.app.voiceChange.set(true) }
    }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeoutMs: Long = 30_000,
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

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun top(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .boundsInRoot.top

    /** A video open in the editor: a 10 s photo and an empty voice row. */
    private fun video(): Project {
        val project =
            ProjectFactory
                .blank(ProjectId(RandomIds.next()), RandomIds)
                .addToMain(listOf(h.photo(10_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .rename("Annual day")
        assertThat(runBlocking { h.app.projectRepository.createDraft(project, inEditor = true) }).isTrue()
        return project
    }

    private fun stored(project: Project): Project? = runBlocking { h.app.projectRepository.read(project.id) }

    private fun recorded(project: Project): AudioClip? = stored(project)?.track(voiceRow)?.clips?.firstOrNull() as? AudioClip

    private fun openSheet() {
        waitFor(hasTestTag(PREVIEW_TAG))
        Thread.sleep(1_500)
        if (shown(TIMELINE_ROWS_TOGGLE_TAG) && !shown(rowAddTag(voiceRow.value)) && !shown(rowEndPlusTag(voiceRow.value))) {
            compose.onNodeWithTag(TIMELINE_ROWS_TOGGLE_TAG).performClick()
        }
        val note = h.context.getString(R.string.editor_brought_back)
        compose.waitUntil(30_000) { compose.onAllNodes(hasText(note)).fetchSemanticsNodes().isEmpty() }
        val plus = hasTestTag(rowAddTag(voiceRow.value)) or hasTestTag(rowEndPlusTag(voiceRow.value))
        waitFor(plus)
        // Its semantics action, not a touch: the "+" may sit under the floating preview on a small screen.
        compose.onNode(plus).performSemanticsAction(SemanticsActions.OnClick)
        waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
    }

    /** Picks [item] from the dropdown [field]. */
    private fun pick(
        field: String,
        item: String,
    ) {
        compose.onNodeWithTag(field).performScrollTo().performClick()
        waitFor(hasTestTag(item))
        compose.onNodeWithTag(item).performScrollTo().performClick()
        compose.waitUntil(10_000) { !shown(item) }
    }

    private fun notNow() {
        if (shown(VOICE_PACK_DIALOG_TAG)) {
            compose.onNodeWithText(h.context.getString(R.string.media_access_not_now)).performClick()
            compose.waitUntil(10_000) { !shown(VOICE_PACK_DIALOG_TAG) }
        }
    }

    @Test
    fun recordVoiceAsksLanguageThenVoiceKeepsThePickWithTheVideoAndTheRecordingExports() {
        val project = video()
        ActivityScenario.launch(MainActivity::class.java).use {
            openSheet()
            // The row's sheet: what can be added, and no voice to pick.
            assertThat(shown(VOICE_CHOICE_TAG)).isFalse()
            assertThat(shown(VOICE_LANGUAGE_TAG)).isFalse()
            compose.onNodeWithTag(insertOptionTag(TYPE_WORDS_OPTION)).performScrollTo()
            compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
            // The voice sheet: the language above the voice, and no recording yet.
            waitFor(hasTestTag(VOICE_PICK_CONTINUE_TAG))
            assertThat(shown(RECORDING_PANEL_TAG)).isFalse()
            assertThat(top(VOICE_LANGUAGE_TAG)).isLessThan(top(VOICE_CHOICE_TAG))
            pick(VOICE_LANGUAGE_TAG, "${VOICE_LANGUAGE_TAG}_hindi")
            // Only the voices that say Hindi.
            compose.onNodeWithTag(VOICE_CHOICE_TAG).performScrollTo().performClick()
            waitFor(hasTestTag("${VOICE_CHOICE_TAG}_indian_female"))
            assertThat(shown("${VOICE_CHOICE_TAG}_british_male")).isFalse()
            assertThat(shown("${VOICE_CHOICE_TAG}_american_female")).isFalse()
            compose.onNodeWithTag("${VOICE_CHOICE_TAG}_indian_female").performScrollTo().performClick()
            // The pack is not on this phone: it is offered, and Not now keeps the voice.
            waitFor(hasTestTag(VOICE_PACK_DIALOG_TAG))
            notNow()
            compose.onNodeWithTag(VOICE_CHOICE_TAG).assertTextContains(h.context.getString(R.string.voice_indian_female))
            // Kept with the video on Continue, not before.
            assertThat(stored(project)?.voicePick).isNull()
            compose.onNodeWithTag(VOICE_PICK_CONTINUE_TAG).performScrollTo().performClick()
            compose.waitUntil(10_000) { stored(project)?.voicePick == VoicePick(VoiceChoice.INDIAN_FEMALE, SpokenLanguage.HINDI) }
            waitFor(hasTestTag(RECORDING_STOP_TAG), 20_000)
            Thread.sleep(RECORD_MS)
            compose.onNodeWithTag(RECORDING_STOP_TAG).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(20_000) { recorded(project) != null }
            // Its words would need the pack: asked again, Not now keeps the recording as it is.
            Thread.sleep(2_000)
            notNow()
        }
        // Opened again with nothing kept with the screen: the video's own pick.
        ActivityScenario.launch(MainActivity::class.java).use {
            openSheet()
            compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
            waitFor(hasTestTag(VOICE_PICK_CONTINUE_TAG))
            compose.onNodeWithTag(VOICE_LANGUAGE_TAG).assertTextContains(h.context.getString(R.string.voice_language_hindi))
            compose.onNodeWithTag(VOICE_CHOICE_TAG).assertTextContains(h.context.getString(R.string.voice_indian_female))
        }
        val clip = requireNotNull(recorded(project))
        assertThat(clip.voiceOver).isNull()
        val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.SMALL, "Voice sheet") {} }
        val done = (outcome as ExportOutcome.Done).done
        h.exported(done.uri)
        val file = h.keep(done.uri, "voice-pick-export.mp4")
        File(file.parentFile, "voice-pick-export.txt").writeText(
            "voice item start_ms=${clip.startMs} duration_ms=${clip.durationMs} voicePick=${stored(project)?.voicePick}\n",
        )
        val pcm = RenderHarness.decodeAudio(file)
        val start = clip.startMs / 1000.0
        val during = RenderHarness.toneDb(pcm, ToneMic.HZ, start + 0.3, start + clip.durationMs / 1000.0 - 0.2)
        val after = RenderHarness.toneDb(pcm, ToneMic.HZ, start + clip.durationMs / 1000.0 + 0.5, 9.5)
        RenderHarness.report("voice sheet export: tone %.1f dBFS in the voice item, %.1f dBFS after".format(Locale.ROOT, during, after))
        assertThat(during).isGreaterThan(-30.0)
        assertThat(after).isLessThan(-60.0)
    }

    @Test
    fun withChangeVoiceOffRecordVoiceRecordsAtOnce() {
        runBlocking { h.app.voiceChange.set(false) }
        val project = video()
        ActivityScenario.launch(MainActivity::class.java).use {
            openSheet()
            assertThat(shown(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
            compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
            waitFor(hasTestTag(RECORDING_PANEL_TAG))
            assertThat(shown(VOICE_PICK_CONTINUE_TAG)).isFalse()
            waitFor(hasTestTag(RECORDING_STOP_TAG), 20_000)
            Thread.sleep(1_500)
            compose.onNodeWithTag(RECORDING_STOP_TAG).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(20_000) { recorded(project) != null }
        }
        // Nothing was picked: the video keeps no voice of its own.
        assertThat(stored(project)?.voicePick).isNull()
    }

    /** A microphone that plays a steady tone at [HZ] in real time, so the voice item can be found in the export. */
    private class ToneMic : MicSource {
        override val sampleRate: Int = 44_100

        @Volatile
        override var silenced: Boolean = false

        @Volatile
        private var released = false
        private var startNs = 0L
        private var frames = 0L

        override fun start(): Boolean {
            startNs = System.nanoTime()
            return true
        }

        override fun read(buffer: ShortArray): Int {
            if (released) return -1
            val n = buffer.size
            val due = startNs + (frames + n) * 1_000_000_000L / sampleRate
            val wait = due - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            for (i in 0 until n) buffer[i] = (0.3 * sin(2 * PI * HZ * (frames + i) / sampleRate) * Short.MAX_VALUE).toInt().toShort()
            frames += n
            return n
        }

        override fun timestamp(): Pair<Long, Long>? = if (frames == 0L) null else frames to startNs + frames * 1_000_000_000L / sampleRate

        override fun release() {
            released = true
        }

        companion object {
            const val HZ = 440.0
        }
    }

    private companion object {
        const val RECORD_MS = 3_000L
    }
}
