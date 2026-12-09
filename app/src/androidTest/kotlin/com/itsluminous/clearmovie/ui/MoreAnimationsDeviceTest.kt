package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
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
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.AnimRepeat
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.addCaptionFor
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.setAnimation
import com.itsluminous.clearmovie.domain.model.setShape
import com.itsluminous.clearmovie.domain.model.totalDurationMs
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.render.plan.MotionMath
import com.itsluminous.clearmovie.ui.editor.ANIMATION_REPEAT_TAG
import com.itsluminous.clearmovie.ui.editor.ANIMATION_WAIT_TAG
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.animationTabTag
import com.itsluminous.clearmovie.ui.editor.animationTileTag
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs

/**
 * Swivel, the TV news animations and Repeat in the real app (cm-more-animations): the Animation panel's
 * Start tab lists them under their own heading, a tap on Swivel and on Repeat sets them on the photo, and
 * the preview, paused at known moments of each animation and of a Repeat round, shows what the saved
 * video has at the same moments. The photos are photo_quadrants.png (red, green, blue and white
 * quarters), so a turn, a slide or a flash shows in every part of the picture. Screens, preview crops,
 * export frames and the export are kept in render-tests/ for the record.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class MoreAnimationsDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var project: Project
    private lateinit var photos: List<PhotoClip>

    /** The animation each photo after the first gets (the first gets Swivel with Repeat, through the panel). */
    private val kinds = listOf(AnimKind.FAST_SLIDE, AnimKind.PUNCH_IN, AnimKind.REVEAL, AnimKind.FLIP_IN, AnimKind.FLASH, AnimKind.SWIVEL)

    @Before
    fun setUp() {
        h.setUp()
        photos = listOf(h.photo(REPEAT_ITEM_MS)) + kinds.map { h.photo(ITEM_MS) }
        project =
            runBlocking {
                var p =
                    ProjectFactory
                        .blank(ProjectId(RandomIds.next()))
                        .addToMain(photos)
                        .setShape(CanvasShape.LANDSCAPE)
                kinds.forEachIndexed { i, k -> p = p.setAnimation(photos[i + 1].id, AnimSlot.START, Anim(k, ANIM_MS.toLong())) }
                assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
                p
            }
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    private fun open(): Project = checkNotNull(h.app.projectRepository.open.value)

    @Test
    fun theNewAnimationsAndRepeatAreChosenInThePanelAndThePreviewShowsWhatTheExportHas() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            val first = photos.first().id
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(first)) } }

            // The first photo's Animation panel, on Start.
            val end = System.currentTimeMillis() + TIMEOUT_MS
            // The photo's bar starts with Duration; Animation is further along it, out of sight on a phone.
            while (!notYetIfBusy { exists(barActionTag(EditAction.DURATION)) }) {
                check(System.currentTimeMillis() < end) { "the photo's bar never came up" }
                runCatching { node(clipTag(first)).performClick() }
                Thread.sleep(500)
            }
            read {
                val scroller = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG))
                if (compose.onAllNodes(scroller).fetchSemanticsNodes().isNotEmpty()) {
                    compose.onAllNodes(scroller).onFirst().performScrollToNode(hasTestTag(barActionTag(EditAction.ANIMATION)))
                }
                node(barActionTag(EditAction.ANIMATION)).performClick()
            }
            compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { exists(animationTabTag(AnimSlot.START)) } }
            settle()
            // Repeat is there, off and greyed out until a start animation is chosen.
            read { node(ANIMATION_REPEAT_TAG).assertIsNotEnabled().assertIsOff() }
            shot("more-anim-1-panel")
            // The news heading and its five, then Swivel.
            read { node(animationTileTag(AnimSlot.START, AnimKind.FLASH)).performScrollTo() }
            for (k in listOf(AnimKind.FAST_SLIDE, AnimKind.PUNCH_IN, AnimKind.REVEAL, AnimKind.FLIP_IN, AnimKind.FLASH, AnimKind.SWIVEL)) {
                assertWithMessage("$k tile").that(exists(animationTileTag(AnimSlot.START, k))).isTrue()
            }
            settle()
            shot("more-anim-2-news-tiles")
            read { node(animationTileTag(AnimSlot.START, AnimKind.SWIVEL)).performScrollTo().performClick() }
            compose.waitUntil(TIMEOUT_MS) {
                open()
                    .clip(first)
                    ?.animations
                    ?.start
                    ?.kind == AnimKind.SWIVEL
            }
            assertThat(
                open()
                    .clip(first)!!
                    .animations.start!!
                    .repeat,
            ).isNull()
            pause()
            read { node(ANIMATION_REPEAT_TAG).performScrollTo().performClick() }
            compose.waitUntil(TIMEOUT_MS) {
                open()
                    .clip(first)
                    ?.animations
                    ?.start
                    ?.repeat != null
            }
            assertThat(
                open()
                    .clip(first)!!
                    .animations.start!!
                    .repeat,
            ).isEqualTo(AnimRepeat(AnimRepeat.DEFAULT_HOLD_MS))
            pause()
            assertThat(exists(ANIMATION_WAIT_TAG)).isTrue()
            read { node(ANIMATION_REPEAT_TAG).performScrollTo() }
            settle()
            shot("more-anim-3-repeat-on")
            // The panel's own length, the one the other photos have, so the export's frames land on known moments.
            val chosen = open().clip(first)!!.animations.start!!
            assertThat(chosen.durationMs).isEqualTo(ANIM_MS.toLong())
            read { node(PANEL_DONE_TAG).performClick() }
            settle()

            // The Repeat photo played live, for the screen recording: in, a wait, back out, a wait, in again.
            seekTo(0f)
            read { compose.onAllNodes(hasText(s(R.string.action_play))).onFirst().performClick() }
            Thread.sleep(REPEAT_ITEM_MS + 1000)
            pause()

            val saved = open()
            assertThat(saved.clip(first)!!.animations.start).isEqualTo(Anim(AnimKind.SWIVEL, chosen.durationMs, repeat = AnimRepeat(3000)))
            val total = saved.totalDurationMs()
            val inMs = chosen.durationMs
            // The moments: two while each one comes in, and on the Repeat photo, its first way in, the wait in, half
            // way back out, the wait out, half way in again and the last wait, on 100 ms steps (the export's 30 fps).
            val spanUs = REPEAT_ITEM_MS * 1000
            val rounds = MotionMath.repeatRounds(inMs * 1000, 3_000_000, spanUs)
            assertThat(rounds).isAtLeast(1)
            val wait = 3000.0

            fun step(ms: Double) = (Math.round(ms / 100.0) * 100)
            val moments = mutableListOf<Triple<String, Long, Long>>()
            for ((name, at) in listOf(
                "in" to step(inMs * 0.3),
                "wait-in" to step(inMs + wait / 2),
                "out" to step(inMs + wait + inMs * 0.7),
                "wait-out" to step(2.0 * inMs + wait * 1.5),
                "in-again" to step(2.0 * inMs + 2 * wait + inMs * 0.3),
                "last-wait" to REPEAT_ITEM_MS - 300,
            )) {
                moments += Triple("repeat-swivel-$name", 0L, at.toLong())
            }
            var startMs = REPEAT_ITEM_MS
            for (k in kinds) {
                for (at in listOf(100L, 200L)) moments += Triple("${k.name.lowercase(Locale.ROOT)}-t$at", startMs, at)
                startMs += ITEM_MS
            }

            // The preview, paused at each moment.
            val bounds = read { node(PREVIEW_TAG).fetchSemanticsNode().boundsInWindow }
            val crop = Rect(bounds.left.toInt() + 1, bounds.top.toInt() + 1, bounds.right.toInt() - 1, bounds.bottom.toInt() - 1)
            val previews = mutableMapOf<String, Bitmap>()
            for ((name, itemStart, at) in moments) {
                seekTo((itemStart + at).toFloat() / total)
                // Read once the preview has drawn the new moment: two screens a second apart that agree.
                var c = Bitmap.createBitmap(shot("more-anim-preview-screen-$name"), crop.left, crop.top, crop.width(), crop.height())
                val by = System.currentTimeMillis() + TIMEOUT_MS
                while (System.currentTimeMillis() < by) {
                    Thread.sleep(1000)
                    composeWhatChanged()
                    val next = Bitmap.createBitmap(shot("more-anim-preview-screen-$name"), crop.left, crop.top, crop.width(), crop.height())
                    val same = difference(c, next) < 0.5
                    c = next
                    if (same) break
                }
                RenderHarness.savePng(c, "more-anim-preview-$name")
                previews[name] = c
            }

            // The saved video, the way the app saves one.
            val outcome = runBlocking { h.pipeline().run(saved.id, ExportQuality.SMALL, "more-animations") {} }
            val done = (outcome as ExportOutcome.Done).done
            h.exported(done.uri)
            val kept = h.keep(done.uri, "more-animations-export.mp4")
            val probe = h.probe(done.uri)
            RenderHarness.report(
                "MOREANIM export ${probe.width}x${probe.height} ${probe.videoDurationUs}us ${probe.videoMime} total=${total}ms",
            )
            assertThat(abs(probe.videoDurationUs - total * 1000)).isLessThan(100_000L)
            val failures = mutableListOf<String>()
            for ((name, itemStart, at) in moments) {
                val frame = RenderHarness.frameAt(kept, (itemStart + at) * 1000)
                RenderHarness.savePng(frame, "more-anim-export-$name")
                // At rest, a moment later, for scale: how different the moving picture is from the still one.
                val rest = RenderHarness.frameAt(kept, (itemStart + if (name.startsWith("repeat")) 1000 else 1500) * 1000)
                val match = difference(previews.getValue(name), frame)
                val moved = difference(frame, rest)
                RenderHarness.report(
                    "MOREANIM %s at %d ms: preview vs export %.1f, export vs at rest %.1f".format(
                        Locale.ROOT,
                        name,
                        itemStart + at,
                        match,
                        moved,
                    ),
                )
                if (match > MATCH_LIMIT) failures += "$name: preview and export differ by $match"
                val still = name.contains("wait-in") || name.contains("last-wait")
                // A tenth of a second in, every one of them is still on its way (by 0.2 s Punch in has all but settled).
                val moving = !still && !name.endsWith("-t200")
                if (moving && moved < MOVED_AT_LEAST) failures += "$name: the export shows no movement ($moved)"
                if (still && moved > MATCH_LIMIT) failures += "$name: the export is not at rest in a wait ($moved)"
            }
            assertWithMessage(failures.joinToString("; ")).that(failures).isEmpty()
        }
    }

    /**
     * A Swivel caption shows in the preview as in the export, on a project whose first item is a video with
     * a repeating Swivel (its playback through a wait out is MoreAnimationsPlaybackDeviceTest's, which runs
     * without a Compose test rule: the rule stops the preview's frame clock while it plays).
     */
    @Test
    fun aSwivelCaptionMatchesTheExport() {
        val seconds =
            com.itsluminous.clearmovie.domain.model.VideoClip(
                ClipId(RandomIds.next()),
                com.itsluminous.clearmovie.domain.model.MediaRef
                    .Store(h.insert("fixtures/seconds.mp4", "video/mp4").toString()),
                sourceDurationMs = 10_000,
            )
        val photo = h.photo(4_000, "fixtures/photo_blue.png")
        val video =
            runBlocking {
                var p =
                    ProjectFactory
                        .blank(ProjectId(RandomIds.next()))
                        .addToMain(listOf(seconds, photo))
                        .setShape(CanvasShape.LANDSCAPE)
                        .setAnimation(seconds.id, AnimSlot.START, Anim(AnimKind.SWIVEL, 500, repeat = AnimRepeat(2000)))
                        .addCaptionFor(photo.id, "Breaking news")
                val caption =
                    p.tracks
                        .flatMap { it.clips }
                        .first { it is com.itsluminous.clearmovie.domain.model.TextClip }
                        .id
                p = p.setAnimation(caption, AnimSlot.START, Anim(AnimKind.SWIVEL, ANIM_MS.toLong()))
                h.app.projectRepository.close()
                assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
                p
            }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(seconds.id)) } }
            settle()
            val bounds = read { node(PREVIEW_TAG).fetchSemanticsNode().boundsInWindow }
            val crop = Rect(bounds.left.toInt() + 1, bounds.top.toInt() + 1, bounds.right.toInt() - 1, bounds.bottom.toInt() - 1)

            fun preview(name: String) = Bitmap.createBitmap(shot(name), crop.left, crop.top, crop.width(), crop.height())

            // The caption on the photo, a tenth of a second into its Swivel, in the preview and in the export.
            val total = video.totalDurationMs()
            val captionAtMs = 10_000L + 100
            seekTo(captionAtMs.toFloat() / total)
            var c = preview("more-anim-preview-screen-caption-swivel")
            val drawnBy = System.currentTimeMillis() + TIMEOUT_MS
            while (System.currentTimeMillis() < drawnBy) {
                Thread.sleep(1000)
                composeWhatChanged()
                val next = preview("more-anim-preview-screen-caption-swivel")
                val same = difference(c, next) < 0.5
                c = next
                // The photo has not been shown before this seek, so the preview loads it now. Until it has, the
                // picture is dark under the caption, and two such screens agree too.
                if (same && darkShare(c) < MOSTLY_DARK) break
            }
            RenderHarness.savePng(c, "more-anim-preview-caption-swivel")
            assertWithMessage("the photo is drawn in the preview").that(darkShare(c)).isLessThan(MOSTLY_DARK)
            val outcome = runBlocking { h.pipeline().run(video.id, ExportQuality.SMALL, "more-animations-video") {} }
            val done = (outcome as ExportOutcome.Done).done
            h.exported(done.uri)
            val kept = h.keep(done.uri, "more-animations-video-export.mp4")
            val frame = RenderHarness.frameAt(kept, captionAtMs * 1000)
            RenderHarness.savePng(frame, "more-anim-export-caption-swivel")
            val rest = RenderHarness.frameAt(kept, (captionAtMs + 1500) * 1000)
            val match = difference(c, frame)
            val turned = difference(frame, rest)
            RenderHarness.report(
                "MOREANIM caption swivel: preview vs export %.1f, export vs at rest %.1f".format(Locale.ROOT, match, turned),
            )
            assertWithMessage("caption preview and export").that(match).isLessThan(MATCH_LIMIT)
            assertWithMessage("the caption is turning").that(turned).isGreaterThan(0.3)
        }
    }

    /** The share of [a], shrunk to 64 x 36, that is near-black in every colour (see [DARK]): 0 to 1. */
    private fun darkShare(a: Bitmap): Double {
        val sa = Bitmap.createScaledBitmap(a, 64, 36, true)
        var dark = 0
        for (y in 0 until 36) {
            for (x in 0 until 64) {
                val p = sa.getPixel(x, y)
                val r = android.graphics.Color.red(p)
                val g = android.graphics.Color.green(p)
                val b = android.graphics.Color.blue(p)
                if (r < DARK && g < DARK && b < DARK) dark++
            }
        }
        return dark / (64.0 * 36)
    }

    /**
     * Mean difference of the two pictures' colours, 0 to 255, both shrunk to 64 x 36. Near-black counts as
     * black: where no picture is, the preview shows its own dark grey (#101010) and the export black.
     */
    private fun difference(
        a: Bitmap,
        b: Bitmap,
    ): Double {
        val sa = Bitmap.createScaledBitmap(a, 64, 36, true)
        val sb = Bitmap.createScaledBitmap(b, 64, 36, true)
        var sum = 0.0
        for (y in 0 until 36) {
            for (x in 0 until 64) {
                val p = sa.getPixel(x, y)
                val q = sb.getPixel(x, y)

                fun c(v: Int) = if (v < DARK) 0 else v
                sum += abs(c(android.graphics.Color.red(p)) - c(android.graphics.Color.red(q))) +
                    abs(c(android.graphics.Color.green(p)) - c(android.graphics.Color.green(q))) +
                    abs(c(android.graphics.Color.blue(p)) - c(android.graphics.Color.blue(q)))
            }
        }
        return sum / (64 * 36 * 3)
    }

    private fun s(id: Int) = context.getString(id)

    /** The cursor at [share] of the video, as the playback slider's own action puts it (TalkBack's). */
    private fun seekTo(share: Float) {
        val slider = hasContentDescription(s(R.string.editor_seek))
        read { compose.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(share) } }
        settle()
    }

    /** A choice in a panel plays the preview: stopped again, so the picture holds still. */
    private fun pause() {
        Thread.sleep(SETTLE_MS)
        val playing = hasText(s(R.string.action_pause))
        read { if (compose.onAllNodes(playing).fetchSemanticsNodes().isNotEmpty()) compose.onAllNodes(playing).onFirst().performClick() }
        settle()
    }

    /** A screenshot of the whole screen, kept in render-tests/ as [name].png. */
    private fun shot(name: String): Bitmap {
        val bitmap = checkNotNull(automation.takeScreenshot())
        FileOutputStream(File(RenderHarness.outDir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    /**
     * Lets Compose apply what changed since the last look. The rule's test clock moves only when the test syncs with
     * Compose, which a screenshot does not, so a photo the preview loads after a seek stays undrawn until then; the
     * app's own frame clock draws it within a second (on Android 10's emulator the load ends after [settle]'s wait,
     * and the preview stayed dark). Compose may not go idle while the preview's players post frames: that is expected.
     */
    private fun composeWhatChanged() {
        try {
            compose.waitForIdle()
        } catch (e: ComposeNotIdleException) {
            // The players kept Compose busy; what changed is applied anyway.
        } catch (e: ComposeTimeoutException) {
            // As above.
        }
    }

    /** Gives the preview time to draw what the model now says (a still is drawn by the preview itself). */
    private fun settle() {
        Thread.sleep(SETTLE_MS)
        runCatching { compose.waitForIdle() }
    }

    private fun upright(scenario: ActivityScenario<MainActivity>) {
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        compose.waitUntil(LAUNCH_TIMEOUT_MS) {
            var turned = false
            runCatching {
                scenario.onActivity {
                    turned = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                }
            }
            turned
        }
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun exists(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** [block], tried again while Compose is busy (the preview's players post frames on a software-GPU emulator). */
    private fun <T> read(block: () -> T): T {
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (true) {
            try {
                return block()
            } catch (e: ComposeNotIdleException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: ComposeTimeoutException) {
                if (System.currentTimeMillis() > end) throw e
            }
            Thread.sleep(200)
        }
    }

    private fun notYetIfBusy(check: () -> Boolean): Boolean =
        try {
            check()
        } catch (e: ComposeNotIdleException) {
            false
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val SETTLE_MS = 1_500L
        const val ITEM_MS = 3_000L

        /** Long enough for one Repeat round with 3 s waits (0.5 + 3 + 1.0 + 6 = 10.5 s) and some to share. */
        const val REPEAT_ITEM_MS = 11_000L
        const val ANIM_MS = 500

        /** Preview (drawn on screen) and export (encoded) of the same moment land within this, 0 to 255. */
        const val MATCH_LIMIT = 6.0

        /** A moving picture differs from the still one by at least this (the preview and export match within 2). */
        const val MOVED_AT_LEAST = 2.5

        /** Below this, a colour channel counts as black. */
        const val DARK = 24

        /** A preview at least this share near-black has not drawn the photo that fills it yet. */
        const val MOSTLY_DARK = 0.5
    }
}
