package com.itsluminous.clearmovie.ui.editor

import android.graphics.Bitmap
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.PipOutline
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.render.media3.MediaResolver
import com.itsluminous.clearmovie.render.media3.PipShapeMask
import com.itsluminous.clearmovie.render.plan.Mask
import com.itsluminous.clearmovie.render.plan.MotionFrame
import com.itsluminous.clearmovie.render.plan.MotionMath
import com.itsluminous.clearmovie.render.plan.Placement
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.PreviewSchedule.LayerRef
import com.itsluminous.clearmovie.render.plan.PreviewSchedule.MainContent
import com.itsluminous.clearmovie.render.plan.Source
import com.itsluminous.clearmovie.render.preview.LayeredPreviewEngine
import com.itsluminous.clearmovie.render.preview.PreviewState
import com.itsluminous.clearmovie.render.preview.StillLoader
import com.itsluminous.clearmovie.ui.theme.LocalMediaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Test tag of the preview's canvas (the video's shape). */
const val PREVIEW_TAG = "editor_preview"

/** Test tag of a caption's box in the preview. */
const val PREVIEW_CAPTION_TAG = "editor_preview_caption"

/** Test tag of a picture-in-picture item's box in the preview. */
const val PREVIEW_PIP_TAG = "editor_preview_pip"

/**
 * The layered preview (render decision D1): a canvas of the video's shape (laid
 * out by the caller, cm-aspect-ratio) on which the rows
 * are drawn in stacking order, bottom first, as the export draws them. MAIN
 * is the plain player's picture placed where the plan puts it (full frame
 * for the intro, into the frame's window for the user's items, cropped or
 * fitted by the item's fit), or a still the preview draws itself; during a
 * transition the outgoing item's tail is drawn with it, under or over it as
 * the export's lanes are; each frame row is its keyed player over it;
 * captions are text in their boxes. Transitions and animations are drawn
 * from the plan's [com.itsluminous.clearmovie.render.plan.PictureMotion] with
 * the export's own curves ([MotionMath]), every frame while playing.
 */
@OptIn(UnstableApi::class)
@Composable
fun LayeredPreview(
    engine: LayeredPreviewEngine,
    schedule: PreviewSchedule,
    state: PreviewState,
    stills: StillLoader,
    resolver: MediaResolver?,
    modifier: Modifier = Modifier,
) {
    val media = LocalMediaColors.current
    // The players report their time ten times a second; while playing, the motion follows the
    // MAIN player's own clock on every frame. The clock is read only in the draw phase (graphics
    // layers and draw lambdas), so a frame redraws the moving layers without recomposing the
    // preview: recomposing every frame kept a slow phone's main thread busy enough to stop
    // answering touches.
    val clock = remember { mutableLongStateOf(state.positionUs) }
    LaunchedEffect(state.playing, state.loads, state.positionUs.takeUnless { state.playing }) {
        clock.longValue = state.positionUs
        if (!state.playing) return@LaunchedEffect
        while (true) {
            withInfiniteAnimationFrameNanos { clock.longValue = engine.positionUs }
        }
    }
    val now: () -> Long = remember(clock) { { clock.longValue } }
    // MAIN's item by the clock, not by the player's last report: the player says it moved on to the
    // next item a moment after that item's first picture is on screen, which then showed with the
    // item before's place and motion (a video full screen before going into the frame's window).
    // Read through derivedStateOf, the clock recomposes the preview only when the item changes.
    val mainIndex by remember(schedule, clock) { derivedStateOf { schedule.mainIndexAt(clock.longValue) } }
    BoxWithConstraints(modifier.clipToBounds().background(media.previewBackground).testTag(PREVIEW_TAG)) {
        val w = maxWidth
        val h = maxHeight
        val aspect = if (h.value > 0f) (w / h).toDouble() else CANVAS_ASPECT
        for (layer in schedule.layerOrder) {
            key(layer) {
                when (layer) {
                    LayerRef.Main -> {
                        MainLayer(engine, schedule, state, mainIndex, now, stills, resolver, w, h, aspect)
                    }

                    is LayerRef.Overlay -> {
                        val lane = schedule.overlays.getOrNull(layer.index)
                        // A new surface for each load: see PreviewState.loads.
                        if (lane != null) {
                            key(state.loads) {
                                OverlayLayer(engine, layer.index, lane, state, stills, resolver, w, h)
                            }
                        }
                    }

                    is LayerRef.Captions -> {
                        CaptionLayer(schedule, layer, state.positionUs, now, w, h, aspect)
                    }
                }
            }
        }
    }
}

/**
 * What one MAIN picture shows: the player's video on a surface, or a still.
 * [motionAt] gives its motion at a time of the video (read while drawing);
 * [showsAt] whether it shows then at all.
 */
private class Picture(
    val content: MainContent,
    val placement: Placement,
    val videoSize: VideoSize?,
    /** Whether the player's surface holds this picture's own video yet (else it is drawn hidden). */
    val surfaceReady: Boolean,
    val motionAt: (Long) -> MotionFrame,
    val showsAt: (Long) -> Boolean,
)

@OptIn(UnstableApi::class)
@Composable
private fun MainLayer(
    engine: LayeredPreviewEngine,
    schedule: PreviewSchedule,
    state: PreviewState,
    mainIndex: Int,
    now: () -> Long,
    stills: StillLoader,
    resolver: MediaResolver?,
    w: Dp,
    h: Dp,
    aspect: Double,
) {
    val entry = schedule.main.getOrNull(mainIndex) ?: schedule.main.firstOrNull() ?: return
    // The tail playing now, else the next one (composed a little early, so it is ready when its overlap starts).
    val positionUs = state.positionUs
    val tail = schedule.tailAt(positionUs) ?: schedule.tail.firstOrNull { it.startUs >= positionUs } ?: schedule.tail.lastOrNull()
    Box(Modifier.fillMaxSize()) {
        // The tail's player surface is always there while the video has one (a surface that is never
        // drawn stalls its player), shown only while a tail plays.
        if (tail != null) {
            Box(Modifier.fillMaxSize().zIndex(if (tail.upper) 2f else 0f)) {
                PlacedPicture(
                    Picture(
                        tail.content,
                        tail.placement,
                        state.tailVideoSize,
                        surfaceReady = true,
                        motionAt = { t -> tail.motion?.let { MotionMath.frameAt(it, tail.clipUsAt(t), aspect) } ?: MotionFrame.STILL },
                        showsAt = { t -> t >= tail.startUs && t < tail.endUs },
                    ),
                    stills = stills,
                    resolver = resolver,
                    w = w,
                    h = h,
                    now = now,
                    surface =
                        if (schedule.tailLane != null) {
                            { modifier, onView -> TailSurface(engine, modifier, onView) }
                        } else {
                            null
                        },
                    playing = state.playing,
                )
            }
        }
        Box(Modifier.fillMaxSize().zIndex(1f)) {
            PlacedPicture(
                Picture(
                    entry.content,
                    entry.placement,
                    state.mainVideoSize,
                    // A surface still holding the last picture of an earlier video stays hidden until this one's first.
                    surfaceReady = state.mainSurfaceReady,
                    motionAt = { t -> entry.motion?.let { MotionMath.frameAt(it, entry.clipUsAt(t), aspect) } ?: MotionFrame.STILL },
                    showsAt = { true },
                ),
                stills = stills,
                resolver = resolver,
                w = w,
                h = h,
                now = now,
                surface = { modifier, onView -> MainSurface(engine, modifier, onView) },
                playing = state.playing,
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MainSurface(
    engine: LayeredPreviewEngine,
    modifier: Modifier,
    onView: (TextureView?) -> Unit,
) {
    AndroidView(
        factory = { TextureView(it).also(onView) },
        // On every update, not only when the view is made: the engine may have new players.
        update = engine::setMainSurface,
        onRelease = {
            onView(null)
            if (engine.schedule != null) engine.releaseMainSurface(it)
        },
        modifier = modifier,
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun TailSurface(
    engine: LayeredPreviewEngine,
    modifier: Modifier,
    onView: (TextureView?) -> Unit,
) {
    AndroidView(
        factory = { TextureView(it).also(onView) },
        update = engine::setTailSurface,
        onRelease = {
            onView(null)
            if (engine.schedule != null) engine.releaseTailSurface(it)
        },
        modifier = modifier,
    )
}

/**
 * One MAIN picture where its placement puts it, moved, faded, tinted and cut
 * as [Picture.motionAt] says for [now]: the same order as the export's shader
 * (the picture moves inside its window, then the window clips it, then the
 * mask cuts the canvas). Everything that changes with time is read in the
 * draw phase.
 */
@Composable
private fun PlacedPicture(
    picture: Picture,
    stills: StillLoader,
    resolver: MediaResolver?,
    w: Dp,
    h: Dp,
    now: () -> Long,
    /** The player's surface, placed by the modifier; it hands its view up, for a background that follows it. */
    surface: (@Composable (Modifier, (TextureView?) -> Unit) -> Unit)?,
    playing: Boolean = false,
) {
    val placement = picture.placement
    val rect = (placement as? Placement.Window)?.rect ?: NormRect.FULL
    val fit = (placement as? Placement.Window)?.fit
    val rotation = (placement as? Placement.Window)?.rotation ?: Rotation.R0
    // Zoomed and moved in its window (cm-place-others), as the export's PlacementGeometry does it.
    val view = (placement as? Placement.Window)?.view?.takeUnless { it.isPlain }
    val isVideo = picture.content is MainContent.Video
    val winW = w * rect.w.toFloat()
    val winH = h * rect.h.toFloat()
    // The video's own shape decides the crop or the bars; until it is known, it fills the window.
    val vs = picture.videoSize
    val videoAspect = if (vs != null && vs.height > 0) vs.width * vs.pixelWidthHeightRatio / vs.height else null
    val laid =
        if (fit == null ||
            videoAspect == null
        ) {
            unknownFit(rotation, winW, winH)
        } else {
            surfaceFit(videoAspect, rotation, winW, winH, fit)
        }
    // The video as it shows, turned, at its fit: its whole window until its shape is known.
    val shown = if (fit == null || videoAspect == null) winW to winH else shownFit(videoAspect, rotation, winW, winH, fit)
    val moved = view?.let { viewShift(it, shown.first, shown.second, winW, winH) }
    var surfaceView by remember { mutableStateOf<TextureView?>(null) }
    // What is drawn now: a video an animation hides (a Repeat waiting out, edge-on, faded out) is drawn at
    // rest and faintly instead, as a hidden one is (HIDDEN_ALPHA), so its surface keeps taking frames.
    val frameNow: (Long) -> MotionFrame = { t -> shownFrame(picture.motionAt(t), rect, isVideo) }
    Box(
        Modifier.fillMaxSize().drawWithContent {
            val mask = frameNow(now()).mask
            if (mask ==
                Mask.None
            ) {
                drawContent()
            } else {
                clipPath(maskPath(mask, size.width, size.height)) { this@drawWithContent.drawContent() }
            }
        },
    ) {
        Box(
            Modifier
                .offset(w * rect.x.toFloat(), h * rect.y.toFloat())
                .size(winW, winH)
                .clipToBounds(),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = now()
                        val f = frameNow(t)
                        scaleX = f.scale
                        scaleY = f.scale
                        translationX = (w * f.dx).toPx()
                        translationY = (h * f.dy).toPx()
                        // Hidden, the layer is still drawn, faintly (see HIDDEN_ALPHA), so its surface keeps taking frames.
                        alpha = if (picture.showsAt(t)) f.alpha else HIDDEN_ALPHA
                        // Cut to its window before it moves, as the export cuts the picture before its motion: a picture
                        // bigger than its window (zoomed, cm-place-others, or cropped to fill) never slides or shrinks its
                        // hidden part into view. A turned one is cut in its own space before it turns, below, as the
                        // export cuts it before its turn.
                        clip = !f.isTurned
                    }
                    // Turned in perspective and cut by a reveal inside the scale and move, as in the export.
                    .drawWithContent { drawTurned(frameNow(now()), cutToBox = true) { this@drawWithContent.drawContent() } },
            ) {
                if (fit == Fit.FIT_BLUR) {
                    val video = picture.content as? MainContent.Video
                    val source =
                        (picture.content as? MainContent.Still)?.source ?: video?.let { Source.VideoFrame(it.media, it.clipStartUs) }
                    // A video's background follows its own picture on the surface (cm-fit-type), once the
                    // surface holds this video; until then it is the item's first frame.
                    val live = surfaceView.takeIf { isVideo && picture.surfaceReady }
                    if (source != null) SoftBackdrop(source, rotation, stills, resolver, live, playing, now) { picture.showsAt(now()) }
                }
                surface?.invoke(
                    Modifier
                        .align(Alignment.Center)
                        .requiredSize(laid.width, laid.height)
                        .graphicsLayer {
                            // A hidden surface is still drawn, faintly: see HIDDEN_ALPHA.
                            // A fitted video is shown once its shape is known, so it is never stretched over its blur or bars.
                            val sized = fit == null || fit == Fit.FILL_CROP || videoAspect != null
                            alpha = if (isVideo && picture.surfaceReady && sized) 1f else HIDDEN_ALPHA
                            rotationZ = rotation.degrees.toFloat()
                            scaleX = laid.scale * (moved?.zoom ?: 1f)
                            scaleY = laid.scale * (moved?.zoom ?: 1f)
                            translationX = moved?.dx?.toPx() ?: 0f
                            translationY = moved?.dy?.toPx() ?: 0f
                        },
                ) { surfaceView = it }
                val still = picture.content as? MainContent.Still
                if (still != null) Still(still.source, fit ?: Fit.FILL_CROP, rotation, stills, resolver, rect, view)
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        val f = frameNow(now())
                        if (f.flash > 0f) drawRect(Color.White, alpha = f.flash)
                        if (f.tintAmount > 0f) drawRect(f.tint.toColor(), alpha = f.tintAmount)
                    },
                )
            }
        }
    }
}

/**
 * [f] as the preview draws it for a picture in [rect]: unchanged, except that a video [f] hides
 * entirely ([MotionFrame.hidesPicture]) is drawn at rest at [HIDDEN_ALPHA], since a TextureView that is
 * not drawn stops taking frames and stalls its player (cm-more-animations: a Repeat waits out for seconds).
 */
internal fun shownFrame(
    f: MotionFrame,
    rect: NormRect,
    isVideo: Boolean,
): MotionFrame = if (isVideo && f.hidesPicture(rect)) MotionFrame(alpha = HIDDEN_ALPHA, clipRect = f.clipRect) else f

/** [mask] as a path over a canvas [width] x [height] pixels. */
internal fun maskPath(
    mask: Mask,
    width: Float,
    height: Float,
): Path =
    Path().apply {
        when (mask) {
            Mask.None -> {
                addRect(Rect(0f, 0f, width, height))
            }

            is Mask.Wipe -> {
                val edge = if (mask.vertical) mask.edge * height else mask.edge * width
                val r =
                    when {
                        !mask.vertical && mask.keepAfter -> Rect(edge, 0f, width, height)
                        !mask.vertical -> Rect(0f, 0f, edge, height)
                        mask.keepAfter -> Rect(0f, edge, width, height)
                        else -> Rect(0f, 0f, width, edge)
                    }
                addRect(r)
            }

            is Mask.Circle -> {
                val radius = mask.radius * height
                val circle = Rect(Offset(mask.cx * width, mask.cy * height), radius)
                if (mask.inside) {
                    addOval(circle)
                } else {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(0f, 0f, width, height))
                    addOval(circle)
                }
            }
        }
    }

/**
 * Where a video's surface is laid out in its window: always at its upright size, [width] x [height],
 * then turned and scaled by [scale] in its graphics layer, so a Rotate changes only the layer, never
 * the surface's size (cm-rotate-video). A resized TextureView is laid out again only a frame or more
 * later, and until then the new turn was drawn at the old size: a picture too big or out of place.
 * The player draws into the surface at the video's own size, so scaling it loses no detail.
 */
internal data class SurfaceFit(
    val width: Dp,
    val height: Dp,
    val scale: Float,
)

/** [SurfaceFit] for a video of [aspect] (width over height), turned by [rotation], in a [winW] x [winH] window. */
internal fun surfaceFit(
    aspect: Float,
    rotation: Rotation,
    winW: Dp,
    winH: Dp,
    fit: Fit,
): SurfaceFit {
    val (uw, uh) = fitted(aspect, Rotation.R0, winW, winH, fit)
    val (tw, _) = fitted(aspect, rotation, winW, winH, fit)
    // A window with no width or height (a preview being laid out) has nothing to scale.
    return SurfaceFit(uw, uh, if (uw.value > 0f && tw.value.isFinite()) tw / uw else 1f)
}

/**
 * A video whose shape is not known yet fills its window: laid out at the window's size, or with its sides
 * swapped when it is turned a quarter, so once turned it still covers the window rather than showing as a band.
 */
internal fun unknownFit(
    rotation: Rotation?,
    winW: Dp,
    winH: Dp,
): SurfaceFit = if (rotation == Rotation.R90 || rotation == Rotation.R270) SurfaceFit(winH, winW, 1f) else SurfaceFit(winW, winH, 1f)

/**
 * The size of a video of [aspect] (width over height) laid out unturned so that, turned by
 * [rotation], it covers a [winW] x [winH] window ([Fit.FILL_CROP]) or fits inside it.
 */
private fun fitted(
    aspect: Float,
    rotation: Rotation,
    winW: Dp,
    winH: Dp,
    fit: Fit,
): Pair<Dp, Dp> {
    val turned = rotation == Rotation.R90 || rotation == Rotation.R270
    val shown = if (turned) 1f / aspect else aspect
    val windowAspect = winW / winH
    val byWidth = (shown >= windowAspect) == (fit != Fit.FILL_CROP)
    val (sw, sh) = if (byWidth) winW to winW / shown else winH * shown to winH
    // The view is laid out unrotated, then turned.
    return if (turned) sh to sw else sw to sh
}

@Composable
private fun Still(
    source: Source,
    fit: Fit,
    rotation: Rotation,
    stills: StillLoader,
    resolver: MediaResolver?,
    window: NormRect,
    view: PictureView? = null,
) {
    when (source) {
        is Source.Card -> {
            CardImage(source.color, source.text, source.style, window)
        }

        is Source.Photo, is Source.VideoFrame -> {
            val bitmap by produceState<Bitmap?>(null, source, resolver) { value = resolver?.let { stills.load(source, it) } }
            val b = bitmap
            if (b != null && view != null && b.width > 0 && b.height > 0) {
                ViewedStill(b, fit, rotation, view)
                return
            }
            bitmap?.let {
                // Laid out unturned at the size it has once turned (a quarter turn swaps the sides), then turned,
                // so it covers or fits the window as the export's does.
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val turned = rotation == Rotation.R90 || rotation == Rotation.R270
                    Image(
                        it.asImageBitmap(),
                        contentDescription = null,
                        contentScale = if (fit == Fit.FILL_CROP) ContentScale.Crop else ContentScale.Fit,
                        modifier =
                            Modifier
                                .requiredSize(if (turned) maxHeight else maxWidth, if (turned) maxWidth else maxHeight)
                                .graphicsLayer { rotationZ = rotation.degrees.toFloat() },
                    )
                }
            }
        }

        else -> {
            Unit
        }
    }
}

/**
 * A photo (or a video's still) zoomed and moved in its window by [view] (cm-place-others): laid out whole at its
 * fitted size, unturned, then turned, zoomed and moved, so the window around it clips it as the export's does.
 */
@Composable
private fun ViewedStill(
    bitmap: Bitmap,
    fit: Fit,
    rotation: Rotation,
    view: PictureView,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val turned = rotation == Rotation.R90 || rotation == Rotation.R270
        val (sw, sh) = shownFit(bitmap.width.toFloat() / bitmap.height, rotation, maxWidth, maxHeight, fit)
        val moved = viewShift(view, sw, sh, maxWidth, maxHeight)
        Image(
            bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier =
                Modifier
                    .requiredSize(if (turned) sh else sw, if (turned) sw else sh)
                    .graphicsLayer {
                        rotationZ = rotation.degrees.toFloat()
                        scaleX = moved.zoom
                        scaleY = moved.zoom
                        translationX = moved.dx.toPx()
                        translationY = moved.dy.toPx()
                    },
        )
    }
}

/** How far a picture shown [shownW] x [shownH] by its fit moves from the middle of its [winW] x [winH] window, and its zoom. */
internal data class ViewShift(
    val zoom: Float,
    val dx: Dp,
    val dy: Dp,
)

/** [ViewShift] for [view]: the picture zoomed about its middle, then moved so it sits as [PictureView.rectIn] puts it. */
internal fun viewShift(
    view: PictureView,
    shownW: Dp,
    shownH: Dp,
    winW: Dp,
    winH: Dp,
): ViewShift {
    val zoom = view.zoom.toFloat()
    return ViewShift(zoom, (winW - shownW * zoom) * (view.spot.x.toFloat() - 0.5f), (winH - shownH * zoom) * (view.spot.y.toFloat() - 0.5f))
}

/** The size a picture of [aspect] (width over height, unturned) shows at once turned by [rotation] and fitted by [fit] into [winW] x [winH]. */
internal fun shownFit(
    aspect: Float,
    rotation: Rotation,
    winW: Dp,
    winH: Dp,
    fit: Fit,
): Pair<Dp, Dp> {
    val turned = rotation == Rotation.R90 || rotation == Rotation.R270
    val (lw, lh) = fitted(aspect, rotation, winW, winH, fit)
    return if (turned) lh to lw else lw to lh
}

/**
 * The fit-with-blur background in the preview: the picture shrunk to a few
 * dozen pixels and stretched back over the window, which blurs it on every
 * Android version, darkened as the export darkens it. A video's background
 * follows the video (cm-fit-type), as the export's does: while [live], the
 * surface showing it, holds its picture, the background is read from that
 * surface ([LIVE_BACKDROP_MS] apart while [playing]; while stopped, for a
 * few seconds after the playhead last moved, then not until it moves again),
 * only while [shows] says the picture is drawn, and redrawn only when it
 * changes. After the item changes, or the playhead jumps while stopped, a
 * read counts only once a new picture has reached the surface (its
 * timestamp moved), so the surface's last picture of an earlier item or
 * moment is never taken for this one, and a read with no picture in it
 * (a surface no picture has reached yet reads as clear) is never taken at
 * all. Until then, and for a photo, it is the item's own picture
 * ([source]: the photo, or the video's first frame).
 */
@Composable
private fun SoftBackdrop(
    source: Source,
    rotation: Rotation,
    stills: StillLoader,
    resolver: MediaResolver?,
    live: TextureView? = null,
    playing: Boolean = false,
    now: () -> Long = { 0L },
    shows: () -> Boolean = { true },
) {
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    // The item whose own surface [shown] was last read from: its first frame no longer replaces it.
    var liveFor by remember { mutableStateOf<Source?>(null) }
    // The item the last read was for, and the surface's timestamp then, across restarts of the reading loop:
    // a different item waits for a picture newer than that one.
    val readFor = remember { arrayOfNulls<Source>(1) }
    val readStamp = remember { longArrayOf(NO_STAMP) }
    LaunchedEffect(source, resolver, rotation) {
        val first = resolver?.let { stills.load(source, it) }?.let { withContext(Dispatchers.Default) { shrunk(it, rotation) } }
        if (first != null && liveFor != source) shown = first
    }
    val isPlaying by rememberUpdatedState(playing)
    val clock by rememberUpdatedState(now)
    val drawn by rememberUpdatedState(shows)
    LaunchedEffect(live, source, rotation) {
        val view = live ?: return@LaunchedEffect
        var into: Bitmap? = null
        var at = clock()
        // The surface's picture to wait past (its timestamp at the last read), or null when what it holds is this item's.
        var stale: Long? = readStamp[0].takeIf { readFor[0] != null && readFor[0] != source }
        var settling = SETTLE_READS
        while (true) {
            val t = clock()
            if (t != at) {
                // Stopped, a jump of the playhead (a seek) leaves the old moment's picture there until the new one arrives.
                if (!isPlaying) stale = readStamp[0]
                at = t
                settling = SETTLE_READS
            }
            if (!isPlaying && settling <= 0) {
                // Settled: nothing to read until the playhead moves or it plays.
                snapshotFlow { clock() to isPlaying }.first { (time, play) -> time != at || play }
                continue
            }
            if (drawn()) {
                backdropOf(view, into)?.let { read ->
                    into = read
                    // Read after the capture, which brings the surface's newest picture in first.
                    val stamp = view.surfaceTexture?.timestamp ?: NO_STAMP
                    if (stale != null && stamp != stale) stale = null
                    // A surface no picture has reached yet reads as clear: taken, it showed as a flat grey box (the
                    // tint over nothing) in place of the blur, until a later read. Its timestamp is still 0 on Android
                    // 16, but an empty read on Android 10 can carry one, so the read itself is looked at too.
                    if (stale == null && stamp != EMPTY_STAMP && read.hasPicture()) {
                        val picture = withContext(Dispatchers.Default) { shrunk(read, rotation).takeUnless { shown?.sameAs(it) == true } }
                        if (picture != null) shown = picture
                        liveFor = source
                        readFor[0] = source
                        readStamp[0] = stamp
                    }
                }
            }
            if (!isPlaying) settling--
            delay(if (isPlaying) LIVE_BACKDROP_MS else STOPPED_BACKDROP_MS)
        }
    }
    shown?.let {
        Image(
            it.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.High,
            colorFilter = ColorFilter.tint(Color(0xFFCCCCCC), BlendMode.Multiply),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * [b] turned as the item is (so a rotated picture covers the window as the export's does), then
 * halved step by step to [BACKDROP_PX] wide: each step averages pixels, where one big step would skip most.
 */
private fun shrunk(
    b: Bitmap,
    rotation: Rotation,
): Bitmap {
    var out = if (rotation == Rotation.R0) b else b.rotated(rotation.degrees)
    while (out.width > BACKDROP_PX * 2) out = out.scale(out.width / 2, (out.height / 2).coerceAtLeast(1))
    val small = out.scale(BACKDROP_PX, (BACKDROP_PX * out.height / out.width.coerceAtLeast(1)).coerceAtLeast(1))
    // Never [b] itself: a live read reuses [b] for the next read while this one is drawn.
    return if (small === b) b.copy(Bitmap.Config.ARGB_8888, false) else small
}

/**
 * The picture on [view] now, read into [into] when it is the right size (so each read reuses it),
 * at four times the background's width, so the halving steps in [shrunk] still average it; null
 * while the view has none. On the main thread, as a TextureView must be read.
 */
private fun backdropOf(
    view: TextureView,
    into: Bitmap?,
): Bitmap? {
    if (!view.isAvailable || view.width <= 0 || view.height <= 0) return null
    val w = BACKDROP_PX * CAPTURE_STEPS
    val h = (w.toLong() * view.height / view.width).toInt().coerceAtLeast(1)
    // Cleared first: a copy that fails leaves the bitmap as it was, which would pass for the picture read before.
    val target = (into?.takeIf { it.width == w && it.height == h } ?: createBitmap(w, h)).apply { eraseColor(0) }
    return view.getBitmap(target)
}

/**
 * Whether this read holds a picture: a read of a surface with no picture yet (or a copy that failed) is clear
 * all over, and a video's picture is opaque. A few points across it are looked at, so a read costs no copy of
 * its pixels.
 */
private fun Bitmap.hasPicture(): Boolean =
    (1..PICTURE_PROBES).any { i ->
        (1..PICTURE_PROBES).any { j ->
            getPixel(width * i / (PICTURE_PROBES + 1), height * j / (PICTURE_PROBES + 1)) ushr 24 != 0
        }
    }

private fun Bitmap.rotated(degrees: Int): Bitmap =
    Bitmap.createBitmap(this, 0, 0, width, height, android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }, true)

/**
 * A row drawn by a follower player: a frame (keyed, over the whole canvas) or
 * a picture-in-picture row, its video placed in its corner by its fit (cover-cropped,
 * or all of it over its blurred picture or black) with the export's thin white
 * border, and its photos drawn there in the gaps.
 */
@OptIn(UnstableApi::class)
@Composable
private fun OverlayLayer(
    engine: LayeredPreviewEngine,
    index: Int,
    lane: PreviewSchedule.Lane,
    state: PreviewState,
    stills: StillLoader,
    resolver: MediaResolver?,
    w: Dp,
    h: Dp,
) {
    val visible = state.overlayVisible.getOrElse(index) { false }
    val playing = lane.entries.getOrNull(lane.indexAt(state.positionUs)) as? PreviewSchedule.LaneEntry.Play
    // Between its videos the surface stays where the last one was (or the first will be): drawn, barely.
    val placement =
        playing?.placement
            ?: lane.entries
                .filterIsInstance<PreviewSchedule.LaneEntry.Play>()
                .lastOrNull { it.startUs <= state.positionUs }
                ?.placement
            ?: lane.entries.firstNotNullOfOrNull { (it as? PreviewSchedule.LaneEntry.Play)?.placement }
    if (placement != null) {
        val pip = placement as? Placement.Pip
        val size = state.overlaySizes.getOrNull(index)
        val aspect = if (size != null && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else null
        // A preset frame made for another shape sits at its own shape in its box, as a frame turned a quarter does at
        // its turned shape (cm-frame-item-controls); others cover the canvas.
        val box = placement as? Placement.Box
        val rect = pip?.rect ?: box?.rect
        val turn = pip?.rotation ?: box?.rotation
        var surfaceView by remember { mutableStateOf<TextureView?>(null) }
        // Side by side (cm-split-screen) it has no border: the two parts meet.
        PlacedBox(rect, w, h, framed = pip != null && pip.border && visible, tagged = pip != null, shape = pip?.shape) { winW, winH ->
            val laid =
                if (pip != null &&
                    aspect != null
                ) {
                    surfaceFit(aspect, pip.rotation, winW, winH, pip.fit)
                } else {
                    unknownFit(turn, winW, winH)
                }
            // A fitted picture-in-picture video (cm-fit-type): black, or its own blurred picture, around it in its box.
            if (pip != null && visible && playing != null) {
                FitSurround(
                    pip.fit,
                    Source.VideoFrame(playing.media, playing.clipStartUs),
                    pip.rotation,
                    stills,
                    resolver,
                    surfaceView,
                    state.playing,
                    now = { state.positionUs },
                )
            }
            AndroidView(
                // Not opaque: the keyed window shows the rows below through it.
                factory = { context -> TextureView(context).apply { isOpaque = false }.also { surfaceView = it } },
                update = {
                    engine.setOverlaySurface(index, it)
                },
                onRelease = { view ->
                    surfaceView = null
                    if (engine.schedule != null) engine.releaseOverlaySurface(index, view)
                },
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .requiredSize(laid.width, laid.height)
                        .graphicsLayer {
                            val sized = pip == null || pip.fit == Fit.FILL_CROP || aspect != null
                            alpha = if (visible && sized) 1f else HIDDEN_ALPHA
                            rotationZ = (turn ?: Rotation.R0).degrees.toFloat()
                            scaleX = laid.scale
                            scaleY = laid.scale
                        },
            )
        }
    }
    val still = lane.stillAt(state.positionUs)
    if (still != null && !visible) {
        val pip = still.placement as? Placement.Pip
        PlacedBox(pip?.rect, w, h, framed = pip != null && pip.border, tagged = pip != null, shape = pip?.shape) { _, _ ->
            val fit = pip?.fit ?: Fit.FILL_CROP
            val rotation = pip?.rotation ?: Rotation.R0
            FitSurround(fit, still.source, rotation, stills, resolver)
            Still(still.source, fit, rotation, stills, resolver, pip?.rect ?: NormRect.FULL)
        }
    }
}

/**
 * What a picture-in-picture item fitted by [fit] has around it in its box, as the export draws
 * it: its own blurred picture (following [live] for a video), black, or nothing for Fill.
 */
@Composable
private fun FitSurround(
    fit: Fit,
    source: Source,
    rotation: Rotation,
    stills: StillLoader,
    resolver: MediaResolver?,
    live: TextureView? = null,
    playing: Boolean = false,
    now: () -> Long = { 0L },
) {
    when (fit) {
        Fit.FIT_BLUR -> SoftBackdrop(source, rotation, stills, resolver, live, playing, now)
        Fit.FIT_BARS -> Box(Modifier.fillMaxSize().background(Color.Black))
        Fit.FILL_CROP -> Unit
    }
}

/**
 * A box at [rect] (a picture-in-picture rectangle, with its white border just
 * outside it when [framed], as the export draws it, or a preset frame's
 * own-shape box), or over the whole canvas. A picture in picture cut to a
 * circle or a cloud ([shape], cm-pip-shapes) is clipped to the same outline
 * the export masks with, and its border follows that outline.
 */
@Composable
private fun PlacedBox(
    rect: NormRect?,
    w: Dp,
    h: Dp,
    framed: Boolean,
    tagged: Boolean,
    shape: PipShape? = null,
    content: @Composable androidx.compose.foundation.layout.BoxScope.(Dp, Dp) -> Unit,
) {
    if (rect == null) {
        Box(Modifier.fillMaxSize()) { content(w, h) }
        return
    }
    val winW = w * rect.w.toFloat()
    val winH = h * rect.h.toFloat()
    // The export's thin white border, just outside the box or the shape (cm-pip-touch: a box dragged against an
    // edge keeps all of its picture), scaled from the export canvas's 1080-pixel short side.
    // Never under a pixel, as the export's is never under one: a small phone's preview would otherwise draw a hairline.
    val density = LocalDensity.current
    val line = maxOf((minOf(w, h).value * PIP_BORDER_LINES / CANVAS_LINES).dp, with(density) { 1.toDp() })
    val outline =
        remember(shape, winW, winH, density) {
            val boxW = with(density) { winW.toPx() }
            val boxH = with(density) { winH.toPx() }
            if (shape == null || boxW <= 0f || boxH <= 0f) null else PipOutline.of(shape, boxW.toDouble(), boxH.toDouble())
        }
    Box(
        Modifier
            .offset(w * rect.x.toFloat(), h * rect.y.toFloat())
            .size(winW, winH)
            .then(
                // Behind the picture, in its own box, so it lines up with the picture to the pixel whatever the
                // rounding of the box's place: a ring just outside the edge, reaching half a pixel under it so the
                // picture's soft edge lies on white. Inside that, nothing is white: a see-through photo, or one still
                // loading, shows what is behind it, as in the export. Made once per outline and border, so a drag
                // reuses it. It is drawn before the clip below, so it is not cut by the box.
                if (framed && outline != null) {
                    Modifier.drawWithCache {
                        val ring = PipShapeMask.Ring(PipShapeMask.path(outline), line.toPx(), android.graphics.Color.WHITE)
                        onDrawBehind { ring.draw(drawContext.canvas.nativeCanvas) }
                    }
                } else {
                    Modifier
                },
            ).then(
                if (outline == null) {
                    Modifier.clipToBounds()
                } else {
                    val path = PipShapeMask.path(outline).asComposePath()
                    Modifier.clipToBounds().drawWithContent { clipPath(path) { this@drawWithContent.drawContent() } }
                },
            ).then(if (tagged) Modifier.testTag(PREVIEW_PIP_TAG) else Modifier),
    ) {
        content(winW, winH)
    }
    if (framed && outline == null) {
        Box(
            Modifier
                .offset(w * rect.x.toFloat() - line, h * rect.y.toFloat() - line)
                .size(winW + line * 2, winH + line * 2)
                .border(BorderStroke(line, Color.White)),
        )
    }
}

@Composable
private fun CaptionLayer(
    schedule: PreviewSchedule,
    layer: LayerRef.Captions,
    positionUs: Long,
    now: () -> Long,
    w: Dp,
    h: Dp,
    aspect: Double,
) {
    for (c in schedule.captionsAt(positionUs).filter { it.trackId == layer.trackId }) {
        Box(
            Modifier
                .offset(w * c.rect.x.toFloat(), h * c.rect.y.toFloat())
                .size(w * c.rect.w.toFloat(), h * c.rect.h.toFloat())
                .graphicsLayer {
                    val f = c.motion?.let { MotionMath.frameAt(it, c.clipUsAt(now()), aspect) } ?: MotionFrame.STILL
                    scaleX = f.scale
                    scaleY = f.scale
                    translationX = (w * f.dx).toPx()
                    translationY = (h * f.dy).toPx()
                    alpha = f.alpha
                    // Its own layer while it flashes, so the flash whitens only the caption's letters and band.
                    compositingStrategy = if (f.flash > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }.drawWithContent {
                    val f = c.motion?.let { MotionMath.frameAt(it, c.clipUsAt(now()), aspect) } ?: MotionFrame.STILL
                    drawTurned(f) {
                        this@drawWithContent.drawContent()
                        if (f.flash > 0f) drawRect(Color.White, alpha = f.flash, blendMode = BlendMode.SrcAtop)
                    }
                }.testTag(PREVIEW_CAPTION_TAG),
        ) {
            // The export's own image of the caption (see CaptionImages), drawn for its box.
            CaptionImage(c.caption.text, c.caption.style.copy(box = c.rect))
        }
    }
}

private fun ArgbColor.toColor(): Color = Color(argb.toInt())

private const val CANVAS_LINES = 1080f
private const val CANVAS_ASPECT = 16.0 / 9.0

/** The picture-in-picture border's width on the export's 1080-line canvas. */
private const val PIP_BORDER_LINES = 4f

/** The width the preview's blurred background is shrunk to before it is stretched back. */
private const val BACKDROP_PX = 24

/** A live background is read at this many times [BACKDROP_PX] wide, then halved down to it. */
private const val CAPTURE_STEPS = 4

/** How often a video's background is read from its surface while it plays (about 15 times a second), and while stopped. */
private const val LIVE_BACKDROP_MS = 66L
private const val STOPPED_BACKDROP_MS = 125L

/** Stopped, how many reads follow the playhead moving (3 s): a stopped seek's frame can take that long to arrive. */
private const val SETTLE_READS = 24

/** A surface timestamp no picture has. */
private const val NO_STAMP = Long.MIN_VALUE

/** The timestamp of a surface that no picture has reached yet (SurfaceTexture.getTimestamp before the first). */
private const val EMPTY_STAMP = 0L

/** Points across and down a read that [hasPicture] looks at. */
private const val PICTURE_PROBES = 3

/**
 * A hidden player surface is drawn almost transparent rather than not at all: a TextureView
 * takes in new pictures only when it is drawn, and one that is never drawn fills up and stalls
 * the player feeding it (the keyed frame then never shows again).
 */
internal const val HIDDEN_ALPHA = 0.004f
