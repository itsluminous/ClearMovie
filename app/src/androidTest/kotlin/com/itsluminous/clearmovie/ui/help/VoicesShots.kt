package com.itsluminous.clearmovie.ui.help

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.data.project.OpenResult
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.BuiltInVoice
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_MENU_SETTINGS_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_MORE_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.TYPE_WORDS_OPTION
import com.itsluminous.clearmovie.ui.editor.VOICE_CHOICE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_LANGUAGE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_MAKE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_DOWNLOAD_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_HIDE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_PROGRESS_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PICK_CONTINUE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_TYPED_TAG
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.hindiOptionTag
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_AGREE_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_KEY_FIELD_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_NOTICE_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_HINDI_HD_CONFIRM_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_HINDI_HD_DOWNLOAD_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_HINDI_HD_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_LIST_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_STANDARD_HINDI_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_VOICE_CHANGE_TAG
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The help's pictures for "Change the voice" (help/sections/turn-on-change-voice.json and the
 * five after it): Settings' Change voice and Gemini voices (the notice, and the key's field,
 * always empty), a voice item's Change voice panel and its voice list, the voice pack's question
 * and its download, the words found and the voice being made, the Hindi speech choice, the voice
 * row's sheet, the voice sheet before recording, Type the words, and Settings > Storage.
 *
 * Runs only when asked, as UxTour does (`-e uxtour <config>`, from scripts/help-shots.sh with
 * `UX_TESTS="help.VoicesShots#tour"`), so CI never runs it. Test fixtures only: the photos and
 * videos are the test APK's fixtures and the voice item is its `speech.m4a`. No Gemini key is ever
 * typed, read or saved: the key's field is pictured empty, and the test fails rather than picture
 * one with a key. The voice pack is downloaded for real from the app's own address, so the device
 * must be online (about 150 MB, once per language, since ux-screens.sh clears the app's data);
 * use an emulator of your own. The Hindi choice shows only on a phone with about 4 GB of memory or
 * more: start the emulator with `-memory 4096`. Each picture is saved with [ScreenNodes] beside it,
 * in files/ux/<config>/.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class VoicesShots {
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
    private var voiceChangeBefore: Boolean? = null
    private var geminiOnBefore: Boolean? = null
    private lateinit var out: File
    private val voiceRow = TrackId("voices-row")
    private val voiceItem = ClipId("voices-rec")

    /** The app's own words in the in-app language ux-screens.sh set, as the screen shows them. */
    private val ui: Context by lazy { inAppLanguage() }

    private fun s(id: Int) = ui.getString(id)

    /** The app's context in the in-app language (the instrumentation's context may keep the phone's). */
    private fun inAppLanguage(): Context {
        if (Build.VERSION.SDK_INT < 33) return context
        val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
        if (locales == null || locales.isEmpty) return context
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocales(locales) })
    }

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
            // Gemini voices as they were (a key is never saved here: the tour refuses to run with one).
            runCatching { runBlocking { if (geminiOnBefore == true) h.app.gemini.agree() else h.app.gemini.turnOff() } }
            runCatching { runBlocking { voiceChangeBefore?.let { h.app.voiceChange.set(it) } } }
        } finally {
            // The voice pack stays until scripts/ux-screens.sh clears the app's data.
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

    /** Opens a dropdown ([field]) and picks its [option] (the option's name, lower case). */
    private fun pick(
        field: String,
        option: String,
    ) {
        waitFor(hasTestTag(field))
        compose.onNodeWithTag(field).performClick()
        waitFor(hasTestTag("${field}_$option"))
        compose.onNodeWithTag("${field}_$option").performClick()
        compose.waitForIdle()
    }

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

    /**
     * The voice engine at work: its status line in sight, once it says [working] (after "Getting the
     * voice engine ready", which a short job may skip past; then the picture shows that).
     */
    private fun atWork(
        name: String,
        working: Int,
    ) {
        compose.waitUntil(TIMEOUT_MS) { exists(hasText(s(working))) || exists(hasText(s(R.string.voice_engine_loading))) }
        runCatching { compose.waitUntil(TIMEOUT_MS) { exists(hasText(s(working))) } }
            .onFailure { manifest += "$name\tNOTE: still getting the engine ready, not yet ${s(working)}" }
        runCatching { panelToEnd() }
    }

    /** The open panel scrolled to its end, so its last buttons (or the status under the words) show whole. */
    private fun panelToEnd() {
        val scroller = hasScrollAction() and hasAnyDescendant(hasTestTag(VOICE_LANGUAGE_TAG))
        compose.onAllNodes(scroller).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, PANEL_END_PX) }
        compose.waitForIdle()
    }

    /** Scrolls Settings so the top of [tag]'s row is [topPx] below the top of the list. */
    private fun settingsAt(
        tag: String,
        topPx: Float,
    ) {
        waitFor(hasTestTag(tag))
        compose.onNodeWithTag(tag).performScrollTo()
        val list = compose.onNodeWithTag(SETTINGS_LIST_TAG).fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val dy = row.top - list.top - topPx
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dy) }
        compose.waitForIdle()
    }

    private fun openSettings() {
        tap(EDITOR_MORE_TAG)
        tap(EDITOR_MENU_SETTINGS_TAG)
        waitFor(hasTestTag(SETTINGS_LIST_TAG))
    }

    private fun backToEditor() {
        compose.onAllNodes(hasContentDescription(s(R.string.action_back))).onFirst().performClick()
        waitFor(hasTestTag(PREVIEW_TAG))
        compose.waitForIdle()
    }

    /** Never a picture of a Gemini key: none is saved, and the key's field holds nothing. */
    private fun checkNoKey() {
        val saved = h.app.gemini.state.value
        check(saved != null && saved.keyEnd == null) { "a Gemini key is saved" }
        val field = compose.onNodeWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).fetchSemanticsNode()
        val text =
            field.config
                .getOrNull(SemanticsProperties.EditableText)
                ?.text
                .orEmpty()
        check(text.isEmpty()) { "the Gemini key field is not empty" }
    }

    /**
     * Puts a recording with speech in place of the fixture's sound on the voice row: [SPOKEN] said by the voice
     * pack's Indian female voice, as the app makes a voice, into the project's own media folder.
     */
    private fun speakRecording(id: ProjectId) {
        val spoken =
            h.app.voiceTools
                .get()
                .speak(id, listOf(VoicePhrase(0, SPOKEN)), BuiltInVoice.INDIAN_FEMALE, SpokenLanguage.ENGLISH, null) {}
        val repository = h.app.projectRepository
        check(runBlocking { repository.open(id) } is OpenResult.Opened)
        val clip = checkNotNull(recordingClip(voiceItem, spoken.media, startMs = 1_000, recordedMs = spoken.lengthMs, videoEndMs = END_MS))
        check(repository.update { p -> p.copy(tracks = p.tracks.map { if (it.id == voiceRow) it.copy(clips = listOf(clip)) else it }) })
        check(runBlocking { repository.flush() })
    }

    /** The app's language as ux-screens.sh set it: Hindi and Hinglish type Hindi words. */
    private fun hindiApp(): Boolean {
        val locale = ui.resources.configuration.locales[0]
        return locale.language == "hi"
    }

    // ---- the pictures --------------------------------------------------------------------------------

    @Test
    fun tour() {
        assumeTrue("the help's pictures are taken only when asked", prepare())
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        voiceChangeBefore =
            runBlocking {
                h.app.voiceChange.on
                    .first()
            }
        runBlocking {
            h.app.settingsRepository.setMediaAccessAsked()
            h.app.settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            h.app.settingsRepository.setDynamicColor(false)
            // A new install's default: Change voice off, and no Gemini voices or key.
            h.app.voiceChange.set(false)
            // Never a real key: on a device that has one saved, the tour stops rather than remove it.
            val access = h.app.gemini
            val read = access.state.filterNotNull()
            val gemini = withTimeout(LONG_MS) { read.first() }
            check(gemini.keyEnd == null) { KEY_SAVED }
            geminiOnBefore = gemini.on
            h.app.gemini.turnOff()
            h.app.projectRepository.close()
            h.app.projectRepository
                .projectList()
                .forEach { h.app.projectRepository.delete(it.id) }
        }
        // A short video of two photos and a video, with a voice row holding a 3-second recording (the fixture's speech).
        val id = ProjectId(RandomIds.next())
        val ref = MediaRef.Copied(VoiceRecordingFiles.nameFor("voicesshotsrecording"))
        val file = h.app.appFiles.copiedFile(id, ref)
        file.parentFile?.mkdirs()
        instrumentation.context.assets
            .open("fixtures/speech.m4a")
            .use { input -> file.outputStream().use { input.copyTo(it) } }
        val recordedMs =
            MediaMetadataRetriever().use {
                it.setDataSource(file.path)
                checkNotNull(it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            }
        val main = listOf(h.photo(PHOTO_MS), h.video("fixtures/clip_light.mp4"), h.photo(PHOTO_MS, "fixtures/photo_blue.png"))
        val clip = checkNotNull(recordingClip(voiceItem, ref, startMs = 1_000, recordedMs = recordedMs, videoEndMs = END_MS))
        val made =
            ProjectFactory
                .blank(id)
                .addToMain(main)
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .addRecording(clip, voiceRow)
        check(runBlocking { h.app.projectRepository.createDraft(made, inEditor = true) })

        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(hasTestTag(PREVIEW_TAG), LONG_MS)
            Thread.sleep(1_500)
            if (exists(hasTestTag(TIMELINE_ROWS_TOGGLE_TAG))) tap(TIMELINE_ROWS_TOGGLE_TAG)

            // ---- Settings: Change voice, then Gemini voices ----------------------------------------
            state("voices-settings-off", "Settings at Voice: Change voice off (a new install)") {
                openSettings()
                settingsAt(SETTINGS_VOICE_CHANGE_TAG, SETTINGS_TOP_PX)
            }
            state("voices-settings-on", "Change voice on: Gemini voices shows under it") {
                tap(SETTINGS_VOICE_CHANGE_TAG)
                waitFor(hasTestTag(SETTINGS_GEMINI_TAG))
                settingsAt(SETTINGS_VOICE_CHANGE_TAG, SETTINGS_TOP_PX)
            }
            state("voices-gemini-notice", "Use Gemini voices? (before Agree)") {
                tap(SETTINGS_GEMINI_TAG)
                waitFor(hasTestTag(SETTINGS_GEMINI_NOTICE_TAG))
            }
            state("voices-gemini-key", "Gemini voices on: the key's field, empty") {
                tap(SETTINGS_GEMINI_AGREE_TAG)
                waitFor(hasTestTag(SETTINGS_GEMINI_KEY_FIELD_TAG))
                settingsAt(SETTINGS_VOICE_CHANGE_TAG, SETTINGS_TOP_PX)
                checkNoKey()
            }
            // Off again, so the rest of the tour is as a phone without Gemini voices.
            runCatching {
                if (h.app.gemini.state.value
                        ?.on == true
                ) {
                    tap(SETTINGS_GEMINI_TAG)
                }
                compose.waitUntil(TIMEOUT_MS) {
                    h.app.gemini.state.value
                        ?.on == false
                }
            }
            runCatching { backToEditor() }

            // ---- a voice item: Change voice, the voice list, the voice pack -------------------------------
            state("voices-item-bar", "The voice item selected: Change voice first in its buttons") {
                tap(clipTag(voiceItem))
                barShow(EditAction.CHANGE_VOICE)
            }
            state("voices-item-panel", "Its Voice panel: Language, Voice in the video (No change)") {
                bar(EditAction.CHANGE_VOICE)
                waitFor(hasTestTag(VOICE_CHOICE_TAG))
            }
            state("voices-voice-list", "Voice in the video, opened: the voices") {
                compose.onNodeWithTag(VOICE_CHOICE_TAG).performClick()
                waitFor(hasTestTag("${VOICE_CHOICE_TAG}_indian_female"))
            }
            state("voices-pack-needed", "Indian female voice chosen: Voice pack needed") {
                compose.onNodeWithTag("${VOICE_CHOICE_TAG}_indian_female").performClick()
                waitFor(hasTestTag(VOICE_PACK_DIALOG_TAG))
                waitFor(hasTestTag(VOICE_PACK_DOWNLOAD_TAG))
            }
            state("voices-pack-progress", "Downloading the voice pack, with Hide") {
                tap(VOICE_PACK_DOWNLOAD_TAG)
                waitFor(hasTestTag(VOICE_PACK_PROGRESS_TAG))
                // Past "Starting the download", once the sizes show, and a tenth of it downloaded so the bar shows it.
                compose.waitUntil(LONG_MS) { !exists(hasText(s(R.string.pack_starting))) && exists(hasTestTag(VOICE_PACK_HIDE_TAG)) }
                val underway =
                    SemanticsMatcher("a tenth downloaded") {
                        (it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current ?: 0f) >= PROGRESS_SHOWN
                    }
                compose.waitUntil(LONG_MS) { exists(hasTestTag(VOICE_PACK_PROGRESS_TAG) and underway) }
            }
            // Hide: the download goes on while the panel stays; then wait for the pack (about 150 MB).
            runCatching {
                if (exists(hasTestTag(VOICE_PACK_HIDE_TAG))) tap(VOICE_PACK_HIDE_TAG)
                val tools = h.app.voiceTools.get()
                compose.waitUntil(DOWNLOAD_MS) { tools.missing(SpokenLanguage.ENGLISH, BuiltInVoice.INDIAN_FEMALE).isEmpty() }
                // "Voice pack added." comes once the engine is checked.
                compose.waitUntil(LONG_MS) { !exists(hasTestTag(VOICE_PACK_DIALOG_TAG)) }
                Thread.sleep(3_000)
            }.onFailure { manifest += "voice-pack\tFAILED: ${it.message?.lineSequence()?.firstOrNull()}" }
        }

        // The fixture's sound has no words in it: the recording becomes one with speech, made on the phone by the
        // voice pack just added (an Indian voice saying a line), so Find the words has words to find.
        val spoken = runCatching { speakRecording(id) }
        spoken.onFailure { manifest += "spoken-recording\tFAILED: ${it.message?.lineSequence()?.firstOrNull()}" }

        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(hasTestTag(PREVIEW_TAG), LONG_MS)
            Thread.sleep(1_500)
            if (exists(hasTestTag(TIMELINE_ROWS_TOGGLE_TAG))) tap(TIMELINE_ROWS_TOGGLE_TAG)
            // Opened again, the editor says it brought the video back: that note is the test's, not the reader's.
            runCatching { compose.waitUntil(LONG_MS) { !exists(hasText(s(R.string.editor_brought_back))) } }

            // ---- Hindi words for the first time: the Hindi choice (a phone with 4 GB or more) -----------------
            state("voices-hindi-choice", "Hindi words: which Hindi speech recognition to download") {
                check(spoken.isSuccess) { "no spoken recording" }
                tap(clipTag(voiceItem))
                bar(EditAction.CHANGE_VOICE)
                if (!exists(hasText(s(R.string.voice_indian_female)))) pick(VOICE_CHOICE_TAG, "indian_female")
                pick(VOICE_LANGUAGE_TAG, "hindi")
                clickText(s(R.string.voice_find_words))
                waitFor(hasTestTag(VOICE_PACK_DIALOG_TAG))
                waitFor(hasTestTag(hindiOptionTag(HindiModel.SMALL)))
            }
            runCatching {
                if (exists(hasTestTag(VOICE_PACK_DIALOG_TAG))) clickText(s(R.string.media_access_not_now))
                pick(VOICE_LANGUAGE_TAG, "english")
            }

            // ---- the words, then the voice --------------------------------------------------------------
            state("voices-finding", "Find the words: Finding the words, with Stop") {
                // Without the voice pack's spoken line, the fixture's sound has no words: no picture of the wrong words.
                check(spoken.isSuccess) { "no spoken recording" }
                if (!exists(hasTestTag(VOICE_CHOICE_TAG))) {
                    tap(clipTag(voiceItem))
                    bar(EditAction.CHANGE_VOICE)
                }
                if (!exists(hasText(s(R.string.voice_language_english)))) pick(VOICE_LANGUAGE_TAG, "english")
                if (!exists(hasText(s(R.string.voice_indian_female)))) pick(VOICE_CHOICE_TAG, "indian_female")
                clickText(s(R.string.voice_find_words))
                atWork("voices-finding", R.string.voice_working_words)
            }
            state("voices-words", "The words found, to check, and Make voice") {
                check(spoken.isSuccess) { "no spoken recording" }
                waitFor(hasTestTag("voice_phrase_0"), WORK_MS)
                compose.waitUntil(WORK_MS) { !exists(hasText(s(R.string.voice_working_words))) }
                runCatching { panelToEnd() }
            }
            state("voices-making", "Make voice: Making the voice, with Stop") {
                tap(VOICE_MAKE_TAG)
                atWork("voices-making", R.string.voice_working_voice)
            }
            state("voices-made", "The voice made: the panel closed, the item selected") {
                compose.waitUntil(WORK_MS) { !exists(hasTestTag(VOICE_MAKE_TAG)) }
                Thread.sleep(1_500)
            }

            // ---- the voice row's sheet, the voice sheet, Type the words ------------------------------------
            runCatching { deselect() }
            state("voices-row-sheet", "The voice row's +: Record voice and Type the words") {
                tap(rowEndPlusTag(voiceRow.value))
                waitFor(hasTestTag(insertOptionTag(TYPE_WORDS_OPTION)))
            }
            state("voices-record-sheet", "Record voice with Change voice on: Language, Voice in the video, Continue") {
                tap(insertOptionTag(RECORD_OPTION))
                waitFor(hasTestTag(VOICE_PICK_CONTINUE_TAG))
                pick(VOICE_CHOICE_TAG, "indian_female")
                waitFor(hasTestTag(VOICE_PICK_CONTINUE_TAG))
            }
            runCatching { closePanel() }
            state("voices-typed", "Type the words: words typed, Make voice") {
                if (!exists(hasTestTag(insertOptionTag(TYPE_WORDS_OPTION)))) tap(rowEndPlusTag(voiceRow.value))
                tap(insertOptionTag(TYPE_WORDS_OPTION))
                waitFor(hasTestTag(VOICE_TYPED_TAG))
                if (hindiApp()) pick(VOICE_LANGUAGE_TAG, "hindi")
                compose.onNodeWithTag(VOICE_TYPED_TAG).performTextInput(if (hindiApp()) TYPED_HI else TYPED_EN)
                runCatching { Espresso.closeSoftKeyboard() }
                Thread.sleep(800)
            }
            runCatching { closePanel() }

            // ---- Settings > Storage, once the voice pack is here -----------------------------------------------
            state("voices-storage", "Settings > Storage: Voice pack, Hindi HD and Standard Hindi") {
                runCatching { deselect() }
                openSettings()
                settingsAt(SETTINGS_HINDI_HD_TAG, SETTINGS_TOP_PX)
                waitFor(hasTestTag(SETTINGS_STANDARD_HINDI_TAG))
            }
            state("voices-storage-confirm", "Hindi HD's Download: Download Hindi HD?") {
                tap(SETTINGS_HINDI_HD_DOWNLOAD_TAG)
                waitFor(hasTestTag(SETTINGS_HINDI_HD_CONFIRM_TAG))
            }
            runCatching { clickText(s(R.string.media_access_not_now)) }
        }
    }

    private companion object {
        const val PHOTO_MS = 5_000L
        const val END_MS = 12_000L
        const val TAG = "VoicesShots"
        const val TIMEOUT_MS = 10_000L
        const val LONG_MS = 60_000L
        const val WORK_MS = 300_000L
        const val DOWNLOAD_MS = 900_000L
        const val PROGRESS_SHOWN = 0.1f
        const val PANEL_END_PX = 4_000f
        const val SETTLE_MS = 700L
        const val IDLE_MS = 300L
        const val IDLE_TIMEOUT_MS = 3_000L

        /** Where a Settings row goes: a little below the top of the list, so its section's name shows above it. */
        const val SETTINGS_TOP_PX = 160f
        const val KEY_SAVED = "A Gemini key is saved on this device. VoicesShots never removes one: use an emulator of your own."
        const val SPOKEN = "Happy birthday, dear Maa. We all love you very much."
        const val TYPED_EN = "Happy birthday, Maa! We all love you."
        const val TYPED_HI = "जन्मदिन मुबारक हो, माँ! हम सब आपसे बहुत प्यार करते हैं।"
    }
}
