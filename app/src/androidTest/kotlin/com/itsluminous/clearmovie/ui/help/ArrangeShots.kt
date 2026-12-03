package com.itsluminous.clearmovie.ui.help

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.ClearMovieApplication
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.CardClip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_CANCEL_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_TAG
import com.itsluminous.clearmovie.ui.editor.UNDO_TAG
import com.itsluminous.clearmovie.ui.editor.ZOOM_FIT_TAG
import com.itsluminous.clearmovie.ui.editor.ZOOM_IN_TAG
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.plusTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The help's pictures for "Arrange your photos and videos" (help/sections/watch-preview.json and the
 * twelve after it): the editor and its photo, video and text card panels, in a video made without a
 * preset, so no frame shows. Drives the real app, as UxTour does, with the test fixtures only.
 *
 * Runs only when asked, as UxTour does: `-e uxtour <config>` names the folder the pictures go to
 * (`files/ux/<config>/`), each with what the screen showed as text beside it (ScreenNodes), for
 * scripts/help-annotate.py. scripts/help-shots.sh runs it with `UX_TESTS="help.ArrangeShots#tour"`.
 * A state that cannot be reached is logged in the manifest as FAILED and the tour goes on.
 */
@RunWith(AndroidJUnit4::class)
class ArrangeShots {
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
    private val manifest = mutableListOf<String>()
    private lateinit var out: File

    private fun s(id: Int) = context.getString(id)

    @After
    fun tearDown() {
        if (config == null) return
        File(out, "manifest.txt").appendText(manifest.joinToString("\n", postfix = "\n"))
        runBlocking {
            app.projectRepository.close()
            app.projectRepository.projectList().forEach { app.projectRepository.delete(it.id) }
        }
        inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    // ---- pictures, as UxTour takes them ----------------------------------------------------------

    private fun shot(
        name: String,
        what: String,
    ) {
        compose.waitForIdle()
        Thread.sleep(SETTLE_MS)
        val full: Bitmap = automation.takeScreenshot()
        val bitmap = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // The accessibility cache can still hold the screen before the last tap: read the screen afresh.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) automation.clearCache()
        runCatching { ScreenNodes.write(automation, File(out, "$name.nodes.json"), full.width, full.height, 0.5f) }
            .onFailure { Log.w(TAG, "no screen nodes for $name", it) }
        manifest += "$name.png\t$what"
    }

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

    /** A fixture put into MediaStore under a test folder, as a gallery file; removed again at the end. */
    private fun insert(
        asset: String,
        mime: String,
    ): Uri {
        val video = mime.startsWith("video/")
        val collection =
            if (video) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "help-${System.nanoTime()}-${asset.substringAfterLast('/')}")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/ClearMovieUx" else "Pictures/ClearMovieUx")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri = requireNotNull(context.contentResolver.insert(collection, values))
        inserted += uri
        context.contentResolver.openOutputStream(uri)!!.use { sink -> testAssets.open(asset).use { it.copyTo(sink) } }
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    // ---- navigation ------------------------------------------------------------------------------

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** Clicks a bar button, scrolling the bar to it first when it does not fit. */
    private fun bar(action: EditAction) {
        val t = barActionTag(action)
        scrollBarTo(action)
        waitFor(hasTestTag(t))
        compose.onNodeWithTag(t).performClick()
        compose.waitForIdle()
    }

    private fun scrollBarTo(action: EditAction) {
        waitFor(hasTestTag(BAR_TAG))
        val scroller = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG))
        if (exists(scroller)) runCatching { compose.onNode(scroller).performScrollToNode(hasTestTag(barActionTag(action))) }
        compose.waitForIdle()
    }

    private fun barToEnd() {
        repeat(3) { compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeLeft() } }
    }

    private fun closePanel() {
        when {
            exists(hasTestTag(PANEL_CANCEL_TAG)) -> compose.onNodeWithTag(PANEL_CANCEL_TAG).performClick()
            exists(hasTestTag(PANEL_DONE_TAG)) -> compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
        }
        compose.waitForIdle()
    }

    /** Selects an item as TalkBack does (its own click action), so a "+" drawn over it is never hit. */
    private fun select(id: ClipId) {
        waitFor(hasTestTag(clipTag(id)))
        compose.onNodeWithTag(clipTag(id)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** Nothing selected and no panel: a tap in the timeline's empty bottom-right corner. */
    private fun deselect() {
        closePanel()
        if (exists(hasTestTag(ZOOM_IN_TAG))) return
        compose.onNodeWithTag(TIMELINE_TAG).performTouchInput { click(Offset(width - 6f, height - 6f)) }
        compose.waitForIdle()
    }

    // ---- the tour --------------------------------------------------------------------------------

    @Test
    fun tour() {
        assumeTrue("the help pictures are taken only when asked", config != null)
        out = File(checkNotNull(context.getExternalFilesDir(null)), "ux/$config").apply { mkdirs() }
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        val first = ClipId("help-photo-1")
        val photo = ClipId("help-photo-2")
        val last = ClipId("help-photo-3")
        val video = ClipId("help-video-2")
        val card = ClipId("help-text-card")
        runBlocking {
            app.settingsRepository.setMediaAccessAsked()
            app.settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            app.settingsRepository.setDynamicColor(false)
            app.projectRepository.close()
            app.projectRepository.projectList().forEach { app.projectRepository.delete(it.id) }
            // A video made without a preset (so no frame): three photos, two videos and a text card.
            val items =
                listOf(
                    PhotoClip(first, MediaRef.Store(insert("fixtures/photo_quadrants.png", "image/png").toString()), 3000),
                    VideoClip(ClipId("help-video-1"), MediaRef.Store(insert("fixtures/clip_light.mp4", "video/mp4").toString()), 3000),
                    PhotoClip(photo, MediaRef.Store(insert("fixtures/photo_blue.png", "image/png").toString()), 3000),
                    VideoClip(video, MediaRef.Store(insert("fixtures/seconds.mp4", "video/mp4").toString()), 10_000),
                    CardClip(card, 3000, ArgbColor(CARD_BLUE), text = "Happy birthday!"),
                    PhotoClip(last, MediaRef.Store(insert("fixtures/photo_target.png", "image/png").toString()), 3000),
                )
            val project =
                ProjectFactory
                    .blank(ProjectId("help-arrange"))
                    .addToMain(items)
                    .rename("Dadi's birthday")
            check(app.projectRepository.createDraft(project, inEditor = true)) { "the video was not saved" }
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { exists(hasTestTag(EDITOR_TIMELINE_TAG)) && exists(hasTestTag(clipTag(first))) }
            // The thumbnails and the preview's first picture.
            Thread.sleep(THUMBS_MS)

            // ---- nothing selected, the opening zoom ----------------------------------------------
            state("arrange-editor", "The editor as it opens, nothing selected") { deselect() }

            // ---- a photo -------------------------------------------------------------------------
            state("arrange-photo", "A photo selected: its bar, its + on each side, its handles") { select(photo) }
            state("arrange-photo-bar-end", "A photo selected, the bar slid to its end") { barToEnd() }
            state("arrange-duration", "Photo: How long it shows") {
                deselect()
                select(photo)
                bar(EditAction.DURATION)
            }
            state("arrange-fit", "Photo: Fill or fit") {
                closePanel()
                bar(EditAction.FIT)
            }
            state("arrange-insert", "The + after the photo: Add after this photo") {
                closePanel()
                select(photo)
                // The "+" after the third item (boundary 3, between it and the fourth).
                waitFor(hasTestTag(plusTag(3)))
                compose.onNodeWithTag(plusTag(3)).performSemanticsAction(SemanticsActions.OnClick)
                waitFor(hasTestTag(PANEL_TAG))
            }
            state("arrange-new-card", "Text card: its words typed, ready to add") {
                compose.onNodeWithTag(insertOptionTag("text")).performClick()
                waitFor(hasTestTag("card_text_field"))
                compose.onNodeWithTag("card_text_field").performTextReplacement("Thank you, everyone!")
            }
            state("arrange-item-menu", "A long press on the photo, let go without moving") {
                closePanel()
                deselect()
                // Zoomed in, so the long press lands on the photo itself, not on a "+".
                repeat(3) { runCatching { compose.onNodeWithTag(ZOOM_IN_TAG).performClick() } }
                compose.onNodeWithTag(clipTag(first)).performTouchInput { longClick() }
                waitFor(hasTestTag(PANEL_TAG))
            }

            // ---- the whole video, and a video ----------------------------------------------------
            state("arrange-fit-all", "Nothing selected, Fit all: the whole video") {
                closePanel()
                deselect()
                compose.onNodeWithTag(ZOOM_FIT_TAG).performClick()
                // The thumbnails at the new zoom.
                Thread.sleep(THUMBS_MS)
            }
            state("arrange-video", "A video selected: its bar and its handles") { select(video) }
            state("arrange-trim", "Video: Trim") {
                bar(EditAction.TRIM)
                // The picture of the video beside the times.
                Thread.sleep(THUMBS_MS)
            }
            state("arrange-split", "Video: Split") {
                closePanel()
                bar(EditAction.SPLIT)
                Thread.sleep(THUMBS_MS)
            }
            state("arrange-video-bar", "A video selected, the bar slid on to Volume, Speed and Loop") {
                closePanel()
                scrollBarTo(EditAction.LOOP)
            }
            state("arrange-speed", "Video: Speed") { bar(EditAction.SPEED) }
            state("arrange-loop", "Video: Loop") {
                closePanel()
                bar(EditAction.LOOP)
            }
            state("arrange-volume", "Video: Volume") {
                closePanel()
                bar(EditAction.VOLUME)
            }

            // ---- the text card -------------------------------------------------------------------
            state("arrange-card", "The text card selected") {
                deselect()
                select(card)
            }
            state("arrange-card-colour", "Text card: its colour") { bar(EditAction.COLOUR) }

            // ---- changes: rotate, delete, undo ---------------------------------------------------
            state("arrange-rotated", "The first photo turned a quarter by Rotate") {
                deselect()
                select(first)
                bar(EditAction.ROTATE)
            }
            state("arrange-deleted", "The last photo deleted: the message with Undo") {
                deselect()
                select(last)
                bar(EditAction.DELETE)
                waitFor(hasText(s(R.string.editor_deleted)))
            }
            state("arrange-undone", "Undo at the top tapped once: the photo is back, Undo and Redo both on") {
                compose.onNodeWithTag(UNDO_TAG).performClick()
                compose.waitUntil(TIMEOUT_MS) { exists(hasTestTag(clipTag(last))) }
            }
        }
    }

    private companion object {
        const val TAG = "ArrangeShots"
        const val TIMEOUT_MS = 8_000L
        const val LAUNCH_TIMEOUT_MS = 20_000L
        const val SETTLE_MS = 700L
        const val THUMBS_MS = 3_000L

        /** Blue, one of the card colours (CARD_COLOURS), so Choose a colour shows it chosen. */
        const val CARD_BLUE = 0xFF0D47A1L
    }
}
