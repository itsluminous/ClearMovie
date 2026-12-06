package com.itsluminous.clearmovie.record

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.capture.FloatingRecordButton
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.record.FloatingPosition
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * The floating Record / Stop bar over other apps (cm-record-other-app): a tap presses its
 * button, a drag moves it and presses nothing, it stays wholly on the screen clear of the
 * system bars, and it comes back where it was left. Real touches through `input`. While it
 * shows over another app, the screen stays on for it (cm-screen-always-on).
 */
@RunWith(AndroidJUnit4::class)
class FloatingRecordButtonDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs = context.getSharedPreferences("floating-test", Context.MODE_PRIVATE)
    private val state = MutableStateFlow<OtherAppState>(OtherAppState.Ready(OtherAppTarget(ProjectId("p"), TrackId("v"), 0)))
    private val records = AtomicInteger()
    private val stops = AtomicInteger()
    private val backs = AtomicInteger()
    private var bar: FloatingRecordButton? = null

    @Before
    fun setUp() {
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        prefs.edit().clear().commit()
        // Out of the way of the bar: the home screen (an earlier test may have left an app in front).
        shell("input keyevent KEYCODE_HOME")
        SystemClock.sleep(1_500)
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { bar?.hide() }
        prefs.edit().clear().commit()
    }

    /** Runs [command] and waits for it to finish (closing its output early would cut a swipe short); its output. */
    private fun shell(command: String): String =
        android.os.ParcelFileDescriptor
            .AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    private fun show(): FloatingRecordButton {
        lateinit var b: FloatingRecordButton
        instrumentation.runOnMainSync {
            b =
                FloatingRecordButton(
                    context,
                    state,
                    SystemClock::elapsedRealtime,
                    onRecord = { records.incrementAndGet() },
                    onStop = { stops.incrementAndGet() },
                    onBack = { backs.incrementAndGet() },
                    prefs = prefs,
                )
            assertThat(b.show()).isTrue()
        }
        bar = b
        waitForLayout(b)
        return b
    }

    private fun bounds(b: FloatingRecordButton): android.graphics.Rect {
        var r: android.graphics.Rect? = null
        instrumentation.runOnMainSync { r = b.bounds }
        return requireNotNull(r)
    }

    private fun waitForLayout(b: FloatingRecordButton) {
        val until = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < until && bounds(b).width() == 0) SystemClock.sleep(100)
        SystemClock.sleep(500)
    }

    private fun area(b: FloatingRecordButton): FloatingPosition.Area {
        var a: FloatingPosition.Area? = null
        instrumentation.runOnMainSync { a = b.freeArea }
        return requireNotNull(a)
    }

    /** The Record button sits at the bar's start: a point inside it. */
    private fun recordPoint(r: android.graphics.Rect) = (r.left + r.height()) to r.centerY()

    @Test
    fun aTapRecordsAndADragOnlyMoves() {
        // From the default place, at the right edge, where every new install starts.
        val b = show()
        val start = bounds(b)
        val (x, y) = recordPoint(start)
        shell("input tap $x $y")
        SystemClock.sleep(800)
        assertThat(records.get()).isEqualTo(1)
        assertThat(bounds(b)).isEqualTo(start)

        // A drag that starts on the Record button moves the bar by the finger's way and presses nothing (it ends where
        // the finger lifted, even when the phone delivered few moves on the way).
        // To a place inside the free area, so the clamp never changes it (CI's emulators are 320 by 640): up to 300 px
        // left and 400 px down, short of the edges by 8 px. It must be a real drag on every screen, never skipped.
        val free = area(b)
        val dx = maxOf(-300, free.left + 8 - start.left)
        val dy = minOf(400, free.height - free.bottom - 8 - start.bottom)
        assertWithMessage("room to drag on this screen: dx=$dx dy=$dy, bar $start, free $free").that(dx < -40 && dy > 40).isTrue()
        shell("input swipe $x $y ${x + dx} ${y + dy} 600")
        SystemClock.sleep(800)
        val moved = bounds(b)
        assertThat(records.get()).isEqualTo(1)
        assertThat(stops.get()).isEqualTo(0)
        // By the finger's way: the bar ends where the finger lifted (a pixel of rounding).
        assertThat(moved.left - start.left).isIn((dx - 3)..(dx + 3))
        assertThat(moved.top - start.top).isIn((dy - 3)..(dy + 3))

        // Still a button after the move.
        val (x2, y2) = recordPoint(moved)
        shell("input tap $x2 $y2")
        SystemClock.sleep(800)
        assertThat(records.get()).isEqualTo(2)
    }

    @Test
    fun aDragPastTheEdgesKeepsItWholeOnTheScreenClearOfTheBars() {
        val b = show()
        val r = bounds(b)
        val (x, y) = recordPoint(r)
        val free = area(b)
        // To the screen's very corner (a touch outside the screen is not delivered at all): further than the bar may go.
        shell("input swipe $x $y 1 1 600")
        SystemClock.sleep(800)
        val topLeft = bounds(b)
        // At the corner of the free area: below the status bar, inside any cutout.
        assertThat(topLeft.left).isEqualTo(free.left)
        assertThat(topLeft.top).isEqualTo(free.top)
        assertThat(free.top).isGreaterThan(0)
        assertThat(records.get()).isEqualTo(0)
        val (x2, y2) = recordPoint(topLeft)
        // A little further than the bar may go, but out of the navigation bar's gesture area (a touch there is taken
        // by Android and the drag cancelled): the finger holds the bar where it went down on it.
        val endX = free.width - free.right - (topLeft.right - x2) + 12
        val endY = free.height - free.bottom - (topLeft.bottom - y2) + 12
        shell("input swipe $x2 $y2 $endX $endY 600")
        SystemClock.sleep(800)
        val bottomRight = bounds(b)
        // At the other corner: above the navigation bar.
        assertWithMessage("from $topLeft by a swipe from $x2,$y2; now $bottomRight; free $free")
            .that(bottomRight.right)
            .isEqualTo(free.width - free.right)
        assertThat(bottomRight.bottom).isEqualTo(free.height - free.bottom)
        assertThat(free.bottom).isGreaterThan(0)
        assertThat(bottomRight.width()).isEqualTo(r.width())
        assertThat(records.get()).isEqualTo(0)
    }

    @Test
    fun itComesBackWhereItWasLeft() {
        val b = show()
        val (x, y) = recordPoint(bounds(b))
        shell("input swipe $x $y ${x - 250} ${y + 500} 600")
        SystemClock.sleep(800)
        val left = bounds(b)
        instrumentation.runOnMainSync { b.hide() }
        val again = show()
        assertThat(bounds(again)).isEqualTo(left)
    }

    @Test
    fun whileRecordingItShowsStopWithTheTimeAndStops() {
        state.value = OtherAppState.Recording(OtherAppTarget(ProjectId("p"), TrackId("v"), 0), SystemClock.elapsedRealtime() - 65_000)
        val b = show()
        val (x, y) = recordPoint(bounds(b))
        shell("input tap $x $y")
        SystemClock.sleep(800)
        assertThat(stops.get()).isEqualTo(1)
        assertThat(records.get()).isEqualTo(0)
    }

    /** The bar's window as Android lists it in `dumpsys window windows`: its header line and its flags line. */
    private fun barWindow(): Pair<String, String>? {
        val title = context.getString(R.string.other_app_record)
        val lines = shell("dumpsys window windows").lines().map { it.trim() }
        val at = lines.indexOfFirst { it.startsWith("Window #") && it.contains(" $title}") }
        if (at < 0) return null
        val flags = lines.drop(at + 1).takeWhile { !it.startsWith("Window #") }.firstOrNull { it.startsWith("fl=") || it.contains(" fl=") }
        return lines[at] to (flags ?: "")
    }

    /** Whether a `dumpsys window` flags line has FLAG_KEEP_SCREEN_ON: by name (newer Android) or as hex (`fl=#...`). */
    private fun keepsScreenOn(flags: String): Boolean {
        val words = flags.split(" ", "\t").map { it.trim() }.filter { it.isNotEmpty() }
        if ("KEEP_SCREEN_ON" in words || "fl=KEEP_SCREEN_ON" in words) return true
        val hex = words.firstOrNull { it.startsWith("fl=#") }?.removePrefix("fl=#")?.toLongOrNull(16) ?: return false
        return hex and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.toLong() != 0L
    }

    /** `dumpsys window`'s hold line (the window Android keeps the screen on for); null when the dump has none. */
    private fun holdLine(): String? = shell("dumpsys window").lines().map { it.trim() }.firstOrNull { it.startsWith("mHoldScreenWindow=") }

    /** Polls [check] for up to 10 s: the system applies a window change on its next layout pass. */
    private fun eventually(check: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < until) {
            if (check()) return true
            SystemClock.sleep(200)
        }
        return check()
    }

    @Test
    fun theScreenStaysOnWhileItShowsOverAnotherApp() {
        val title = context.getString(R.string.other_app_record)
        // Over the home screen (another app): its window asks Android to keep the screen on.
        show()
        val window = requireNotNull(barWindow()) { "the bar's window is not listed" }
        Log.i("KeepScreenOnTest", "bar shown: ${window.first} ${window.second}")
        assertWithMessage("the bar's flags: ${window.second}").that(keepsScreenOn(window.second)).isTrue()
        // And Android holds the screen on for it, where the dump says which window it holds it for.
        holdLine()?.let { first ->
            var line = first
            eventually { holdLine().also { line = it ?: "" }?.contains(" $title}") == true }
            Log.i("KeepScreenOnTest", "bar shown: $line")
            assertWithMessage(line).that(line).contains(" $title}")
        }
        // While it records, too.
        state.value = OtherAppState.Recording(OtherAppTarget(ProjectId("p"), TrackId("v"), 0), SystemClock.elapsedRealtime())
        SystemClock.sleep(500)
        assertThat(keepsScreenOn(requireNotNull(barWindow()).second)).isTrue()

        // Gone: no window of ClearMovie holds the screen on any more.
        instrumentation.runOnMainSync { bar?.hide() }
        assertWithMessage("the bar's window is still listed").that(eventually { barWindow() == null }).isTrue()
        holdLine()?.let { first ->
            var line = first
            eventually { holdLine().also { line = it ?: "" }?.contains(" $title}") != true }
            Log.i("KeepScreenOnTest", "bar hidden: $line")
            assertWithMessage(line).that(line).doesNotContain(" $title}")
            assertWithMessage(line).that(line).doesNotContain(context.packageName)
        }
    }
}
