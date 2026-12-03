package com.itsluminous.clearmovie.ui.help

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Instrumentation
import android.app.LocaleManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.capture.FloatingRecordButton
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.data.record.MicSources
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.di.RecordModule
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.Track
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.record.FakeMic
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.MIC_RATIONALE_TAG
import com.itsluminous.clearmovie.ui.editor.OTHER_APP_EXPLAIN_TAG
import com.itsluminous.clearmovie.ui.editor.OTHER_APP_OVERLAY_SKIP_TAG
import com.itsluminous.clearmovie.ui.editor.OTHER_APP_OVERLAY_TAG
import com.itsluminous.clearmovie.ui.editor.OTHER_APP_START_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PAUSE_BOTH_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_PAUSE_VOICE_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_RESUME_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_RESUME_VOICE_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_STOP_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.RECORD_OTHER_APP_OPTION
import com.itsluminous.clearmovie.ui.editor.addRowTag
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.RowType
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowHeaderTag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The help's pictures for "Music and your voice" (help/sections/add-music.json and the
 * five after it): adding a Music row and a song, its Volume, Fade, Trim and Lower for
 * talk, a Voice row and Record voice with its pauses, and Record from another app's two
 * questions and its floating Record button.
 *
 * Runs only when asked, as UxTour does (`-e uxtour <config>`, from scripts/help-shots.sh
 * with `UX_TESTS="help.SoundShots#tour"`), so CI never runs it. Test fixtures only: the
 * photos, videos and song are the test APK's fixtures, the microphone is [FakeMic] (a
 * quiet hum, never the emulator's microphone), and no frame or preset is used. Each
 * picture is saved with [ScreenNodes] beside it, in files/ux/<config>/.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SoundShots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val context: Context = h.context
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val args = InstrumentationRegistry.getArguments()
    private val config: String? = args.getString("uxtour")
    private val only: Set<String>? = args.getString("uxonly")?.split(',')?.toSet()
    private val manifest = mutableListOf<String>()
    private var floating: FloatingRecordButton? = null
    private var overlayBefore = "default"
    private var voiceChangeBefore: Boolean? = null
    private lateinit var out: File

    private fun s(id: Int) = context.getString(id)

    private fun prepare(): Boolean {
        if (config == null) return false
        out = File(checkNotNull(context.getExternalFilesDir(null)), "ux/$config").apply { mkdirs() }
        return true
    }

    @After
    fun tearDown() {
        if (config == null) return
        // Each step on its own, so one that fails never leaves the fixtures in the gallery.
        try {
            runCatching { File(out, "manifest.txt").appendText(manifest.joinToString("\n", postfix = "\n")) }
            runCatching { instrumentation.runOnMainSync { floating?.hide() } }
            runCatching { Intents.release() }
            RecordModule.testMics = null
            runCatching { shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $overlayBefore") }
            runCatching { runBlocking { voiceChangeBefore?.let { h.app.voiceChange.set(it) } } }
        } finally {
            // The permissions granted stay until scripts/ux-screens.sh clears the app's data, as UxTour's do.
            h.cleanUp()
        }
    }

    // ---- pictures, as UxTour takes them ------------------------------------------------------------

    private fun shot(
        name: String,
        what: String,
    ) {
        runCatching { compose.waitForIdle() }
        Thread.sleep(SETTLE_MS)
        // What the screen shows now, not the accessibility cache of an earlier state.
        runCatching { automation.waitForIdle(IDLE_MS, IDLE_TIMEOUT_MS) }
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        val full: Bitmap = automation.takeScreenshot()
        val bitmap = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        runCatching { ScreenNodes.write(automation, File(out, "$name.nodes.json"), full.width, full.height, 0.5f) }
            .onFailure { Log.w(TAG, "no screen nodes for $name", it) }
        manifest += "$name.png\t$what"
    }

    /** One state: [reach] gets there, then a picture. A failure is noted and the tour goes on. */
    private fun state(
        name: String,
        what: String,
        reach: () -> Unit,
    ) {
        val pictured = only == null || only.any { name.startsWith(it) }
        runCatching {
            reach()
            if (pictured) shot(name, what)
        }.onFailure {
            Log.w(TAG, "state $name failed", it)
            manifest += "$name.png\tFAILED: ${it.javaClass.simpleName}: ${it.message?.lineSequence()?.firstOrNull()}"
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------

    private fun shellOut(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun exists(matcher: SemanticsMatcher) =
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: ComposeNotIdleException) {
            false
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeout: Long = TIMEOUT_MS,
    ) = compose.waitUntil(timeout) { exists(matcher) }

    private fun tap(tag: String) {
        waitFor(hasTestTag(tag))
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun clickText(text: String) {
        waitFor(hasText(text))
        compose.onAllNodes(hasText(text)).onFirst().performClick()
        compose.waitForIdle()
    }

    /** Scrolls the bar to a button, so it is in sight. */
    private fun barShow(action: EditAction) {
        val t = barActionTag(action)
        waitFor(hasTestTag(BAR_TAG))
        val scroller = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG))
        if (exists(scroller)) runCatching { compose.onNode(scroller).performScrollToNode(hasTestTag(t)) }
        waitFor(hasTestTag(t))
    }

    private fun bar(action: EditAction) {
        barShow(action)
        compose.onNodeWithTag(barActionTag(action)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun closePanel() {
        when {
            exists(hasTestTag(PANEL_CANCEL_TAG)) -> compose.onNodeWithTag(PANEL_CANCEL_TAG).performClick()
            exists(hasTestTag(PANEL_DONE_TAG)) -> compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
        }
        compose.waitForIdle()
    }

    /** Nothing selected and no panel: a tap in the timeline's empty bottom-right corner. */
    private fun deselect() {
        closePanel()
        compose.onNodeWithTag(TIMELINE_TAG).performTouchInput { click(Offset(width - 6f, height - 6f)) }
        compose.waitForIdle()
    }

    private fun project(id: ProjectId): Project = checkNotNull(runBlocking { h.app.projectRepository.read(id) })

    private fun row(
        id: ProjectId,
        role: AudioRole,
    ): Track? = project(id).tracks.firstOrNull { it.audioRole == role }

    private fun clipsOn(
        id: ProjectId,
        role: AudioRole,
    ): List<AudioClip> = row(id, role)?.clips?.filterIsInstance<AudioClip>().orEmpty()

    /** What Files answers when a sound is chosen: the fixture song. */
    private fun filesAnswer(uri: Uri) {
        val data =
            Intent().apply {
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        intending(not(isInternal())).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    // ---- the pictures --------------------------------------------------------------------------------

    @Test
    fun tour() {
        assumeTrue("the help's pictures are taken only when asked", prepare())
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        if (Build.VERSION.SDK_INT >= 33) automation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        overlayBefore = shellOut("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
            .substringAfter(": ")
            .substringBefore(";")
            .trim()
            .takeIf { it in setOf("allow", "ignore", "deny", "default", "foreground") } ?: "default"
        voiceChangeBefore =
            runBlocking {
                h.app.voiceChange.on
                    .first()
            }
        runBlocking {
            h.app.settingsRepository.setMediaAccessAsked()
            h.app.settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            h.app.settingsRepository.setDynamicColor(false)
            // A new install's default: every recording keeps the speaker's own voice, with no voice sheet.
            h.app.voiceChange.set(false)
            h.app.projectRepository.close()
            h.app.projectRepository
                .projectList()
                .forEach { h.app.projectRepository.delete(it.id) }
        }
        // The floating button's question is asked only while ClearMovie may not draw over other apps.
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW default")
        // A short video of two photos and two videos, without a preset, so no frame shows.
        val made =
            ProjectFactory
                .blank(ProjectId(RandomIds.next()))
                .addToMain(
                    listOf(
                        h.photo(PHOTO_MS),
                        h.video("fixtures/clip_light.mp4"),
                        h.photo(PHOTO_MS, "fixtures/photo_blue.png"),
                        h.video("fixtures/clip_dark.mp4"),
                    ),
                )
        check(runBlocking { h.app.projectRepository.createDraft(made, inEditor = true) })
        val id = made.id
        // A made-up 12-second tune, written here (the fixtures' only sound is 3 seconds of speech).
        val song = h.insert("tune.wav", "audio/wav") { tune() }
        RecordModule.testMics = MicSources { FakeMic() }
        Intents.init()

        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(hasTestTag(PREVIEW_TAG))
            Thread.sleep(1_500)
            if (exists(hasTestTag(TIMELINE_ROWS_TOGGLE_TAG))) tap(TIMELINE_ROWS_TOGGLE_TAG)

            // ---- add music -----------------------------------------------------------------------------
            state("sound-editor", "The editor, nothing selected, Add row in sight") {
                deselect()
                barShow(EditAction.ADD_ROW)
            }
            state("sound-add-row", "Add a row, slid up to Music and Voice") {
                bar(EditAction.ADD_ROW)
                waitFor(hasTestTag(addRowTag(RowType.VOICE)))
                compose.onNodeWithTag(addRowTag(RowType.VOICE)).performScrollTo()
            }
            state("sound-music-row", "A new Music row, selected") {
                compose.onNodeWithTag(addRowTag(RowType.MUSIC)).performScrollTo()
                tap(addRowTag(RowType.MUSIC))
                waitFor(hasTestTag(barActionTag(EditAction.ADD_HERE)))
            }
            state("sound-music-sheet", "Add here on the Music row") {
                bar(EditAction.ADD_HERE)
                waitFor(hasTestTag(insertOptionTag("sound")))
            }
            filesAnswer(song)
            state("sound-music-added", "The song on the Music row, selected") {
                tap(insertOptionTag("sound"))
                compose.waitUntil(TIMEOUT_MS) { clipsOn(id, AudioRole.MUSIC).isNotEmpty() }
                waitFor(hasTestTag(clipTag(clipsOn(id, AudioRole.MUSIC).first().id)))
                Thread.sleep(1_500)
            }
            val music: ClipId? = clipsOn(id, AudioRole.MUSIC).firstOrNull()?.id
            // Files is answered; Android's own screen-share question later is not.
            runCatching { Intents.release() }

            // ---- volume, fade, trim, lower for talk ----------------------------------------------------
            if (music != null) {
                state("sound-music-bar", "The song selected: its buttons") {
                    if (!exists(hasTestTag(barActionTag(EditAction.FADE)))) tap(clipTag(music))
                    waitFor(hasTestTag(barActionTag(EditAction.VOLUME)))
                }
                state("sound-volume", "Music: Volume") { bar(EditAction.VOLUME) }
                state("sound-fade", "Music: Fade") {
                    closePanel()
                    bar(EditAction.FADE)
                }
                state("sound-trim", "Music: Trim") {
                    closePanel()
                    bar(EditAction.TRIM)
                }
                state("sound-talk-button", "The song selected, the bar at Lower for talk") {
                    closePanel()
                    barShow(EditAction.LOWER_MUSIC)
                }
                state("sound-talk", "Lower for talk on the music") {
                    compose.onNodeWithTag(barActionTag(EditAction.LOWER_MUSIC)).performSemanticsAction(SemanticsActions.OnClick)
                    waitFor(hasTestTag(PANEL_TAG))
                }
                closePanel()
            }

            // ---- record voice ------------------------------------------------------------------------
            runCatching { deselect() }
            state("sound-voice-row", "A new Voice row, selected") {
                bar(EditAction.ADD_ROW)
                waitFor(hasTestTag(addRowTag(RowType.VOICE)))
                compose.onNodeWithTag(addRowTag(RowType.VOICE)).performScrollTo()
                tap(addRowTag(RowType.VOICE))
                waitFor(hasTestTag(barActionTag(EditAction.ADD_HERE)))
            }
            val voiceRow: TrackId? = row(id, AudioRole.VOICE)?.id

            fun openVoiceSheet() {
                if (exists(hasTestTag(insertOptionTag(RECORD_OPTION)))) return
                if (!exists(hasTestTag(barActionTag(EditAction.ADD_HERE))) && voiceRow != null) {
                    // The Voice row chosen by its icon, so the bar shows Add here.
                    deselect()
                    tap(rowHeaderTag(voiceRow.value))
                }
                bar(EditAction.ADD_HERE)
                waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
            }
            state("sound-voice-sheet", "Add here on the Voice row") { openVoiceSheet() }
            state("sound-mic", "Use the microphone? (asked before Android's own question)") {
                tap(insertOptionTag(RECORD_OPTION))
                waitFor(hasTestTag(MIC_RATIONALE_TAG))
            }
            // Android's own question is not pictured: Not now, then the permission given as a test gives it.
            if (exists(hasTestTag(MIC_RATIONALE_TAG))) clickText(s(R.string.media_access_not_now))
            automation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
            state("sound-countdown", "Get ready: the countdown") {
                openVoiceSheet()
                tap(insertOptionTag(RECORD_OPTION))
                waitFor(hasTestTag(RECORDING_PANEL_TAG))
            }
            state("sound-recording", "Recording") {
                waitFor(hasTestTag(RECORDING_STOP_TAG), RECORD_TIMEOUT_MS)
                waitFor(hasTestTag(RECORDING_PAUSE_VOICE_TAG), RECORD_TIMEOUT_MS)
                Thread.sleep(2_500)
            }
            state("sound-voice-paused", "Pause voice: the video plays on") {
                tap(RECORDING_PAUSE_VOICE_TAG)
                waitFor(hasTestTag(RECORDING_RESUME_VOICE_TAG))
                Thread.sleep(1_000)
            }
            state("sound-both-paused", "Pause both: the video and the voice") {
                tap(RECORDING_PAUSE_BOTH_TAG)
                waitFor(hasTestTag(RECORDING_RESUME_TAG))
            }
            state("sound-voice-placed", "Stop: the voice on its row") {
                tap(RECORDING_RESUME_TAG)
                waitFor(hasTestTag(RECORDING_RESUME_VOICE_TAG), RECORD_TIMEOUT_MS)
                tap(RECORDING_RESUME_VOICE_TAG)
                waitFor(hasTestTag(RECORDING_PAUSE_VOICE_TAG), RECORD_TIMEOUT_MS)
                Thread.sleep(1_500)
                runCatching { tap(RECORDING_STOP_TAG) }
                compose.waitUntil(RECORD_TIMEOUT_MS) { !exists(hasTestTag(RECORDING_PANEL_TAG)) }
                compose.waitUntil(RECORD_TIMEOUT_MS) { clipsOn(id, AudioRole.VOICE).isNotEmpty() }
                Thread.sleep(1_500)
            }

            // What the editor behind the other-app questions holds: the voice items just recorded.
            manifest += "voice-items\t${clipsOn(id, AudioRole.VOICE).size} on the Voice row before Record from another app"

            // ---- record from another app ---------------------------------------------------------------
            state("sound-other-explain", "Record from another app? (what happens)") {
                openVoiceSheet()
                tap(insertOptionTag(RECORD_OTHER_APP_OPTION))
                waitFor(hasTestTag(OTHER_APP_EXPLAIN_TAG))
            }
            state("sound-other-overlay", "Show a small Record button?") {
                tap(OTHER_APP_START_TAG)
                waitFor(hasTestTag(OTHER_APP_OVERLAY_TAG))
            }
            // Android's screen-share question: seen only for its words (never in the help's pictures), then turned down.
            if (exists(hasTestTag(OTHER_APP_OVERLAY_SKIP_TAG))) {
                tap(OTHER_APP_OVERLAY_SKIP_TAG)
                Thread.sleep(3_000)
                state("sound-other-consent", "Android's screen-share question (words only)") {}
                automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                Thread.sleep(1_500)
            }
        }

        // ---- the floating Record button, over the phone's home screen ------------------------------------
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(2_000)
        val target = OtherAppTarget(id, null, 0)
        val now = MutableStateFlow<OtherAppState>(OtherAppState.Ready(target))
        state("sound-floating", "The floating Record button over another app") {
            instrumentation.runOnMainSync {
                floating =
                    FloatingRecordButton(inAppLanguage(), now, SystemClock::elapsedRealtime, onRecord = {}, onStop = {}, onBack = {})
                        .also { check(it.show()) }
            }
            Thread.sleep(1_500)
        }
        state("sound-floating-recording", "The floating button while it records: Stop and the time") {
            now.value = OtherAppState.Recording(target, SystemClock.elapsedRealtime() - 7_000)
            Thread.sleep(1_500)
        }
        instrumentation.runOnMainSync { floating?.hide() }
        floating = null
    }

    /**
     * The app's context in the in-app language, as the capture service's own context is: the
     * instrumentation's application context keeps the phone's language.
     */
    private fun inAppLanguage(): Context {
        if (Build.VERSION.SDK_INT < 33) return context
        val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
        if (locales == null || locales.isEmpty) return context
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocales(locales) })
    }

    /** A 12-second tune of plucked notes, as a WAV file: made by the test, so nothing personal. */
    private fun tune(): InputStream {
        val rate = 22_050
        val notes = doubleArrayOf(262.0, 330.0, 392.0, 523.0, 392.0, 330.0, 294.0, 349.0)
        val samples = rate * TUNE_SECONDS
        val pcm = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        val beat = rate / 2
        for (i in 0 until samples) {
            val note = notes[(i / beat) % notes.size]
            val t = (i % beat).toDouble() / rate
            val swell = 0.55 + 0.45 * sin(2 * PI * i / (rate * 6.0))
            val v = swell * exp(-3.0 * t) * sin(2 * PI * note * i / rate)
            pcm.putShort((v * 0.6 * Short.MAX_VALUE).toInt().toShort())
        }
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVE".toByteArray())
        head
            .put("fmt ".toByteArray())
            .putInt(16)
            .putShort(1)
            .putShort(1)
            .putInt(rate)
            .putInt(rate * 2)
            .putShort(2)
            .putShort(16)
        head.put("data".toByteArray()).putInt(samples * 2)
        return ByteArrayInputStream(head.array() + pcm.array())
    }

    private companion object {
        const val TUNE_SECONDS = 12
        const val PHOTO_MS = 6_000L
        const val TAG = "SoundShots"
        const val TIMEOUT_MS = 10_000L
        const val RECORD_TIMEOUT_MS = 30_000L
        const val SETTLE_MS = 700L
        const val IDLE_MS = 300L
        const val IDLE_TIMEOUT_MS = 3_000L
    }
}
