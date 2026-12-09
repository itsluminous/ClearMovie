package com.itsluminous.clearmovie.ui.help

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.TransitionKind
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.components.shapeOptionTag
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.CAPTION_BOX_TAG
import com.itsluminous.clearmovie.ui.editor.CAPTION_PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.CaptionPlace
import com.itsluminous.clearmovie.ui.editor.CaptionTab
import com.itsluminous.clearmovie.ui.editor.EDITOR_MENU_SHAPE_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_MORE_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.PipShapeChoice
import com.itsluminous.clearmovie.ui.editor.REMOVE_ROW_CONFIRM_TAG
import com.itsluminous.clearmovie.ui.editor.SHAPE_CHANGE_TAG
import com.itsluminous.clearmovie.ui.editor.TEXT_FIELD_TAG
import com.itsluminous.clearmovie.ui.editor.addRowTag
import com.itsluminous.clearmovie.ui.editor.animationTabTag
import com.itsluminous.clearmovie.ui.editor.animationTileTag
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.captionPlaceTag
import com.itsluminous.clearmovie.ui.editor.captionTabTag
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.pipShapeTag
import com.itsluminous.clearmovie.ui.editor.rowMenuTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.RowType
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowHeaderTag
import com.itsluminous.clearmovie.ui.editor.transitionTileTag
import com.itsluminous.clearmovie.ui.frame.FRAME_LOOK_DONE_TAG
import com.itsluminous.clearmovie.ui.frame.FRAME_LOOK_TAG
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The help's pictures for "Words on the video" (help/sections/add-caption.json and the three after it) and
 * "Transitions, frames and more" (help/sections/transitions.json and the five after it): a caption and its editor,
 * a transition, an animation, a picture in picture, the preset's frame and a frame added after it, rows, and the
 * video's shape. The video is made with the shipped preset (Event frame), its intro, frame and closing message bound
 * to the test fixtures, so the frame shows as it does in a video made with a preset.
 *
 * Runs only when asked, as UxTour does (`-e uxtour <config>`, from scripts/help-shots.sh with
 * `UX_TESTS="help.CaptionsLooksShots#tour"`), so CI never runs it. Test fixtures only. Each picture is saved with
 * [ScreenNodes] beside it, in files/ux/<config>/. A state that cannot be reached is logged in the manifest as FAILED
 * and the tour goes on.
 */
@RunWith(AndroidJUnit4::class)
class CaptionsLooksShots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val context: Context = h.context
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val args = InstrumentationRegistry.getArguments()
    private val config: String? = args.getString("uxtour")
    private val only: Set<String>? = args.getString("uxonly")?.split(',')?.toSet()
    private val manifest = mutableListOf<String>()
    private var intents = false
    private lateinit var out: File

    private fun s(id: Int) = context.getString(id)

    @After
    fun tearDown() {
        if (config == null) return
        // Each step on its own, so one that fails never leaves the fixtures in the gallery.
        try {
            runCatching { File(out, "manifest.txt").appendText(manifest.joinToString("\n", postfix = "\n")) }
            if (intents) runCatching { Intents.release() }
        } finally {
            h.cleanUp()
        }
    }

    // ---- pictures, as UxTour takes them ----------------------------------------------------------

    private fun shot(
        name: String,
        what: String,
    ) {
        runCatching { compose.waitForIdle() }
        Thread.sleep(SETTLE_MS)
        // What the screen shows now, not the accessibility cache of an earlier state.
        runCatching { automation.waitForIdle(IDLE_MS, IDLE_TIMEOUT_MS) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) automation.clearCache()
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

    // ---- navigation ------------------------------------------------------------------------------

    private fun exists(matcher: SemanticsMatcher) =
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: ComposeNotIdleException) {
            false
        }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeout: Long = TIMEOUT_MS,
    ) = compose.waitUntil(timeout) { exists(matcher) }

    /** Taps [tag] as TalkBack does (its own click action), so nothing drawn over it is hit. */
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
        compose.waitForIdle()
    }

    private fun bar(action: EditAction) {
        barShow(action)
        compose.onNodeWithTag(barActionTag(action)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun barToEnd() {
        repeat(4) { compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeLeft() } }
        compose.waitForIdle()
    }

    private fun closePanel() {
        when {
            exists(hasTestTag(PANEL_CANCEL_TAG)) -> compose.onNodeWithTag(PANEL_CANCEL_TAG).performClick()
            exists(hasTestTag(PANEL_DONE_TAG)) -> compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
        }
        compose.waitForIdle()
    }

    /** Selects an item as TalkBack does, so a "+" or a transition marker drawn over it is never hit. */
    private fun select(id: ClipId) = tap(clipTag(id))

    /** Nothing selected and no panel: a tap in the timeline's empty bottom-right corner. */
    private fun deselect() {
        closePanel()
        compose.onNodeWithTag(TIMELINE_TAG).performTouchInput { click(Offset(width - 6f, height - 6f)) }
        compose.waitForIdle()
    }

    /** The cursor at [share] of the video, as the playback slider's own action puts it (TalkBack's). */
    private fun seekTo(share: Float) {
        val slider = hasContentDescription(s(R.string.editor_seek))
        waitFor(slider)
        compose.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(share) }
        compose.waitForIdle()
        Thread.sleep(SEEK_MS)
    }

    /** A choice in a panel plays the preview: stopped again, so the picture holds still. */
    private fun pause() {
        Thread.sleep(SEEK_MS)
        val playing = hasText(s(R.string.action_pause))
        if (exists(playing)) compose.onAllNodes(playing).onFirst().performClick()
        compose.waitForIdle()
    }

    /** Every row in sight, when they do not all fit (the same toggle the reader taps). */
    private fun allRows() {
        if (exists(hasTestTag(TIMELINE_ROWS_TOGGLE_TAG)) && exists(hasText(s(R.string.timeline_show_fewer_rows))).not()) {
            tap(TIMELINE_ROWS_TOGGLE_TAG)
        }
    }

    private fun project(id: ProjectId): Project = checkNotNull(runBlocking { h.app.projectRepository.read(id) })

    /** The caption on a photo: the first text item attached to one. */
    private fun captionOf(id: ProjectId): ClipId =
        project(id)
            .tracks
            .flatMap { it.clips }
            .first { it is TextClip && it.attachedTo != null }
            .id

    /** How many items the picture-in-picture rows hold. */
    private fun pipItems(id: ProjectId): Int =
        project(id)
            .tracks
            .filter { it.type == TrackType.VISUAL }
            .sumOf { it.clips.size }

    /** What Files or the photo picker answers: [uri]. */
    private fun pickerAnswers(uri: Uri) {
        val data =
            Intent().apply {
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        intending(not(isInternal())).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    // ---- the tour --------------------------------------------------------------------------------

    @Test
    fun tour() {
        assumeTrue("the help's pictures are taken only when asked", config != null)
        out = File(checkNotNull(context.getExternalFilesDir(null)), "ux/$config").apply { mkdirs() }
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        runBlocking {
            h.app.settingsRepository.setMediaAccessAsked()
            h.app.settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            h.app.settingsRepository.setDynamicColor(false)
            h.app.projectRepository.close()
            h.app.projectRepository
                .projectList()
                .forEach { h.app.projectRepository.delete(it.id) }
        }
        // The shipped preset with the fixtures as its intro, frame (a video with a green window, and sound) and spoken
        // ending, then a video made with it: three photos and a video, named as UxTour's is.
        h.bindPreset()
        val first = h.photo(PHOTO_MS, "fixtures/photo_quadrants.png")
        val second = h.photo(PHOTO_MS, "fixtures/photo_blue.png")
        val third = h.photo(PHOTO_MS, "fixtures/photo_target.png")
        val id = ProjectId("help-looks")
        runBlocking {
            val preset = checkNotNull(h.app.presetStore.effectivePreset(h.presetId))
            val made =
                ProjectFactory
                    .fromPreset(id, preset, h.app.presetStore.presetMedia(h.presetId))
                    .addToMain(listOf(first, h.video("fixtures/clip_light.mp4"), second, third))
                    .rename("Dadi's birthday")
            check(h.app.projectRepository.createDraft(made, inEditor = true)) { "the video was not saved" }
        }
        val presetFrame = project(id).tracks.first { it.presetRole == PresetRole.FRAME }
        val newFrame = h.insert("fixtures/frame_seconds.mp4", "video/mp4")
        val pipPhoto = h.insert("fixtures/photo_target.png", "image/png")
        Intents.init()
        intents = true

        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { exists(hasTestTag(EDITOR_TIMELINE_TAG)) && exists(hasTestTag(clipTag(first.id))) }
            // The thumbnails and the preview's first picture.
            Thread.sleep(THUMBS_MS)
            allRows()

            // ---- captions ------------------------------------------------------------------------
            state("captions-photo", "The first photo selected: Add caption on its bar") {
                deselect()
                // The cursor on the first photo, so the preview shows it in the frame.
                seekTo(FIRST_PHOTO_SHARE)
                select(first.id)
                barShow(EditAction.ADD_CAPTION)
            }
            // The words typed, then Place: Top, so the fixture frame's band (with its white second marks) never covers
            // them in the pictures.
            state("captions-place", "The caption editor's Place, Top chosen") {
                bar(EditAction.ADD_CAPTION)
                waitFor(hasTestTag(CAPTION_PANEL_TAG))
                waitFor(hasTestTag(TEXT_FIELD_TAG))
                compose.onNodeWithTag(TEXT_FIELD_TAG).performTextReplacement("Happy birthday, Dadi!")
                runCatching { Espresso.closeSoftKeyboard() }
                tap(captionTabTag(CaptionTab.PLACE))
                tap(captionPlaceTag(CaptionPlace.TOP))
                // The preview draws the words again at their new place.
                Thread.sleep(THUMBS_MS)
            }
            state("captions-words", "The caption editor's Words, with the words typed") {
                tap(captionTabTag(CaptionTab.WORDS))
                Thread.sleep(THUMBS_MS)
            }
            for (tab in listOf(CaptionTab.SIZE, CaptionTab.FONT, CaptionTab.COLOUR)) {
                state("captions-${tab.name.lowercase()}", "The caption editor: its ${tab.name.lowercase()} tab") {
                    tap(captionTabTag(tab))
                }
            }
            // Done keeps the caption (Cancel would take the new one back).
            if (exists(hasTestTag(PANEL_DONE_TAG))) tap(PANEL_DONE_TAG)
            val caption = runCatching { captionOf(id) }.getOrNull()
            if (caption != null) {
                state("captions-selected", "The caption selected: its box on the picture, and its bar") {
                    deselect()
                    select(caption)
                    waitFor(hasTestTag(CAPTION_BOX_TAG))
                }
                state("captions-animation", "The caption's Animation: Start") {
                    bar(EditAction.ANIMATION)
                    waitFor(hasTestTag(animationTabTag(AnimSlot.START)))
                    // Repeat sits above the tiles (cm-more-animations): the first row of tiles, names and all, in sight.
                    compose.onNodeWithTag(animationTileTag(AnimSlot.START, AnimKind.FADE_IN)).performScrollTo()
                    compose.waitForIdle()
                }
                closePanel()
            }

            // ---- transitions and animations --------------------------------------------------------
            state("looks-photo-transition", "The second photo selected, the bar slid a little: Transition and Animation whole") {
                deselect()
                select(second.id)
                barShow(EditAction.TRANSITION)
                // About one button further, so Animation is whole and Transition still in sight.
                val scroller = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG))
                compose.onNode(scroller).performSemanticsAction(SemanticsActions.ScrollBy) { it(BAR_NUDGE_PX, 0f) }
                compose.waitForIdle()
            }
            state("looks-transition", "Transition to the next item, Crossfade chosen") {
                bar(EditAction.TRANSITION)
                tap(transitionTileTag(TransitionKind.CROSSFADE))
                pause()
                seekTo(SECOND_PHOTO_SHARE)
            }
            state("looks-animation", "Animation of the photo: Start") {
                closePanel()
                seekTo(SECOND_PHOTO_SHARE)
                bar(EditAction.ANIMATION)
                waitFor(hasTestTag(animationTabTag(AnimSlot.START)))
            }
            state("looks-animation-during", "Animation of the photo: All through, Gentle zoom in chosen") {
                tap(animationTabTag(AnimSlot.DURING))
                tap(animationTileTag(AnimSlot.DURING, AnimKind.KEN_BURNS_IN))
                pause()
                seekTo(SECOND_PHOTO_SHARE)
            }
            closePanel()

            // ---- the preset's frame, and another frame after it ------------------------------------
            val frame = presetFrame.clips.firstOrNull()?.id
            if (frame != null) {
                state("looks-frame", "The preset's frame selected: its bar") {
                    deselect()
                    seekTo(CURSOR_SHARE)
                    select(frame)
                    waitFor(hasTestTag(barActionTag(EditAction.FRAME_ON)))
                }
                state("looks-frame-end", "The preset's frame selected, the bar slid to its end") { barToEnd() }
            }
            state("looks-frame-add", "The + at the frame row's end: a new frame from the cursor") {
                deselect()
                // The cursor past the middle of the video, inside the preset's frame: the new frame takes over from there.
                seekTo(CURSOR_SHARE)
                tap(rowEndPlusTag(presetFrame.id.value))
                waitFor(hasTestTag(insertOptionTag("overlay")))
            }
            pickerAnswers(newFrame)
            state("looks-frame-look", "The new frame's Set up this frame, as it opens") {
                tap(insertOptionTag("overlay"))
                waitFor(hasTestTag(FRAME_LOOK_TAG), LAUNCH_TIMEOUT_MS)
                Thread.sleep(THUMBS_MS)
            }
            state("looks-frame-new", "The new frame selected after Done: its bar") {
                tap(FRAME_LOOK_DONE_TAG)
                waitFor(hasTestTag(barActionTag(EditAction.KEY_COLOUR)))
                Thread.sleep(THUMBS_MS)
            }
            state("looks-frame-new-end", "The new frame selected, the bar slid to its end") { barToEnd() }

            // ---- picture in picture, and rows ------------------------------------------------------
            state("looks-add-row", "Add a row") {
                deselect()
                bar(EditAction.ADD_ROW)
                waitFor(hasTestTag(addRowTag(RowType.PIP)))
            }
            state("looks-pip-row", "A new Picture in picture row, selected: its bar") {
                tap(addRowTag(RowType.PIP))
                waitFor(hasTestTag(barActionTag(EditAction.ADD_HERE)))
            }
            val pipRow = runCatching { project(id).tracks.first { it.type == TrackType.VISUAL } }.getOrNull()
            state("looks-pip-sheet", "Add here on the Picture in picture row") {
                bar(EditAction.ADD_HERE)
                waitFor(hasTestTag(insertOptionTag("gallery")))
            }
            pickerAnswers(pipPhoto)
            state("looks-pip", "The photo in picture in picture, selected, the bar at Position") {
                tap(insertOptionTag("gallery"))
                compose.waitUntil(LAUNCH_TIMEOUT_MS) { pipItems(id) > 0 }
                Thread.sleep(THUMBS_MS)
                barShow(EditAction.POSITION)
            }
            state("looks-pip-position", "Picture in picture: Where it shows") {
                bar(EditAction.POSITION)
                waitFor(hasTestTag(PANEL_TAG))
            }
            closePanel()
            // cm-pip-shapes: the Shape panel, with Circle chosen; Landscape again after, so later pictures are as before.
            state("looks-pip-shape", "Picture in picture: Shape, Circle chosen") {
                bar(EditAction.SHAPE)
                waitFor(hasTestTag(pipShapeTag(PipShapeChoice.CIRCLE)))
                tap(pipShapeTag(PipShapeChoice.CIRCLE))
                Thread.sleep(THUMBS_MS)
            }
            if (exists(hasTestTag(pipShapeTag(PipShapeChoice.LANDSCAPE)))) tap(pipShapeTag(PipShapeChoice.LANDSCAPE))
            closePanel()
            if (pipRow != null) {
                state("looks-row-selected", "The Picture in picture row selected by its icon: its bar") {
                    deselect()
                    allRows()
                    // The cursor where the small photo and the new frame show, as in the other pictures.
                    seekTo(SECOND_PHOTO_SHARE)
                    tap(rowHeaderTag(pipRow.id.value))
                    waitFor(hasTestTag(barActionTag(EditAction.ADD_HERE)))
                    // The preview grows back when the panel closes: let it finish.
                    Thread.sleep(THUMBS_MS)
                }
                state("looks-row-menu", "A long press on the row's icon: the row's menu") {
                    compose.onNodeWithTag(rowHeaderTag(pipRow.id.value)).performSemanticsAction(SemanticsActions.OnLongClick)
                    waitFor(hasTestTag(PANEL_TAG))
                }
                state("looks-row-remove", "Remove row on a row with an item: the question") {
                    waitFor(hasTestTag(rowMenuTag("remove")))
                    compose.onNodeWithTag(rowMenuTag("remove")).performScrollTo()
                    tap(rowMenuTag("remove"))
                    waitFor(hasTestTag(REMOVE_ROW_CONFIRM_TAG))
                }
                if (exists(hasText(s(R.string.action_cancel)))) clickText(s(R.string.action_cancel))
            }

            // ---- the video's shape ---------------------------------------------------------------
            state("looks-menu", "More options at the top right") {
                deselect()
                seekTo(SECOND_PHOTO_SHARE)
                // The preview grows back when the question closes: let it finish before the menu opens.
                Thread.sleep(THUMBS_MS)
                tap(EDITOR_MORE_TAG)
                waitFor(hasTestTag(EDITOR_MENU_SHAPE_TAG))
            }
            state("looks-shape", "Video shape: Portrait picked, the note about the preset's frame") {
                compose.onNodeWithTag(EDITOR_MENU_SHAPE_TAG).performClick()
                waitFor(hasTestTag(SHAPE_CHANGE_TAG))
                compose.onNodeWithTag(shapeOptionTag(CanvasShape.PORTRAIT)).performClick()
                waitFor(hasText(s(R.string.shape_change_frame_off)))
            }
            if (exists(hasText(s(R.string.action_cancel)))) clickText(s(R.string.action_cancel))
        }
    }

    private companion object {
        const val TAG = "CaptionsLooksShots"
        const val TIMEOUT_MS = 8_000L
        const val LAUNCH_TIMEOUT_MS = 20_000L

        // Long enough for the preview to finish shrinking when a panel opens.
        const val SETTLE_MS = 2_000L

        const val THUMBS_MS = 3_000L
        const val IDLE_MS = 300L
        const val IDLE_TIMEOUT_MS = 3_000L
        const val PHOTO_MS = 3_000L
        const val SEEK_MS = 1_000L

        /** A little more than one bar button (88 dp at the pictures' 2.625 density). */
        const val BAR_NUDGE_PX = 240f

        /** Where the cursor goes for the frames: past the middle of the video, inside the preset's frame. */
        const val CURSOR_SHARE = 0.62f

        /** The middle of the first photo (after the 2-second intro), and of the second. */
        const val FIRST_PHOTO_SHARE = 0.27f
        const val SECOND_PHOTO_SHARE = 0.7f
    }
}
