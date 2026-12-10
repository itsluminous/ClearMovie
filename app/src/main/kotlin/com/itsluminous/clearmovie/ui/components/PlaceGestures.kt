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
import androidx.compose.ui.input.pointer.PointerId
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
 *
 * With [placeGestures]'s hold on (cm-two-pictures-drag-swap), a first
 * finger that stays within the touch slop for the phone's touch-and-hold
 * time, with no second finger down, is offered to [hold] where it is then:
 * true makes the touch a held drag. Once that finger moves past the touch
 * slop, [drag] is called with where it is, on every move, other fingers left
 * out, until it lifts; then [end]. Lifted before it moved, the hold is [end]
 * and then a [tap]. A second finger that comes down before it moved gives the
 * hold up ([unhold]), and the touch carries on as before, as a pinch. False
 * from [hold] lets the touch carry on as before (a drag after it is a drag).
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

    /** The first finger stayed still, at [at] now, for the hold time, alone: true takes the touch as a held drag. */
    fun hold(at: Offset): Boolean = false

    /** In a held drag, the held finger is at [at], in pixels of the layer, past the touch slop from where it was held. */
    fun drag(at: Offset) = Unit

    /** A second finger came down on a held drag before the held finger moved: the touch is no longer held. */
    fun unhold() = Unit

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
 * and the gesture in progress carries on with it. With [hold], a finger held
 * still for the phone's touch-and-hold time may start a held drag
 * ([PlaceGestureCallbacks.hold]).
 */
fun Modifier.placeGestures(
    hold: Boolean = false,
    callbacks: () -> PlaceGestureCallbacks,
): Modifier =
    pointerInput(hold) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A touch something on the preview already took (a caption's handle) is not one to claim.
            if (down.isConsumed) return@awaitEachGesture
            val first = callbacks().claim(down.position)
            val at = if (first) down.position else secondFingerClaim(callbacks) ?: return@awaitEachGesture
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
            // Whether only the first finger has been down, where it is, and whether the touch became a held drag.
            var alone = first
            var last = down.position
            var held = false
            var dragged = false

            // One event of the touch, as before: false when the gesture goes on.
            fun step(event: PointerEvent): Boolean {
                if (event.changes.none { it.pressed }) {
                    lifted = true
                    return true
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
                    if (!callbacks().change(pan, zoom)) return true
                }
                if (event.changes.count { it.pressed } > 1) alone = false
                event.changes.firstOrNull { it.id == down.id }?.let { last = it.position }
                return false
            }
            try {
                var over = false
                // A finger held still, alone, for the touch-and-hold time may make this a held drag
                // (cm-two-pictures-drag-swap).
                if (hold && first) {
                    val waited =
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (!over && !started && alone) over = step(awaitPointerEvent())
                        }
                    held = waited == null && callbacks().hold(last)
                }
                if (held) {
                    when (val ended = followHeld(down.id, last, slop, callbacks)) {
                        is Held.Lifted -> {
                            lifted = true
                            dragged = ended.dragged
                        }

                        is Held.Second -> {
                            // Not held any more: the touch goes on as before, from the event that brought the finger down.
                            held = false
                            callbacks().unhold()
                            over = step(ended.event)
                            while (!over) over = step(awaitPointerEvent())
                        }
                    }
                } else {
                    while (!over) over = step(awaitPointerEvent())
                }
            } finally {
                // A cancelled gesture (the system took the touch) throws out of the loop: never a tap.
                if (started || held) callbacks().end()
            }
            // A held finger lifted where it was held is a tap too, once the hold has ended.
            if (lifted && !started && (!held || !dragged)) callbacks().tap(at)
        }
    }

/** How a held drag ended: its finger [Lifted] (after it [dragged], or where it was held), or a [Second] finger came down first. */
private sealed interface Held {
    data class Lifted(
        val dragged: Boolean,
    ) : Held

    data class Second(
        val event: PointerEvent,
    ) : Held
}

/**
 * A held drag (cm-two-pictures-drag-swap): once [finger] is past [slop] from [from], its place on each move, until it
 * lifts. Every move is taken meanwhile, so nothing under the layer scrolls. Before it moved, a second finger coming down
 * ends it, with that event.
 */
private suspend fun AwaitPointerEventScope.followHeld(
    finger: PointerId,
    from: Offset,
    slop: Float,
    callbacks: () -> PlaceGestureCallbacks,
): Held {
    var dragged = false
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == finger }
        if (change == null || !change.pressed) return Held.Lifted(dragged)
        if (!dragged && event.changes.any { it.id != finger && it.changedToDownIgnoreConsumed() && !it.isConsumed }) {
            return Held.Second(event)
        }
        if (!dragged && (change.position - from).getDistance() > slop) dragged = true
        // Read before the moves are taken: a taken move reads as none.
        val moved = change.positionChanged()
        event.consumeMoves()
        if (dragged && moved) callbacks().drag(change.position)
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
