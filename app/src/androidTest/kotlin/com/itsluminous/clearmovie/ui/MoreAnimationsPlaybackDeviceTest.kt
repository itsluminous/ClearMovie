package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.AnimRepeat
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.setAnimation
import com.itsluminous.clearmovie.domain.model.setShape
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * A video on the photos-and-videos row with a repeating Swivel, played in the real editor
 * (cm-more-animations): it comes in, hides while it waits out, and comes in again with its video still
 * playing (a preview surface that is not drawn stops taking frames and stalls its player). seconds.mp4 is
 * one flat colour per second, so a stalled preview would keep one colour. No Compose test rule here: the
 * rule stops the preview's frame clock while it plays, so Play is tapped through accessibility and the
 * screen read with UiAutomation.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class MoreAnimationsPlaybackDeviceTest {
    private val h = ExportHarness()
    private val automation: UiAutomation by lazy {
        InstrumentationRegistry.getInstrumentation().uiAutomation.also {
            // So the editor's Compose nodes are in the window's accessibility tree.
            it.serviceInfo =
                it.serviceInfo.apply {
                    flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                }
        }
    }
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        h.setUp()
    }

    /** One 10 s video of seconds.mp4 with [kind] as its start animation, repeating with 2 s waits, open in the editor. */
    private fun open(kind: AnimKind) {
        val seconds = VideoClip(ClipId(RandomIds.next()), MediaRef.Store(h.insert("fixtures/seconds.mp4", "video/mp4").toString()), 10_000)
        runBlocking {
            val p =
                ProjectFactory
                    .blank(ProjectId(RandomIds.next()))
                    .addToMain(listOf(seconds))
                    .setShape(CanvasShape.LANDSCAPE)
                    .setAnimation(seconds.id, AnimSlot.START, Anim(kind, 500, repeat = AnimRepeat(2000)))
            assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
        }
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    /** The clickable node that says [text] (as its text or its description), or holds a child that does. */
    private fun find(text: String): AccessibilityNodeInfo? {
        // Walked by hand: the window's text search does not reach Compose's nodes.
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            n ?: return null
            if (n.text?.toString() == text || n.contentDescription?.toString() == text) return n
            for (i in 0 until n.childCount) walk(n.getChild(i))?.let { return it }
            return null
        }
        val hit = walk(automation.rootInActiveWindow) ?: return null
        var n: AccessibilityNodeInfo? = hit
        while (n != null && !n.isClickable) n = n.parent
        return n ?: hit
    }

    private fun waitFor(
        text: String,
        timeoutMs: Long = 60_000,
    ): AccessibilityNodeInfo {
        val by = System.currentTimeMillis() + timeoutMs
        while (true) {
            find(text)?.let { return it }
            check(System.currentTimeMillis() < by) {
                val words = mutableListOf<String>()

                fun walk(n: AccessibilityNodeInfo?) {
                    n ?: return
                    (n.text ?: n.contentDescription)?.let { words += it.toString() }
                    for (i in 0 until n.childCount) walk(n.getChild(i))
                }
                walk(automation.rootInActiveWindow)
                "no \"$text\" on the screen, only: ${words.take(40)}"
            }
            Thread.sleep(250)
        }
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also { node.getBoundsInScreen(it) }

    @Test
    fun aRepeatingSwivelVideoHidesWhileItWaitsOutAndComesInAgainStillPlaying() = playsThroughItsWaitOut(AnimKind.SWIVEL)

    /** A slide waits out moved wholly out of its window, rather than faded or edge-on. */
    @Test
    fun aRepeatingSlideVideoHidesWhileItWaitsOutAndComesInAgainStillPlaying() = playsThroughItsWaitOut(AnimKind.SLIDE_IN_L)

    private fun playsThroughItsWaitOut(kind: AnimKind) {
        open(kind)
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        ActivityScenario.launch(MainActivity::class.java).use {
            val play = waitFor(context.getString(R.string.action_play))
            // The preview is between the title bar and the play bar: its middle band, clear of both.
            val bar = bounds(play)
            val top = bounds(waitFor(context.getString(R.string.editor_export))).top
            Thread.sleep(3_000)
            val band = Rect(0, top / 4, automation.takeScreenshot()!!.width, (bar.top - 8).coerceAtLeast(top / 4 + 2))
            check(play.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Play did not take the tap" }
            val started = System.currentTimeMillis()
            val lits = mutableListOf<Pair<Long, Double>>()
            val shots = mutableListOf<Bitmap>()
            while (System.currentTimeMillis() - started < 13_500) {
                val screen = checkNotNull(automation.takeScreenshot())
                val crop = Bitmap.createBitmap(screen, band.left, band.top + band.height() / 4, band.width(), band.height() / 2)
                val small = Bitmap.createScaledBitmap(crop, 64, 16, true)
                shots += small
                lits += (System.currentTimeMillis() - started) to lit(small)
                Thread.sleep(150)
            }
            find(context.getString(R.string.action_pause))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            FileOutputStream(File(RenderHarness.outDir, "more-anim-playback-${kind.name.lowercase(Locale.ROOT)}-last.png")).use {
                shots.last().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            RenderHarness.report(
                "MOREANIM playback, wall ms to lit: " + lits.joinToString { "%d=%.0f".format(Locale.ROOT, it.first, it.second) },
            )
            val firstLit = lits.indexOfFirst { it.second > LIT }
            assertWithMessage("it came in").that(firstLit).isAtLeast(0)
            val dark = (firstLit until lits.size).firstOrNull { lits[it].second <= DARK_LIT } ?: -1
            assertWithMessage("it hid while it waited out").that(dark).isGreaterThan(firstLit)
            val back = (dark until lits.size).firstOrNull { lits[it].second > LIT } ?: -1
            assertWithMessage("it came in again").that(back).isGreaterThan(dark)
            val hiddenMs = lits[back].first - lits[dark].first
            assertWithMessage(
                "it waited out for about 2 s ($hiddenMs ms)",
            ).that(hiddenMs).isIn(
                com.google.common.collect.Range
                    .closed(1_300L, 2_900L),
            )
            // After it came in again, the colour still changes once a second: the video plays on.
            // (Until the video ends: past it the preview holds its last picture.)
            val after = shots.drop(back + 1).take(((10_000 - 5_500) / 200).toInt())
            val colours = after.map { it.getPixel(32, 8) }.distinct()
            RenderHarness.report("MOREANIM playback $kind after the wait out: ${after.size} screens, ${colours.size} colours")
            assertWithMessage("the video plays on after its wait out").that(colours.size).isAtLeast(2)
        }
    }

    /** How bright a picture is, 0 to 255 (the preview's own dark grey counts as dark). */
    private fun lit(b: Bitmap): Double {
        var sum = 0.0
        for (y in 0 until b.height) {
            for (x in 0 until b.width) {
                val c = b.getPixel(x, y)
                sum += maxOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
            }
        }
        return sum / (b.width * b.height)
    }

    private companion object {
        /** The preview's own background, #101010, and a hidden picture over it stay under this. */
        const val DARK_LIT = 30.0
        const val LIT = 60.0
    }
}
