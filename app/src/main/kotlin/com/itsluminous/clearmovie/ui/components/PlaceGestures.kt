package com.itsluminous.clearmovie.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs

/**
 * What a [placeGestures] layer is told about a touch (cm-pip-touch).
 *
 * [claim] is asked where a first finger lands, in pixels of the layer, and,
 * when that finger is not claimed, where the middle of the fingers is once a
 * second one comes down (a pinch made astride a small box): true makes the
 * gesture this layer's (a touch on the box it places), false leaves it alone,
 * unconsumed, for whatever else is on the layer. A claimed touch that lifts
 * before it moves is a [tap]. Once it moves past the touch slop, or the
 * fingers pinch, [start] is called, then [change] with the pan (in pixels)
 * and the zoom since the gesture started on every move, and [end] once,
 * however the gesture ends (lifted, or cancelled). [change] returns false to
 * end the gesture early (the box it moved is gone). Once a gesture has two
 * fingers down, [pivot] is called once, after [start], with the point the
 * zoom is about (cm-place-others): the middle of the fingers then, less the
 * pan up to that moment, so a zoom about it and the whole pan keep what is
 * between the fingers there.
 */
interface PlaceGestureCallbacks {
    fun claim(at: Offset): Boolean

    fun tap(at: Offset) = Unit

    fun start(at: Offset) = Unit

    fun change(
        pan: Offset,
        zoom: Float,
    ): Boolean

    fun pivot(at: Offset) = Unit

    /**
     * A second finger came down at [middle] (the middle of the fingers) before the gesture started, on a touch the
     * first finger claimed (cm-place-others): the layer may hold something else for the pinch, such as a small box the
     * fingers are astride while the first one landed on the picture under it.
     */
    fun second(middle: Offset) = Unit

    fun end() = Unit
}

/**
 * One finger drags, two fingers pinch: the preview's way of placing a box
 * (cm-pip-touch; captions, frames, photos and videos can use it the same
 * way). Put it on the box that holds the preview and whatever else takes
 * touches on it (a caption's handles): as their parent it sees every
 * finger, the second one of a pinch too, after they have had their turn,
 * and it leaves a touch it does not [claim][PlaceGestureCallbacks.claim]
 * unconsumed, so the others work as before. [callbacks] is read on every
 * event, so the caller hands over its newest (through rememberUpdatedState)
 * and the gesture in progress carries on with it.
 */
fun Modifier.placeGestures(callbacks: () -> PlaceGestureCallbacks): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A touch something on the preview already took (a caption's handle) is not one to claim.
            if (down.isConsumed) return@awaitEachGesture
            val at =
                if (callbacks().claim(down.position)) {
                    down.position
                } else {
                    secondFingerClaim(callbacks) ?: return@awaitEachGesture
                }
            down.consume()
            val slop = viewConfiguration.touchSlop
            var pan = Offset.Zero
            var zoom = 1f
            // How far apart the fingers were when the second one came down: a pinch starts once that changes.
            var firstSpan: Float? = null
            var started = false
            var lifted = false
            // Where the zoom is about, once two fingers are down: told to the callbacks once, after start.
            var pivot: Offset? = null
            var pivotSent = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.none { it.pressed }) {
                        lifted = true
                        break
                    }
                    pan += event.calculatePan()
                    zoom *= event.calculateZoom()
                    // An event that brings a finger down or lifts one leaves that finger out of the spread, which would
                    // then read as a pinch: the fingers' spread is measured again from the next event.
                    val fingersChanged = event.changes.any { it.changedToDownIgnoreConsumed() || it.changedToUpIgnoreConsumed() }
                    if (fingersChanged) firstSpan = null
                    val span = event.calculateCentroidSize(useCurrent = true)
                    if (!fingersChanged && firstSpan == null && event.changes.count { it.pressed } > 1) firstSpan = span
                    val pressed = event.changes.filter { it.pressed }
                    // A second finger something else took (a caption's handle) is not one to hand over.
                    val secondDown = event.changes.any { it.changedToDownIgnoreConsumed() }
                    val secondTaken = event.changes.any { it.changedToDownIgnoreConsumed() && it.isConsumed }
                    if (!started && secondDown && pressed.size == 2 && !secondTaken) {
                        // Worked out here: calculateCentroid leaves out a finger in the event that brings it down.
                        callbacks().second(pressed.fold(Offset.Zero) { sum, it -> sum + it.position } / 2f)
                    }
                    if (pivot == null && !fingersChanged && pressed.size > 1) {
                        pivot = event.calculateCentroid(useCurrent = true) - pan
                    }
                    // On such an event only how far the fingers moved counts.
                    val past =
                        if (fingersChanged) {
                            pan.getDistance() > slop
                        } else {
                            PlaceGestureMath.pastSlop(
                                pan,
                                firstSpan ?: span,
                                span,
                                slop,
                            )
                        }
                    if (!started && past) {
                        started = true
                        callbacks().start(at)
                    }
                    if (started) {
                        pivot?.takeUnless { pivotSent }?.let {
                            pivotSent = true
                            callbacks().pivot(it)
                        }
                        event.consumeMoves()
                        if (!callbacks().change(pan, zoom)) break
                    }
                }
            } finally {
                // A cancelled gesture (the system took the touch) throws out of the loop: never a tap.
                if (started) callbacks().end()
            }
            if (lifted && !started) callbacks().tap(at)
        }
    }

/**
 * Watches, without taking anything, a touch whose first finger missed: when a
 * second finger comes down before the first lifts, the middle of the two is
 * offered to [PlaceGestureCallbacks.claim]. The middle, or null when the
 * touch ends first, something else takes it, or the middle is not claimed.
 */
private suspend fun AwaitPointerEventScope.secondFingerClaim(callbacks: () -> PlaceGestureCallbacks): Offset? {
    while (true) {
        val event = awaitPointerEvent()
        val pressed = event.changes.filter { it.pressed }
        if (pressed.isEmpty() || event.changes.any { it.isConsumed }) return null
        if (pressed.size > 1) {
            // Worked out here: calculateCentroid leaves out a finger in the event that brings it down.
            val middle = pressed.fold(Offset.Zero) { sum, it -> sum + it.position } / pressed.size.toFloat()
            return middle.takeIf { callbacks().claim(it) }
        }
    }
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
