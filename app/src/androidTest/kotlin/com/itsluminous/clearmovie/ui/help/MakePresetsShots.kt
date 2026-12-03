package com.itsluminous.clearmovie.ui.help

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.ClearMovieApplication
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.ShareActivity
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.data.preset.PresetStore
import com.itsluminous.clearmovie.data.preset.SlotStatus
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.editor.DELETE_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.DELETE_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_MENU_DELETE_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_MENU_RENAME_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_MORE_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.RENAME_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.RENAME_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.SHAPE_FIRST_CONTINUE_TAG
import com.itsluminous.clearmovie.ui.editor.SHAPE_FIRST_TAG
import com.itsluminous.clearmovie.ui.frame.FRAME_LOOK_DONE_TAG
import com.itsluminous.clearmovie.ui.frame.FRAME_LOOK_TAG
import com.itsluminous.clearmovie.ui.frame.FrameLookTab
import com.itsluminous.clearmovie.ui.frame.frameLookTabTag
import com.itsluminous.clearmovie.ui.home.BLANK_TAG
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import com.itsluminous.clearmovie.ui.home.NEW_PRESET_TAG
import com.itsluminous.clearmovie.ui.home.presetEditTag
import com.itsluminous.clearmovie.ui.preset.FRAME_LOOK_BUTTON_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CAPTION_CHANGE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CONFIRM_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CREATE_NAME_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CREATE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_DELETE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_FILES_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_SAVE_TAG
import com.itsluminous.clearmovie.ui.preset.REVIEW_LIST_TAG
import com.itsluminous.clearmovie.ui.preset.SETUP_LIST_TAG
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The help's pictures for "Make a video" and "Presets" (help/sections/video-*.json, my-videos.json and the
 * preset sections): Home, the preset's review (and a part skipped for one video), the editor of a new
 * video, a share from the gallery (into the open video, and its preset pick), the shape question of a
 * video made without a preset, the editor's More options and its Delete video and Rename video
 * questions, Edit preset with its caption style and its Delete question, and a new preset from New
 * preset through its files to Set up this frame (Screen colour and Picture area). Each waits for its
 * screen, and a little longer where pictures are read off the main thread, so every language shows the
 * same state.
 *
 * Runs only when asked, as UxTour does: `-e uxtour <config>` names the folder (`files/ux/<config>/` in
 * the app's external files) that `scripts/ux-screens.sh` pulls, and `-e uxonly` limits the pictures by the
 * start of their names (each starts with `mp-`). Beside each picture it saves what the screen showed as
 * text ([ScreenNodes]) for `scripts/help-annotate.py`. Test fixtures only; when it ends it removes the
 * media, presets and videos it made (every video, as the device tests do: an emulator only).
 */
@RunWith(AndroidJUnit4::class)
class MakePresetsShots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app = ApplicationProvider.getApplicationContext<ClearMovieApplication>()
    private val args = InstrumentationRegistry.getArguments()
    private val config: String? = args.getString("uxtour")
    private val only: Set<String>? = args.getString("uxonly")?.split(',')?.toSet()
    private val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val inserted = mutableListOf<Uri>()
    private val made = mutableListOf<PresetId>()
    private val manifest = mutableListOf<String>()
    private val eventFrame = PresetId("event-frame")
    private var hadEventFrame = true
    private lateinit var out: File

    private fun s(id: Int) = context.getString(id)

    @After
    fun tearDown() {
        if (config == null) return
        File(out, "manifest.txt").appendText(manifest.joinToString("\n", postfix = "\n"))
        runCatching { Intents.release() }
        runBlocking {
            made.forEach { runCatching { app.presetStore.delete(it) } }
            // The shipped preset is kept only if it was there before the run.
            if (!hadEventFrame) runCatching { app.presetStore.delete(eventFrame) }
            // The videos it made: every video, as the device tests do (an emulator only, cleared before each run).
            runCatching {
                app.projectRepository.close()
                app.projectRepository.projectList().forEach { app.projectRepository.delete(it.id) }
            }
        }
        inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    private fun prepare(): Boolean {
        if (config == null) return false
        out = File(checkNotNull(context.getExternalFilesDir(null)), "ux/$config").apply { mkdirs() }
        return true
    }

    // ---- pictures ------------------------------------------------------------------------------

    private fun shot(
        name: String,
        what: String,
    ) {
        compose.waitForIdle()
        Thread.sleep(SETTLE_MS)
        val full: Bitmap = automation.takeScreenshot()
        val bitmap = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // The window's nodes can be read from an earlier screen after a navigation inside it: read them afresh.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) runCatching { automation.clearCache() }
        runCatching { ScreenNodes.write(automation, File(out, "$name.nodes.json"), full.width, full.height, 0.5f) }
            .onFailure { Log.w(TAG, "no screen nodes for $name", it) }
        manifest += "$name.png\t$what"
    }

    /** One state: [reach] gets there, then a picture unless `-e uxonly` leaves it out. A failure is noted and the run goes on. */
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

    // ---- media ---------------------------------------------------------------------------------

    private fun insert(
        asset: String,
        mime: String,
    ): Uri {
        val collection =
            when {
                mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                mime.startsWith("audio/") -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
        val dir =
            when {
                mime.startsWith("video/") -> "Movies/ClearMovieUx"
                mime.startsWith("audio/") -> "Music/ClearMovieUx"
                else -> "Pictures/ClearMovieUx"
            }
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "ux-${System.nanoTime()}-${asset.substringAfterLast('/')}")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri = requireNotNull(context.contentResolver.insert(collection, values))
        inserted += uri
        context.contentResolver.openOutputStream(uri)!!.use { sink -> testAssets.open(asset).use { it.copyTo(sink) } }
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun pickerAnswers(uris: List<Uri>) {
        val data =
            Intent().apply {
                clipData = ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        intending(not(isInternal())).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    /** The shipped preset, kept as an older install keeps it, with its intro, frame and ending chosen (as UxTour has it). */
    private fun eventFrameReady() =
        runBlocking {
            val store = app.presetStore
            hadEventFrame = store.definitions().any { it.preset.id == eventFrame }
            store.adoptShipped(eventFrame)
            val slots = store.status(eventFrame).slots
            listOf(
                Triple(PresetSlot.INTRO, "fixtures/intro.mp4", "video/mp4"),
                Triple(PresetSlot.FRAME, "fixtures/frame.mp4", "video/mp4"),
                Triple(PresetSlot.ENDING, "fixtures/speech.m4a", "audio/mp4"),
            ).forEach { (slot, asset, mime) ->
                if (slots[slot] !is SlotStatus.Ready) store.bindSlot(eventFrame, slot, insert(asset, mime))
            }
        }

    // ---- navigation helpers --------------------------------------------------------------------

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeout: Long = TIMEOUT_MS,
    ) = compose.waitUntil(timeout) { exists(matcher) }

    /** Whether [matcher] is on screen; false while no screen is attached (a share's activity hands over to the app's). */
    private fun exists(matcher: SemanticsMatcher) =
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }

    private fun tap(tag: String) {
        waitFor(hasTestTag(tag))
        compose.onNode(hasTestTag(tag)).performClick()
        compose.waitForIdle()
    }

    private fun waitEnabled(tag: String) =
        compose.waitUntil(TIMEOUT_MS) { runCatching { compose.onNode(hasTestTag(tag)).assertIsEnabled() }.isSuccess }

    private fun clickText(text: String) {
        waitFor(hasText(text))
        compose.onAllNodes(hasText(text)).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun homeScrollTo(matcher: SemanticsMatcher) {
        waitFor(hasTestTag(HOME_LIST_TAG))
        // Home's cards wait for the presets to be read.
        compose.waitUntil(TIMEOUT_MS) { runCatching { compose.onNode(hasTestTag(HOME_LIST_TAG)).performScrollToNode(matcher) }.isSuccess }
    }

    private fun back() {
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
    }

    private fun scrollTo(tag: String) {
        waitFor(hasTestTag(tag))
        compose.onNode(hasTestTag(tag)).performScrollTo()
        compose.waitForIdle()
    }

    /**
     * Scrolls the screen to its very end, so every language shows the same end of the list, whatever
     * its words' lengths; [tag] is on the last button, which is then in sight.
     */
    private fun toEnd(tag: String) {
        scrollTo(tag)
        repeat(3) {
            compose.onRoot().performTouchInput { swipe(Offset(centerX, height * 0.7f), Offset(centerX, height * 0.2f), 400) }
            compose.waitForIdle()
        }
    }

    /** Back to Home from wherever the run is, a few steps at most. */
    private fun home() {
        repeat(4) {
            if (exists(hasTestTag(HOME_LIST_TAG))) return
            back()
            Thread.sleep(500)
        }
    }

    private fun hideKeyboard() {
        runCatching { Espresso.closeSoftKeyboard() }
        Thread.sleep(800)
        compose.waitForIdle()
    }

    // ---- the run -------------------------------------------------------------------------------

    @Test
    fun tour() {
        assumeTrue("the help's pictures are taken only when asked", prepare())
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        runBlocking {
            app.settingsRepository.setMediaAccessAsked()
            app.settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            app.settingsRepository.setDynamicColor(false)
            app.projectRepository.close()
            app.projectRepository.projectList().forEach { app.projectRepository.delete(it.id) }
        }
        eventFrameReady()
        Intents.init()
        val items =
            listOf(
                insert("fixtures/clip_light.mp4", "video/mp4"),
                insert("fixtures/photo_quadrants.png", "image/png"),
                insert("fixtures/photo_target.png", "image/png"),
            )

        ActivityScenario.launch(MainActivity::class.java).use {
            state("mp-home", "Home: the preset ready, no videos yet") {
                homeScrollTo(hasText(s(R.string.preset_event_frame_name)))
                // The preset's picture is read off the main thread.
                Thread.sleep(1500)
            }
            withoutPreset(items)
            home()
            state("mp-home-videos", "Home scrolled to My videos, with a saved video") {
                homeScrollTo(hasText(VIDEO_NAME))
            }
            presetReview()
            home()
            fromPreset(items)
            home()
            editPreset()
            home()
            newPreset()
            home()
        }
    }

    /** Start without a preset: the shape question, then the editor's More options, Rename video and Delete video. */
    private fun withoutPreset(items: List<Uri>) {
        pickerAnswers(items)
        state("mp-shape-first", "A video without a preset: what shape should it be") {
            homeScrollTo(hasTestTag(BLANK_TAG))
            tap(BLANK_TAG)
            waitFor(hasTestTag(SHAPE_FIRST_TAG), PICK_TIMEOUT_MS)
            // The suggestion (from the first item's shape) is chosen a moment later: Continue is then on.
            waitEnabled(SHAPE_FIRST_CONTINUE_TAG)
        }
        if (exists(hasTestTag(SHAPE_FIRST_CONTINUE_TAG))) tap(SHAPE_FIRST_CONTINUE_TAG)
        if (!exists(hasTestTag(EDITOR_TIMELINE_TAG))) return
        runBlocking { app.projectRepository.saveAs(VIDEO_NAME) }
        compose.waitForIdle()
        state("mp-editor-menu", "The editor's More options menu") {
            tap(EDITOR_MORE_TAG)
            waitFor(hasTestTag(EDITOR_MENU_DELETE_TAG))
        }
        state("mp-delete-video", "Delete video: the question") {
            if (!exists(hasTestTag(EDITOR_MENU_DELETE_TAG))) tap(EDITOR_MORE_TAG)
            tap(EDITOR_MENU_DELETE_TAG)
            waitFor(hasTestTag(DELETE_DIALOG_TAG))
        }
        if (exists(hasTestTag(DELETE_CANCEL_TAG))) tap(DELETE_CANCEL_TAG)
        state("mp-rename", "Rename video") {
            tap(EDITOR_MORE_TAG)
            tap(EDITOR_MENU_RENAME_TAG)
            waitFor(hasTestTag(RENAME_DIALOG_TAG))
            hideKeyboard()
        }
        if (exists(hasTestTag(RENAME_CANCEL_TAG))) tap(RENAME_CANCEL_TAG)
    }

    /** The preset's review, then with the intro skipped for this video. */
    private fun presetReview() {
        state("mp-review", "What this preset adds") {
            val name = s(R.string.preset_event_frame_name)
            homeScrollTo(hasText(name))
            clickText(name)
            waitFor(hasTestTag(REVIEW_LIST_TAG))
        }
        state("mp-review-skipped", "What this preset adds, the intro skipped for this video") {
            val skip = hasContentDescription(context.getString(R.string.review_skip_part, s(R.string.preset_slot_intro)))
            waitFor(skip)
            compose.onNode(skip).performClick()
            waitFor(hasText(s(R.string.review_skipped)))
        }
        // Back leaves the review; the video it started is not kept.
        if (exists(hasTestTag(REVIEW_LIST_TAG))) back()
    }

    /** A video from the shipped preset: the editor right after its photos and videos are added. */
    private fun fromPreset(items: List<Uri>) {
        pickerAnswers(items)
        state("mp-editor-new", "The editor right after a video is made with a preset") {
            val name = s(R.string.preset_event_frame_name)
            homeScrollTo(hasText(name))
            clickText(name)
            waitFor(hasTestTag(REVIEW_LIST_TAG))
            clickText(s(R.string.action_next))
            waitFor(hasTestTag(EDITOR_TIMELINE_TAG), PICK_TIMEOUT_MS)
            // The intro, then the items once they are taken in (a spoken ending is on its voice row).
            compose.waitUntil(PICK_TIMEOUT_MS) { mainCount() >= items.size + 1 }
            // The row's pictures are read off the main thread, a few at a time.
            Thread.sleep(THUMBS_MS)
            compose.waitForIdle()
        }
        if (!exists(hasTestTag(EDITOR_TIMELINE_TAG))) return
        // A share from the gallery while this video is open: add to it, or start a new video.
        state("mp-share-open", "A share while a video is open: add to it or start a new one") {
            share(items)
            waitFor(hasText(s(R.string.share_add_title)), PICK_TIMEOUT_MS)
        }
        state("mp-share-pick", "A share: choose a preset for the shared photos and videos") {
            clickText(s(R.string.share_start_new))
            waitFor(hasText(s(R.string.share_choose_preset)), PICK_TIMEOUT_MS)
            // The cards wait until the shared items are ready.
            compose.waitUntil(PICK_TIMEOUT_MS) {
                !exists(hasText(s(R.string.share_getting_ready))) && exists(hasText(s(R.string.preset_event_frame_name)))
            }
            Thread.sleep(1500)
        }
        // Leave the share: it asks before the shared items are thrown away.
        if (exists(hasText(s(R.string.share_choose_preset)))) {
            back()
            if (exists(hasText(s(R.string.share_drop_confirm)))) clickText(s(R.string.share_drop_confirm))
        }
    }

    /** Shares [uris] into ClearMovie, as the gallery's Share does. */
    private fun share(uris: List<Uri>) {
        val intent =
            Intent(context, ShareActivity::class.java).apply {
                action = Intent.ACTION_SEND_MULTIPLE
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<android.os.Parcelable>(uris))
                clipData = ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(intent)
    }

    /** Edit preset on the shipped preset: the top, its caption style, the end, and the Delete question. */
    private fun editPreset() {
        state("mp-preset-edit", "Edit preset, the top") {
            homeScrollTo(hasTestTag(presetEditTag(eventFrame)))
            tap(presetEditTag(eventFrame))
            waitFor(hasTestTag(PRESET_CAPTION_CHANGE_TAG))
            // The frame's picture is read off the main thread.
            Thread.sleep(1500)
        }
        state("mp-delete-preset", "Delete preset: the question") {
            tap(PRESET_DELETE_TAG)
            waitFor(hasTestTag(PRESET_CONFIRM_TAG))
        }
        if (exists(hasTestTag(PRESET_CONFIRM_TAG))) clickText(s(R.string.action_cancel))
        state("mp-preset-caption", "Change caption style, the Words tab") {
            tap(PRESET_CAPTION_CHANGE_TAG)
            waitFor(hasText(s(R.string.caption_tab_place)))
            hideKeyboard()
        }
        // Back closes the caption style, keeping nothing.
        if (!exists(hasTestTag(PRESET_SAVE_TAG))) back()
        state("mp-preset-edit-end", "Edit preset, scrolled to the end") { toEnd(PRESET_SAVE_TAG) }
    }

    /** New preset: its screen, Create, Choose files, the setup screen, then Set up this frame. */
    private fun newPreset() {
        val before = presetIds()
        state("mp-preset-create", "New preset, the top, with a name typed") {
            homeScrollTo(hasTestTag(NEW_PRESET_TAG))
            tap(NEW_PRESET_TAG)
            waitFor(hasTestTag(PRESET_CREATE_NAME_TAG))
            compose.onNode(hasTestTag(PRESET_CREATE_NAME_TAG)).performTextInput(NEW_NAME)
            runCatching { compose.onNode(hasTestTag(PRESET_CREATE_NAME_TAG)).performImeAction() }
            hideKeyboard()
            // The same words again, set rather than typed: a keyboard may still mark them as being composed.
            compose.onNode(hasTestTag(PRESET_CREATE_NAME_TAG)).performTextReplacement(NEW_NAME)
            compose.waitForIdle()
        }
        state("mp-preset-create-end", "New preset, scrolled to the end") { toEnd(PRESET_CREATE_TAG) }
        state("mp-preset-files", "Edit preset of the new preset, at its Files") {
            tap(PRESET_CREATE_TAG)
            waitFor(hasTestTag(PRESET_FILES_TAG))
            made += presetIds() - before
            scrollTo(PRESET_FILES_TAG)
        }
        val id = (presetIds() - before).singleOrNull() ?: return
        if (id !in made) made += id
        state("mp-preset-setup", "The new preset's setup: no file chosen yet") {
            tap(PRESET_FILES_TAG)
            waitFor(hasTestTag(SETUP_LIST_TAG))
        }
        if (exists(hasTestTag(SETUP_LIST_TAG))) back()
        // Its files, as Choose file would bind them; the setup screen reads them again when it opens.
        runBlocking {
            listOf(
                Triple(PresetSlot.INTRO, "fixtures/intro.mp4", "video/mp4"),
                Triple(PresetSlot.FRAME, "fixtures/frame.mp4", "video/mp4"),
                Triple(PresetSlot.ENDING, "fixtures/speech.m4a", "audio/mp4"),
            ).forEach { (slot, asset, mime) -> app.presetStore.bindSlot(id, slot, insert(asset, mime)) }
        }
        state("mp-setup-ready", "The new preset's setup with every file chosen, at the frame's Colour and area") {
            tap(PRESET_FILES_TAG)
            waitFor(hasTestTag(FRAME_LOOK_BUTTON_TAG))
            scrollTo(FRAME_LOOK_BUTTON_TAG)
            // A little further, so the whole frame card shows.
            compose.onRoot().performTouchInput { swipe(Offset(centerX, height * 0.6f), Offset(centerX, height * 0.45f), 300) }
        }
        state("mp-frame-colour", "Set up this frame: Screen colour") {
            tap(FRAME_LOOK_BUTTON_TAG)
            waitFor(hasTestTag(FRAME_LOOK_TAG))
            // Done turns on once the frame's picture is read; then the keyed picture is drawn.
            waitEnabled(FRAME_LOOK_DONE_TAG)
            Thread.sleep(1500)
        }
        state("mp-frame-area", "Set up this frame: Picture area") {
            tap(frameLookTabTag(FrameLookTab.AREA))
            Thread.sleep(800)
        }
    }

    private fun mainCount(): Int =
        app.projectRepository.open.value
            ?.mainClips
            ?.size ?: 0

    private fun presetIds(): Set<PresetId> =
        runBlocking {
            app.presetStore
                .definitions()
                .map { it.preset.id }
                .filter { it.value.startsWith(PresetStore.OWN_PREFIX) }
                .toSet()
        }

    private companion object {
        const val TAG = "MakePresetsShots"
        const val TIMEOUT_MS = 10_000L
        const val PICK_TIMEOUT_MS = 30_000L
        const val SETTLE_MS = 700L
        const val THUMBS_MS = 20_000L
        const val NEW_NAME = "Holi"
        const val VIDEO_NAME = "Dadi's birthday"
    }
}
