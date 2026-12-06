package com.itsluminous.clearmovie.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.domain.record.FloatingPosition
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

const val FLOATING_BAR_TAG = "other_app_floating_bar"
const val FLOATING_RECORD_TAG = "other_app_floating_record"
const val FLOATING_STOP_TAG = "other_app_floating_stop"
const val FLOATING_BACK_TAG = "other_app_floating_back"

/**
 * The tiny floating Record / Stop bar over other apps (cm-record-other-app),
 * shown only during a session and only when the user allowed "Display over
 * other apps". It never takes the keyboard (not focusable) and covers only
 * its own small size, so touches anywhere else go to the app beneath.
 *
 * A finger that moves past the touch slop drags it (the buttons under the
 * finger are then cancelled, so a drag never records or stops); a tap still
 * presses them. It is kept wholly on the screen, clear of the status and
 * navigation bars, and its last place is remembered for the next session.
 *
 * While it shows, the screen stays on (cm-screen-always-on): its window
 * carries FLAG_KEEP_SCREEN_ON, so no wake lock or permission is needed, and
 * the phone's own screen timeout applies again once it is gone.
 */
class FloatingRecordButton(
    private val context: Context,
    private val state: StateFlow<OtherAppState>,
    private val elapsedMs: () -> Long,
    private val onRecord: () -> Unit,
    private val onStop: () -> Unit,
    private val onBack: () -> Unit,
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
) {
    /**
     * A window context for an overlay on the phone's own screen (Android 11+), so the window
     * metrics are the screen's whatever context made the bar (a service, a test).
     */
    private val ui: Context =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.let { display ->
                context.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            } ?: context
        } else {
            context
        }
    private val wm = ui.getSystemService(WindowManager::class.java)
    private var frame: DragFrame? = null
    private var owner: OverlayOwner? = null
    private val params =
        WindowManager
            .LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // Screen coordinates (not below the status bar), so FloatingPosition keeps it clear of the bars itself.
                // The screen stays on while it shows, so a long sound is not cut off by the screen timing out.
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                // The window's name for accessibility services.
                title = context.getString(R.string.other_app_record)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            }

    val shown: Boolean get() = frame != null

    /** Where the bar is (its top left, screen pixels) and its size, while shown; for tests. */
    @VisibleForTesting
    internal val bounds: android.graphics.Rect?
        get() = frame?.let { android.graphics.Rect(params.x, params.y, params.x + it.width, params.y + it.height) }

    /** The free area the bar keeps to (the screen without its bars), as it measures it; for tests. */
    @VisibleForTesting
    internal val freeArea: FloatingPosition.Area get() = area()

    /** Shows the bar where it was last left. False when it could not be (no permission). */
    fun show(): Boolean {
        if (frame != null) return true
        val o = OverlayOwner().also { it.start() }
        val compose =
            ComposeView(Localized(ui, context)).apply {
                setContent {
                    ClearMovieTheme {
                        FloatingBar(state, elapsedMs, onRecord, onStop, onBack)
                    }
                }
            }
        val f =
            DragFrame(ui, ::moveBy, ::dragStarted, ::dragEnded).apply {
                // On the window's root: Compose looks for them there.
                setViewTreeLifecycleOwner(o)
                setViewTreeSavedStateRegistryOwner(o)
                addView(compose)
            }
        // Placed once it knows its size; until then, where it was last time, roughly.
        // Its first size places it where it was left; later ones (Record, Stop with the time, Saving) keep it where it
        // is, only kept whole on the screen, and never under a finger that drags it.
        f.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
            if (r - l == or - ol && b - t == ob - ot) return@addOnLayoutChangeListener
            when {
                !placed -> place(v)
                !dragging -> keepOnScreen(v)
            }
        }
        val start = remembered(0, 0)
        params.x = start.first
        params.y = start.second
        try {
            wm.addView(f, params)
        } catch (e: WindowManager.BadTokenException) {
            o.stop()
            return false
        } catch (e: SecurityException) {
            o.stop()
            return false
        }
        frame = f
        owner = o
        return true
    }

    fun hide() {
        frame?.let { runCatching { wm.removeViewImmediate(it) } }
        frame = null
        placed = false
        dragging = false
        owner?.stop()
        owner = null
    }

    /** The screen turned or changed size: the bar goes to the same part of it. */
    fun screenChanged() {
        frame?.let { if (!dragging) place(it) }
    }

    /** Whether the bar has been put where it was left (at its first size). */
    private var placed = false

    /** A finger is dragging it. */
    private var dragging = false

    private fun place(v: View) {
        val (x, y) = remembered(v.width, v.height)
        placed = v.width > 0
        params.x = x
        params.y = y
        frame?.let { runCatching { wm.updateViewLayout(it, params) } }
    }

    private fun keepOnScreen(v: View) {
        val (x, y) = FloatingPosition.clamp(params.x, params.y, v.width, v.height, area())
        if (x == params.x && y == params.y) return
        params.x = x
        params.y = y
        frame?.let { runCatching { wm.updateViewLayout(it, params) } }
    }

    private fun remembered(
        w: Int,
        h: Int,
    ): Pair<Int, Int> =
        FloatingPosition.fromFraction(
            prefs.getFloat(KEY_FX, FloatingPosition.DEFAULT_FX),
            prefs.getFloat(KEY_FY, FloatingPosition.DEFAULT_FY),
            w,
            h,
            area(),
        )

    private var dragFromX = 0
    private var dragFromY = 0

    private fun dragStarted() {
        dragging = true
        dragFromX = params.x
        dragFromY = params.y
    }

    private fun moveBy(
        dx: Int,
        dy: Int,
    ) {
        val f = frame ?: return
        val (x, y) = FloatingPosition.clamp(dragFromX + dx, dragFromY + dy, f.width, f.height, area())
        params.x = x
        params.y = y
        runCatching { wm.updateViewLayout(f, params) }
    }

    private fun dragEnded() {
        dragging = false
        val f = frame ?: return
        val (fx, fy) = FloatingPosition.toFraction(params.x, params.y, f.width, f.height, area())
        prefs
            .edit()
            .putFloat(KEY_FX, fx)
            .putFloat(KEY_FY, fy)
            .apply()
    }

    /** The screen without its status bar, navigation bar and cutout. */
    private fun area(): FloatingPosition.Area {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val insets =
                metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return FloatingPosition.Area(
                metrics.bounds.width(),
                metrics.bounds.height(),
                top = insets.top,
                bottom = insets.bottom,
                left = insets.left,
                right = insets.right,
            )
        }
        @Suppress("DEPRECATION")
        val real = android.util.DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
        // Android 10: the attached window's own insets (the navigation bar is at the side when the phone is held
        // sideways, and a cutout counts), else the bars' usual sizes.
        val insets =
            frame?.rootWindowInsets?.let {
                WindowInsetsCompat
                    .toWindowInsetsCompat(it)
                    .getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            }
        if (insets != null && (insets.top > 0 || insets.bottom > 0 || insets.left > 0 || insets.right > 0)) {
            return FloatingPosition.Area(real.widthPixels, real.heightPixels, insets.top, insets.bottom, insets.left, insets.right)
        }
        return FloatingPosition.Area(
            real.widthPixels,
            real.heightPixels,
            top = dimen("status_bar_height"),
            bottom = dimen("navigation_bar_height"),
        )
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun dimen(name: String): Int {
        val id = ui.resources.getIdentifier(name, "dimen", "android")
        return if (id != 0) ui.resources.getDimensionPixelSize(id) else 0
    }

    /**
     * Holds the bar and tells a drag from a tap by the raw screen position of
     * the finger: past the touch slop it takes the touch from the buttons
     * (they see a cancel, so nothing is pressed) and moves the window.
     */
    @SuppressLint("ViewConstructor")
    private class DragFrame(
        context: Context,
        private val moveBy: (Int, Int) -> Unit,
        private val started: () -> Unit,
        private val ended: () -> Unit,
    ) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var dragging = false

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    dragging = false
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && FloatingPosition.isDrag(ev.rawX - downX, ev.rawY - downY, slop)) {
                        dragging = true
                        started()
                    }
                }
            }
            return dragging
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // On the bar's own edge, not a button: still a drag once it moves.
                    downX = ev.rawX
                    downY = ev.rawY
                    dragging = false
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && FloatingPosition.isDrag(ev.rawX - downX, ev.rawY - downY, slop)) {
                        dragging = true
                        started()
                    }
                    if (dragging) moveBy((ev.rawX - downX).toInt(), (ev.rawY - downY).toInt())
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // Where the finger lifted: a quick flick (or a busy phone) can lift past its last move.
                    if (dragging && ev.actionMasked == MotionEvent.ACTION_UP) moveBy((ev.rawX - downX).toInt(), (ev.rawY - downY).toInt())
                    if (dragging) ended()
                    dragging = false
                }
            }
            return true
        }
    }

    /** The lifecycle a Compose view outside an activity needs. */
    private class OverlayOwner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

        fun start() {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    companion object {
        private const val PREFS = "other_app_floating"
        const val KEY_FX = "fx"
        const val KEY_FY = "fy"
    }
}

/** The bar itself: Record, or Stop with the time recorded so far; and Back to ClearMovie. */
@Composable
internal fun FloatingBar(
    state: StateFlow<OtherAppState>,
    elapsedMs: () -> Long,
    onRecord: () -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit,
) {
    val now by state.collectAsState()
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
        // Room around it inside the window, more below where the shadow falls, so the shadow is drawn whole.
        modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 16.dp).testTag(FLOATING_BAR_TAG),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (val s = now) {
                is OtherAppState.Recording -> {
                    var tick by remember { mutableLongStateOf(elapsedMs()) }
                    LaunchedEffect(s.sinceMs) {
                        while (true) {
                            tick = elapsedMs()
                            delay(TICK_MS)
                        }
                    }
                    val seconds = ((tick - s.sinceMs) / 1000).coerceAtLeast(0)
                    val time = stringResource(R.string.duration_minutes_seconds, seconds / 60, seconds % 60)
                    val said = stringResource(R.string.other_app_recording_cd, time)
                    Button(
                        onClick = onStop,
                        contentPadding = BUTTON_PADDING,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        modifier =
                            Modifier.widthIn(min = BUTTON_MIN_WIDTH).testTag(FLOATING_STOP_TAG).clearAndSetSemantics {
                                contentDescription = said
                                onClick { onStop().let { true } }
                            },
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_stop),
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(time)
                    }
                }

                is OtherAppState.Saving -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        contentPadding = BUTTON_PADDING,
                        modifier = Modifier.widthIn(min = BUTTON_MIN_WIDTH),
                    ) {
                        CircularProgressIndicator(Modifier.size(ButtonDefaults.IconSize), strokeWidth = 2.dp)
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(R.string.other_app_saving))
                    }
                }

                else -> {
                    Button(
                        onClick = onRecord,
                        contentPadding = BUTTON_PADDING,
                        modifier = Modifier.widthIn(min = BUTTON_MIN_WIDTH).testTag(FLOATING_RECORD_TAG),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_record_dot),
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(R.string.other_app_record_action))
                    }
                }
            }
            IconButton(onClick = onBack, modifier = Modifier.testTag(FLOATING_BACK_TAG)) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.other_app_back))
            }
        }
    }
}

private const val TICK_MS = 250L

/** One width for Record, Stop with the time, and Saving, so the bar keeps its size as it changes. */
private val BUTTON_MIN_WIDTH = 136.dp
private val BUTTON_PADDING = PaddingValues(horizontal = 16.dp)

/**
 * The window context [ui] (it may hold windows) with [app]'s resources, so the bar is in the in-app
 * language as the notification is: a display or window context made from a service does not carry it.
 */
private class Localized(
    ui: Context,
    private val app: Context,
) : android.content.ContextWrapper(ui) {
    override fun getResources(): android.content.res.Resources = app.resources
}
