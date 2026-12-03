package com.itsluminous.clearmovie.ui.help

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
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
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.data.preset.SlotStatus
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_EXPORT_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.MIC_CONTINUE_TAG
import com.itsluminous.clearmovie.ui.editor.MIC_OFF_TAG
import com.itsluminous.clearmovie.ui.editor.MIC_RATIONALE_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.addRowTag
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.RowType
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.export.EXPORT_CLOSE_TAG
import com.itsluminous.clearmovie.ui.export.EXPORT_STOP_TAG
import com.itsluminous.clearmovie.ui.export.ExportSheet
import com.itsluminous.clearmovie.ui.export.ExportSheetActions
import com.itsluminous.clearmovie.ui.export.ExportStep
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import com.itsluminous.clearmovie.ui.preset.SETUP_LIST_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_CRASH_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_LIST_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_VERSION_TAG
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The help's pictures for "Save and share" (find-in-gallery, stop-saving) and
 * "If something goes wrong" (help/sections/missing-photo.json and the seven after it)
 * that UxTour does not take: a photo deleted from the gallery, as the editor shows it
 * and as Save refuses it; the microphone turned off for good; the editor brought back
 * after ClearMovie stopped; Settings after a crash; a preset whose frame file is gone,
 * on its banner, Save, repair screen and Home card; and Stop saving's question.
 *
 * Runs only when asked, as UxTour does (`-e uxtour <config>` names the folder the
 * pictures go to, `files/ux/<config>/`), and only on an emulator, because it deletes the
 * app's videos as the other help tours do. scripts/help-shots.sh runs it with
 * `UX_TESTS="help.SaveTroubleShots#tour UxTour#stateless"`, first, right after
 * scripts/ux-screens.sh has cleared the app's data, so the microphone has never been
 * allowed. Test fixtures only. At the end it puts back the microphone's "don't ask
 * again" flag as it found it, Change voice, the theme and the wallpaper colours, binds
 * the preset's frame again if it broke it, and removes its stand-in crash (a crash
 * already kept is left alone, and the crash picture is then not taken), its videos and
 * the fixtures it put in the gallery. Like the other help tours it leaves photo access
 * granted and asked, and the preset adopted and bound to the fixtures, for the next data
 * clear (scripts/ux-screens.sh clears it before every language).
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SaveTroubleShots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val context: Context = h.context
    private val app = h.app
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val args = InstrumentationRegistry.getArguments()
    private val config: String? = args.getString("uxtour")
    private val only: Set<String>? = args.getString("uxonly")?.split(',')?.toSet()
    private val manifest = mutableListOf<String>()
    private var micFlagSet = false
    private var settingsBefore: AppSettings? = null
    private var voiceChangeBefore: Boolean? = null
    private var crashStaged = false
    private var presetBroken = false
    private lateinit var out: File

    private fun s(id: Int) = context.getString(id)

    @After
    fun tearDown() {
        if (config == null) return
        // Each step on its own, so one that fails never leaves the others undone.
        try {
            runCatching { File(out, "manifest.txt").appendText(manifest.joinToString("\n", postfix = "\n")) }
            if (micFlagSet) runCatching { shell("pm clear-permission-flags ${context.packageName} $MIC user-fixed") }
            if (crashStaged) {
                runCatching { app.crashLog.clear() }
                runCatching { app.crashLog.takeCrashMark() }
            }
            if (presetBroken) {
                runCatching {
                    runBlocking { app.presetStore.bindSlot(h.presetId, PresetSlot.FRAME, h.insert("fixtures/frame.mp4", "video/mp4")) }
                }
            }
            runCatching {
                runBlocking {
                    settingsBefore?.let {
                        app.settingsRepository.setThemeMode(it.themeMode)
                        app.settingsRepository.setDynamicColor(it.dynamicColor)
                    }
                    voiceChangeBefore?.let { app.voiceChange.set(it) }
                }
            }
        } finally {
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) automation.clearCache()
        var taken: Bitmap? = null
        repeat(SHOT_TRIES) {
            if (taken == null) taken = automation.takeScreenshot() ?: null.also { Thread.sleep(SETTLE_MS) }
        }
        val full: Bitmap = checkNotNull(taken) { "no screenshot" }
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

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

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

    private fun bar(action: EditAction) {
        val t = barActionTag(action)
        waitFor(hasTestTag(BAR_TAG))
        val scroller = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG))
        if (exists(scroller)) runCatching { compose.onNode(scroller).performScrollToNode(hasTestTag(t)) }
        tap(t)
    }

    /** Nothing selected and no panel: a tap in the timeline's empty bottom-right corner. */
    private fun deselect() {
        when {
            exists(hasTestTag(PANEL_CANCEL_TAG)) -> compose.onNodeWithTag(PANEL_CANCEL_TAG).performClick()
            exists(hasTestTag(PANEL_DONE_TAG)) -> compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
        }
        compose.onNodeWithTag(TIMELINE_TAG).performTouchInput { click(Offset(width - 6f, height - 6f)) }
        compose.waitForIdle()
    }

    private fun closeSheet() {
        if (exists(hasTestTag(EXPORT_CLOSE_TAG))) tap(EXPORT_CLOSE_TAG)
    }

    /** A launch that reopens the editor: its rows and the preview's first picture. */
    private fun waitForEditor() {
        compose.waitUntil(LAUNCH_TIMEOUT_MS) { exists(hasTestTag(EDITOR_TIMELINE_TAG)) }
        Thread.sleep(THUMBS_MS)
    }

    /** A short video without a preset: three photos and a video. */
    private fun blankVideo(
        id: String,
        name: String,
        second: PhotoClip = h.photo(PHOTO_MS, "fixtures/photo_blue.png"),
    ) = ProjectFactory
        .blank(ProjectId(id))
        .addToMain(listOf(h.photo(PHOTO_MS), h.video("fixtures/clip_light.mp4"), second, h.photo(PHOTO_MS, "fixtures/photo_target.png")))
        .rename(name)

    // ---- the pictures --------------------------------------------------------------------------------

    @Test
    fun tour() {
        assumeTrue("the help's pictures are taken only when asked", config != null)
        // It deletes the app's videos and changes its settings: never on a real phone.
        assumeTrue("the help's pictures are taken on an emulator only", ExportHarness.isEmulator())
        out = File(checkNotNull(context.getExternalFilesDir(null)), "ux/$config").apply { mkdirs() }
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        runBlocking {
            settingsBefore = app.settingsRepository.settings.first()
            voiceChangeBefore = app.voiceChange.on.first()
        }
        runBlocking {
            app.settingsRepository.setMediaAccessAsked()
            app.settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            app.settingsRepository.setDynamicColor(false)
            // A new install's default: Record voice asks no language or voice first.
            app.voiceChange.set(false)
            app.projectRepository.close()
            app.projectRepository.projectList().forEach { app.projectRepository.delete(it.id) }
        }
        missingPhoto()
        broughtBackAndMicrophone()
        afterCrash()
        brokenPreset()
        stopQuestion()
    }

    /** A photo deleted from the gallery after it was added: red on the row, Replace first, and Save refused. */
    private fun missingPhoto() {
        val goneId = ClipId("help-gone-photo")
        val goneUri = h.insert("fixtures/photo_quadrants.png", "image/png")
        val gone = PhotoClip(goneId, MediaRef.Store(goneUri.toString()), PHOTO_MS)
        check(runBlocking { app.projectRepository.createDraft(blankVideo("help-missing", "Dadi's birthday", gone), inEditor = true) })
        context.contentResolver.delete(goneUri, null, null)
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForEditor()
            state("trouble-missing", "A photo deleted from the gallery, selected: red on the row, Replace and Delete first") {
                tap(clipTag(goneId))
                waitFor(hasTestTag(barActionTag(EditAction.REPLACE)))
            }
            state("trouble-missing-blocked", "Save video with a photo deleted from the gallery: You can't save it yet") {
                deselect()
                tap(EDITOR_EXPORT_TAG)
                waitFor(hasText(s(R.string.export_blocked_missing)))
            }
            closeSheet()
        }
    }

    /**
     * A video edited, then ClearMovie stopped without a crash: the editor opens again at once with "We brought
     * back your last video". Then Record voice with the microphone refused for good.
     */
    private fun broughtBackAndMicrophone() {
        check(runBlocking { app.projectRepository.createDraft(blankVideo("help-back", "Dadi's birthday"), inEditor = true) })
        // An edit after the video was opened, written as autosave writes it.
        Thread.sleep(EDIT_GAP_MS)
        check(app.projectRepository.update { it.rename("Dadi's 80th birthday") })
        runBlocking { app.projectRepository.flush() }
        // Android will not ask about the microphone again (as after "Don't allow" twice).
        val micAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // Only a flag this tour sets is cleared again: one the phone already had stays.
        val alreadyFixed =
            shell("dumpsys package ${context.packageName}")
                .lineSequence()
                .any { it.contains("$MIC:") && it.contains("USER_FIXED") }
        if (!micAllowed && !alreadyFixed) {
            shell("pm set-permission-flags ${context.packageName} $MIC user-fixed")
            micFlagSet = true
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            state("trouble-brought-back", "The editor opened again by itself: We brought back your last video") {
                compose.waitUntil(LAUNCH_TIMEOUT_MS) { exists(hasText(s(R.string.editor_brought_back))) }
                // The row's pictures, while the message (about 4 seconds) still shows.
                Thread.sleep(BACK_MS)
            }
            waitForEditor()
            state("trouble-mic-off", "Record voice with the microphone off for good: The microphone is off for ClearMovie") {
                check(!micAllowed) { "the microphone is already allowed: run right after the app's data is cleared" }
                // The message of the picture before has gone, so it does not show behind this one.
                runCatching { compose.waitUntil(MESSAGE_GONE_MS) { !exists(hasText(s(R.string.editor_brought_back))) } }
                deselect()
                bar(EditAction.ADD_ROW)
                waitFor(hasTestTag(addRowTag(RowType.VOICE)))
                compose.onNodeWithTag(addRowTag(RowType.VOICE)).performScrollTo()
                tap(addRowTag(RowType.VOICE))
                bar(EditAction.ADD_HERE)
                tap(insertOptionTag(RECORD_OPTION))
                waitFor(hasTestTag(MIC_RATIONALE_TAG))
                tap(MIC_CONTINUE_TAG)
                waitFor(hasTestTag(MIC_OFF_TAG))
            }
            if (exists(hasTestTag(MIC_OFF_TAG))) clickText(s(R.string.action_close))
        }
    }

    /** ClearMovie crashed last time: it starts at Home, and Settings offers the crash details. */
    private fun afterCrash() {
        // A crash already kept is someone's real report: leave it, and take no picture.
        val kept = app.crashLog.last() != null || app.crashLog.crashedLastTime()
        if (!kept) {
            app.crashLog.record(Thread.currentThread(), IllegalStateException("A help picture's stand-in: not a real crash"))
            crashStaged = true
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            state("trouble-crash-settings", "Settings after a crash: About with Share crash details") {
                check(!kept) { "a crash is already kept on this device: it is left as it is" }
                compose.waitUntil(LAUNCH_TIMEOUT_MS) { exists(hasTestTag(HOME_LIST_TAG)) }
                compose.onNode(hasContentDescription(s(R.string.action_settings))).performClick()
                waitFor(hasTestTag(SETTINGS_LIST_TAG))
                waitFor(hasText(s(R.string.settings_storage_presets)))
                waitFor(hasTestTag(SETTINGS_CRASH_TAG))
                // To the very end (the version), so the crash row sits above the gesture bar.
                compose.onNodeWithTag(SETTINGS_VERSION_TAG).performScrollTo()
            }
        }
        if (crashStaged) {
            app.crashLog.clear()
            app.crashLog.takeCrashMark()
            crashStaged = false
        }
    }

    /** A video from the preset whose frame file was deleted: the editor's banner, Save, the repair screen, Home. */
    private fun brokenPreset() {
        h.bindPreset()
        val items = listOf(h.photo(PHOTO_MS), h.video("fixtures/clip_light.mp4"), h.photo(PHOTO_MS, "fixtures/photo_blue.png"))
        h.project(items, "Dadi's birthday", caption = null, inEditor = true)
        runBlocking {
            presetBroken =
                (app.presetStore.status(h.presetId).slots[PresetSlot.FRAME] as? SlotStatus.Ready)?.binding?.file?.delete() == true
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForEditor()
            state("trouble-preset-banner", "A video whose preset frame file was deleted: A preset file needs fixing, Fix it") {
                waitFor(hasText(s(R.string.editor_fix_preset)))
                // The preview's own message (the frame can't be played) goes after a few seconds: the banner alone.
                runCatching { compose.waitUntil(MESSAGE_GONE_MS) { !exists(hasText(s(R.string.editor_part_unavailable))) } }
            }
            state("trouble-preset-blocked", "Save video with the preset's frame file deleted: You can't save it yet") {
                tap(EDITOR_EXPORT_TAG)
                waitFor(hasText(s(R.string.export_blocked_preset)))
            }
            closeSheet()
            state("trouble-preset-repair", "Fix it: the preset's repair screen, the frame to choose again") {
                clickText(s(R.string.editor_fix_preset))
                waitFor(hasTestTag(SETUP_LIST_TAG))
                waitFor(hasText(s(R.string.preset_repair_title)))
            }
            state("trouble-preset-home", "Home: the preset's card says a file is missing") {
                Espresso.pressBackUnconditionally()
                waitFor(hasTestTag(EDITOR_TIMELINE_TAG))
                Espresso.pressBackUnconditionally()
                compose.waitUntil(LAUNCH_TIMEOUT_MS) {
                    exists(hasTestTag(HOME_LIST_TAG)) && exists(hasText(s(R.string.preset_event_frame_name)))
                }
            }
        }
    }

    /** Stop saving tapped while a video saves: the question before it stops. */
    private fun stopQuestion() {
        val none =
            object : ExportSheetActions {
                override fun save(quality: ExportQuality) = Unit

                override fun stop() = Unit

                override fun hide() = Unit

                override fun close() = Unit

                override fun play() = Unit

                override fun share() = Unit

                override fun tryAgain() = Unit

                override fun replaceOther() = Unit
            }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            state("save-stop-sheet", "Saving, 42% with time left (a stand-in)") {
                scenario.onActivity {
                    it.enableEdgeToEdge()
                    it.setContent {
                        ClearMovieTheme(themeMode = ThemeMode.SYSTEM, dynamicColor = false) {
                            Surface(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {}
                            ExportSheet(ExportStep.Running(42, 3, restarted = false), null, none)
                        }
                    }
                }
                waitFor(hasTestTag(EXPORT_STOP_TAG))
            }
            state("save-stop-confirm", "Stop saving tapped: Stop saving this video?") {
                tap(EXPORT_STOP_TAG)
                waitFor(hasText(s(R.string.export_stop_confirm_title)))
            }
        }
    }

    private companion object {
        const val TAG = "SaveTroubleShots"
        const val TIMEOUT_MS = 8_000L
        const val LAUNCH_TIMEOUT_MS = 20_000L
        const val SETTLE_MS = 700L
        const val THUMBS_MS = 3_000L
        const val SHOT_TRIES = 5
        const val PHOTO_MS = 3_000L
        const val EDIT_GAP_MS = 50L
        const val BACK_MS = 1_500L
        const val MIC = Manifest.permission.RECORD_AUDIO

        /** A message (snackbar) shows for about 4 seconds. */
        const val MESSAGE_GONE_MS = 10_000L
    }
}
