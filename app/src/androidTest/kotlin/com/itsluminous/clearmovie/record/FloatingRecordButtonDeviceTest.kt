package com.itsluminous.clearmovie.record

import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.capture.FloatingRecordButton
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.TrackId
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * The floating Record / Stop bar over other apps (cm-record-other-app): a tap presses its
 * button, a drag moves it and presses nothing, it stays wholly on the screen clear of the
 * system bars, and it comes back where it was left. Real touches through `input`.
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

    /** Runs [command] and waits for it to finish (closing its output early would cut a swipe short). */
    private fun shell(command: String) {
        android.os.ParcelFileDescriptor
            .AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes() }
    }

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
        val dx = -minOf(300, start.left)
        assumeTrue("room to drag left", dx < -40)
        shell("input swipe $x $y ${x + dx} ${y + 400} 600")
        SystemClock.sleep(800)
        val moved = bounds(b)
        assertThat(records.get()).isEqualTo(1)
        assertThat(stops.get()).isEqualTo(0)
        assertThat(moved.left - start.left).isIn((dx - 30)..(dx + 30))
        assertThat(moved.left).isAtLeast(0)
        assertThat(moved.top - start.top).isIn(370..430)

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
        val screen = android.graphics.Point()
        @Suppress("DEPRECATION")
        context.getSystemService(android.view.WindowManager::class.java).defaultDisplay.getRealSize(screen)
        // To the screen's very corner (a touch outside the screen is not delivered at all): further than the bar may go.
        shell("input swipe $x $y 1 1 600")
        SystemClock.sleep(800)
        val topLeft = bounds(b)
        assertThat(topLeft.left).isAtLeast(0)
        // Below the status bar.
        assertThat(topLeft.top).isGreaterThan(0)
        assertThat(records.get()).isEqualTo(0)
        val (x2, y2) = recordPoint(topLeft)
        shell("input swipe $x2 $y2 ${screen.x - 2} ${screen.y - 2} 600")
        SystemClock.sleep(800)
        val bottomRight = bounds(b)
        assertThat(bottomRight.right).isAtMost(screen.x)
        // Above the navigation bar.
        assertThat(bottomRight.bottom).isLessThan(screen.y)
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
}
