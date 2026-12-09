package com.itsluminous.clearmovie.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs

/**
 * What a [placeGestures] layer is told about a touch (cm-pip-touch).
 *
 * [claim] is asked where a first finger lands, in pixels of the layer: true
 * makes the gesture this layer's (a touch on the box it places), false leaves
 * it alone, unconsumed, for whatever is under the layer. A claimed touch that
 * lifts before it moves is a [tap]. Once it moves past the touch slop, or a
 * second finger pinches, [start] is called, then [change] with the pan (in
 * pixels) and the zoom since the gesture started on every move, and [end]
 * once, however the gesture ends (lifted, or cancelled).
 */
interface PlaceGestureCallbacks {
    fun claim(at: Offset): Boolean

    fun tap(at: Offset) = Unit

    fun start(at: Offset) = Unit

    fun change(
        pan: Offset,
        zoom: Float,
    )

    fun end() = Unit
}

/**
 * One finger drags, two fingers pinch: the preview's way of placing a box
 * (cm-pip-touch; captions, frames, photos and videos can use it the same
 * way). Put it on the box that holds the preview and whatever else takes
 * touches on it (a caption's handles): as their parent it sees every
 * finger, the second one of a pinch too, after they have had their turn,
 * and it leaves a touch it does not [claim][PlaceGestureCallbacks.claim]
 * unconsumed, so the others work as before. [callbacks] may change on every
 * recomposition; the gesture in progress carries on with the newest.
 */
@Composable
fun Modifier.placeGestures(callbacks: PlaceGestureCallbacks): Modifier {
    val latest by rememberUpdatedState(callbacks)
    return this.then(
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // A touch something on the preview already took (a caption's handle) is not one to claim.
                if (down.isConsumed || !latest.claim(down.position)) return@awaitEachGesture
                down.consume()
                val slop = viewConfiguration.touchSlop
                var pan = Offset.Zero
                var zoom = 1f
                // How far apart the fingers were when the second one came down: a pinch starts once that changes.
                var firstSpan: Float? = null
                var started = false
                var lifted = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) {
                            lifted = true
                            break
                        }
                        pan += event.calculatePan()
                        zoom *= event.calculateZoom()
                        val span = event.calculateCentroidSize(useCurrent = true)
                        if (firstSpan == null && event.changes.count { it.pressed } > 1) firstSpan = span
                        if (!started && PlaceGestureMath.pastSlop(pan, firstSpan ?: span, span, slop)) {
                            started = true
                            latest.start(down.position)
                        }
                        if (started) {
                            latest.change(pan, zoom)
                            event.consumeMoves()
                        }
                    }
                } finally {
                    if (started) latest.end()
                }
                if (lifted && !started) latest.tap(down.position)
            }
        },
    )
}

private fun PointerEvent.consumeMoves() = changes.forEach { if (it.positionChanged()) it.consume() }

/** The pure rules of [placeGestures], unit-tested. */
object PlaceGestureMath {
    /**
     * Whether a gesture has moved [pan] pixels, or pinched its fingers from
     * [firstSpan] to [span] apart (their distance from their middle), past
     * [slop].
     */
    fun pastSlop(
        pan: Offset,
        firstSpan: Float,
        span: Float,
        slop: Float,
    ): Boolean = pan.getDistance() > slop || abs(span - firstSpan) > slop
}
