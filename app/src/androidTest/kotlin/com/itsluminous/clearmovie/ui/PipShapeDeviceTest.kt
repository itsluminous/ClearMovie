package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipOutline
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.PIP_TOUCH_TAG
import com.itsluminous.clearmovie.ui.editor.PipShapeChoice
import com.itsluminous.clearmovie.ui.editor.PipTouch
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.pipShapeTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowHeaderTag
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Picture-in-picture shapes in the real app (cm-pip-shapes), on the preset's frame: four pictures in
 * picture one after another, each given its shape from its Shape panel (landscape, portrait, circle,
 * cloud; two photos and two videos), then the video saved. On the preview's screen and in the saved
 * video, every pixel of each box is checked against the shape's outline (the picture inside it, none
 * outside), its white border is checked along the edge, and its rings are checked round (not
 * stretched) and centred. The picture is photo_rings.png (and rings.mp4, the same picture as a video):
 * coloured rings with no white or grey, so the picture, its white border and the grey video behind
 * tell apart. The circle's photo has a see-through middle (photo_rings_clear.png), which must show the
 * video behind it in both, never white, and the cloud's video is turned a quarter and fitted over its own
 * blurred copy. Screens, frames and the video are kept in render-tests/ for the record.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PipShapeDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private lateinit var preset: Preset

    /** The four items, in time order, and the shape each is given. */
    private val items =
        listOf(
            Item(ClipId("pip-shape-landscape"), PipShapeChoice.LANDSCAPE, video = false, Corner.TOP_LEFT, null),
            Item(ClipId("pip-shape-portrait"), PipShapeChoice.PORTRAIT, video = true, Corner.TOP_RIGHT, null),
            // A photo with a see-through middle: what is behind shows there, never the border's white.
            Item(ClipId("pip-shape-circle"), PipShapeChoice.CIRCLE, video = false, Corner.BOTTOM_RIGHT, Spot(0.3, 0.6), clear = true),
            // Turned a quarter and fitted over its own blurred copy: the blur fills the cloud too.
            Item(
                ClipId("pip-shape-cloud"),
                PipShapeChoice.CLOUD,
                video = true,
                Corner.TOP_RIGHT,
                Spot(0.6, 0.35),
                fit = Fit.FIT_BLUR,
                rotation = Rotation.R90,
            ),
        )

    private data class Item(
        val id: ClipId,
        val choice: PipShapeChoice,
        val video: Boolean,
        val corner: Corner,
        val spot: Spot?,
        val clear: Boolean = false,
        val fit: Fit = Fit.FILL_CROP,
        val rotation: Rotation = Rotation.R0,
    )

    private fun startMs(i: Int) = FIRST_MS + i * ITEM_MS

    private fun midMs(i: Int) = startMs(i) + ITEM_MS / 2

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
        project =
            runBlocking {
                preset = requireNotNull(h.app.presetStore.effectivePreset(h.presetId))
                var p =
                    ProjectFactory
                        .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(h.presetId))
                        .addToMain(List(MAIN_VIDEOS) { h.video("fixtures/clip_light.mp4") })
                for ((i, item) in items.withIndex()) {
                    val pip = PipPlacement(item.corner, SCALE, item.spot)
                    val clip =
                        if (item.video) {
                            h.video("fixtures/rings.mp4").copy(id = item.id, pip = pip, fit = item.fit, rotation = item.rotation)
                        } else {
                            val asset = if (item.clear) "fixtures/photo_rings_clear.png" else "fixtures/photo_rings.png"
                            h.photo(ITEM_MS, asset).copy(id = item.id, pip = pip, fit = item.fit, rotation = item.rotation)
                        }
                    p = p.addTimedClip(clip.withStartMs(startMs(i)))
                }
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

    private fun placement(id: ClipId): PipPlacement? = (open().clip(id) as? MediaClip)?.pip

    @Test
    fun eachShapeIsChosenFromItsPanelAndThePreviewAndTheSavedVideoCutTheSameEdge() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            // On a small phone (CI's) only the first items are on the timeline until the whole video is fitted to it.
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(items.first().id)) && exists(PIP_TOUCH_TAG) } }

            // The whole video on the timeline, so every item can be tapped.
            tapBar(EditAction.FIT_ALL)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { items.all { exists(clipTag(it.id)) } } }
            // Each item's shape from its own Shape panel (the first keeps the landscape it has).
            val pipRow = checkNotNull(open().trackOf(items.first().id)).id.value
            for (item in items.drop(1)) {
                // Nothing selected first: a selected item's "+" after it lies over the next item.
                read { node(rowHeaderTag(pipRow)).performClick() }
                settle()
                read { node(clipTag(item.id)).performClick() }
                settle()
                tapBar(EditAction.SHAPE)
                if (item == items[2]) shot("pip-shape-0-panel")
                // The panel scrolls when its choices do not all fit.
                read {
                    runCatching { compose.onNodeWithTag(pipShapeTag(item.choice)).performScrollTo() }
                    compose.onNodeWithTag(pipShapeTag(item.choice)).performClick()
                }
                compose.waitUntil(TIMEOUT_MS) { placement(item.id)?.let { PipShapeChoice.of(it) } == item.choice }
                read {
                    runCatching { compose.onNodeWithTag(PANEL_DONE_TAG).performScrollTo() }
                    compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
                }
                settle()
            }

            // Each item on the preview, with nothing selected, so no outline is drawn over it.
            val screens = mutableListOf<Bitmap>()
            val (left, top) = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().boundsInWindow.let { it.left to it.top } }
            val (pw, ph) = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().size.let { it.width to it.height } }
            for ((i, item) in items.withIndex()) {
                read { node(rowHeaderTag(pipRow)).performClick() }
                settle()
                read { node(clipTag(item.id)).performClick() }
                settle()
                read { node(rowHeaderTag(pipRow)).performClick() }
                settle()
                Thread.sleep(SETTLE_MS)
                screens += shot("pip-shape-${i + 1}-${item.choice.name.lowercase()}")
            }

            // The saved video.
            val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.GOOD, "pip-shapes") {} }
            val done = (outcome as ExportOutcome.Done).done
            h.exported(done.uri)
            val kept = h.keep(done.uri, "pip-shapes-export.mp4")
            RenderHarness.report("PIPSHAPE export ${done.width}x${done.height}, preview on screen at ($left, $top) size ${pw}x$ph px")

            for ((i, item) in items.withIndex()) {
                val pip = checkNotNull(placement(item.id))
                val t = PipTouch.targetsAt(open(), preset, midMs(i)).single { it.clipId == item.id }
                val frame = RenderHarness.frameAt(kept, midMs(i) * 1000)
                RenderHarness.savePng(frame, "pip-shape-export-${i + 1}-${item.choice.name.lowercase()}-t${midMs(i)}ms")
                // The see-through middle: the photo's 40 px of 360 when it fills the box by height (it is wider).
                val clearShare = if (item.clear) CLEAR_RADIUS / PHOTO_HEIGHT else 0.0
                val exported = check(frame, t.rect, pip.shape, 0f, 0f, frame.width.toFloat(), frame.height.toFloat(), clearShare)
                val shown = check(screens[i], t.rect, pip.shape, left, top, pw.toFloat(), ph.toFloat(), clearShare)
                RenderHarness.report("PIPSHAPE ${item.choice} $pip rect=${t.rect} export: $exported")
                RenderHarness.report("PIPSHAPE ${item.choice} preview: $shown")
                for ((where, m) in listOf("export" to exported, "preview" to shown)) {
                    assertWithMessage("$where ${item.choice}: pixels on the right side of the edge").that(m.agree).isAtLeast(MIN_AGREE)
                    assertWithMessage("$where ${item.choice}: white border along the edge").that(m.borderFound).isAtLeast(MIN_BORDER)
                    assertWithMessage("$where ${item.choice}: white border where the shape meets its box").that(m.borderSides).isEqualTo(4)
                    assertWithMessage("$where ${item.choice}: rings round, not stretched").that(abs(m.ringX - m.ringY)).isAtMost(
                        max(
                            2.0,
                            m.ringX * 0.05,
                        ),
                    )
                    assertWithMessage("$where ${item.choice}: picture centred").that(m.centreOff).isAtMost(3.0)
                    if (item.clear) {
                        // Behind the see-through middle is the grey video: neither white nor picture.
                        assertWithMessage("$where ${item.choice}: see-through middle shows what is behind")
                            .that(m.middleLuma)
                            .isIn(
                                com.google.common.collect.Range
                                    .closed(GREY_LUMA, WHITE_LUMA - 10),
                            )
                        assertWithMessage("$where ${item.choice}: see-through middle has no picture").that(m.middlePicture).isFalse()
                    }
                }
                // The preview and the export show the same edge: the same share of the box is picture.
                assertWithMessage("${item.choice}: preview and export fill alike").that(abs(exported.filled - shown.filled)).isAtMost(0.02)
                // And the picture at the same scale: its rings as wide for the box's height in both.
                assertWithMessage("${item.choice}: a ring found in the export").that(exported.ringX).isAtLeast(MIN_RING_PX)
                assertWithMessage("${item.choice}: a ring found in the preview").that(shown.ringX).isAtLeast(MIN_RING_PX)
                val exportedRing = exported.ringX / (t.rect.h * exported.pxPerUnit)
                val shownRing = shown.ringX / (t.rect.h * shown.pxPerUnit)
                assertWithMessage("${item.choice}: preview and export at the same scale")
                    .that(abs(exportedRing - shownRing))
                    // A ring is measured in whole pixels: a pixel and a half of the smaller image is allowed on top.
                    .isAtMost(
                        RING_SCALE_TOLERANCE * (exportedRing + shownRing) / 2 +
                            RING_PIXELS / (t.rect.h * minOf(exported.pxPerUnit, shown.pxPerUnit)),
                    )
                // The sharp picture's width: the whole box filled, or (the cloud, turned upright and fitted) a 9:16
                // picture by the box's height in its middle, with the blurred copy either side.
                val want = if (item.fit == Fit.FILL_CROP) 1.0 else (9.0 / 16) / pip.boxAspect
                for ((where, m) in listOf("export" to exported, "preview" to shown)) {
                    assertWithMessage(
                        "$where ${item.choice}: sharp picture's width",
                    ).that(m.sharpWidth).isWithin(SHARP_TOLERANCE * want).of(want)
                    // Beside a fitted picture, its blurred copy fills the shape: picture, though not sharp.
                    if (item.fit ==
                        Fit.FIT_BLUR
                    ) {
                        assertWithMessage("$where ${item.choice}: blurred copy beside it").that(m.blurBeside).isTrue()
                    }
                }
            }
        }
    }

    /** How a screen or frame matches the model's shape in [rect]. */
    private data class Match(
        /** Of the pixels away from the edge, the share whose class (picture, or not) is the model's. */
        val agree: Double,
        /** Of the edge points looked at, the share with a white border just outside them. */
        val borderFound: Double,
        /** Of the shape's leftmost, rightmost, top and bottom points, how many have the border straight out from them. */
        val borderSides: Int,
        /** The box's share that is picture. */
        val filled: Double,
        /** The first ring's radius across and down, in pixels: equal when the picture is not stretched. */
        val ringX: Double,
        val ringY: Double,
        /** How far the rings' middle is from the box's middle, in pixels. */
        val centreOff: Double,
        /** Pixels of this image per canvas unit of height. */
        val pxPerUnit: Double,
        /** The box's middle: its brightness, and whether it reads as picture. */
        val middleLuma: Double,
        val middlePicture: Boolean,
        /** The sharp picture's width along the middle row, as a share of the box's. */
        val sharpWidth: Double,
        /** Whether, between the sharp picture and the box's left side, there is picture (a blurred copy). */
        val blurBeside: Boolean,
    ) {
        override fun toString() =
            "agree=%.4f border=%.3f sides=%d filled=%.4f ring=%.1fx%.1f centreOff=%.1f middle=%.0f%s sharp=%.3f".format(
                agree,
                borderFound,
                borderSides,
                filled,
                ringX,
                ringY,
                centreOff,
                middleLuma,
                if (middlePicture) " (picture)" else "",
                sharpWidth,
            )
    }

    /** The canvas, [w] x [hgt] pixels at ([ox], [oy]) of [image], checked at [rect] cut to [shape]. */
    private fun check(
        image: Bitmap,
        rect: NormRect,
        shape: PipShape,
        ox: Float,
        oy: Float,
        w: Float,
        hgt: Float,
        /** A see-through disc in the middle, as a share of the box's height (left out of the picture check). */
        clearShare: Double = 0.0,
    ): Match {
        val bx = ox + rect.x * w
        val by = oy + rect.y * hgt
        val bw = rect.w * w
        val bh = rect.h * hgt
        val outline = PipOutline.of(shape, bw, bh)
        val edge = outline?.points(0.5) ?: listOf(0.0 to 0.0, bw to 0.0, bw to bh, 0.0 to bh, 0.0 to 0.0)

        fun inside(
            x: Double,
            y: Double,
        ) = if (outline != null) outline.contains(x, y) else x in 0.0..bw && y in 0.0..bh

        fun distance(
            x: Double,
            y: Double,
        ): Double {
            var d = Double.MAX_VALUE
            for (k in 0 until edge.size - 1) d = min(d, segment(x, y, edge[k], edge[k + 1]))
            if (outline != null) d = min(d, segment(x, y, edge.last(), edge.first()))
            return d
        }
        val border = max(1.0, BORDER_LINES * min(w, hgt) / CANVAS_LINES)
        var agree = 0
        var looked = 0
        var picture = 0
        var cells = 0
        val step = max(1, (min(bw, bh) / GRID).toInt())
        var y = 0.0
        while (y < bh) {
            var x = 0.0
            while (x < bw) {
                val px = (bx + x).toInt()
                val py = (by + y).toInt()
                if (px in 0 until image.width && py in 0 until image.height) {
                    val isPicture = isPicture(image.getPixel(px, py))
                    val want = inside(x + 0.5, y + 0.5)
                    cells++
                    if (isPicture) picture++
                    val clearEdge = hypot(x + 0.5 - bw / 2, y + 0.5 - bh / 2) - clearShare * bh
                    if (distance(x + 0.5, y + 0.5) > EDGE_PX + border && (clearShare == 0.0 || abs(clearEdge) > EDGE_PX)) {
                        looked++
                        if (isPicture == (want && (clearShare == 0.0 || clearEdge > 0))) agree++
                    }
                }
                x += step
            }
            y += step
        }
        // The border: at edge points, the brightest pixel just outside along the outward normal is white.
        var found = 0
        var tried = 0
        val every = max(1, edge.size / BORDER_POINTS)
        for (k in 0 until edge.size - 1 step every) {
            val (x0, y0) = edge[k]
            val (x1, y1) = edge[k + 1]
            val len = hypot(x1 - x0, y1 - y0)
            if (len < 1e-6) continue
            // A normal; its outward side is the one outside the shape.
            var nx = -(y1 - y0) / len
            var ny = (x1 - x0) / len
            val mx = (x0 + x1) / 2
            val my = (y0 + y1) / 2
            if (inside(mx + nx * 2, my + ny * 2)) {
                nx = -nx
                ny = -ny
            }
            var brightest = 0.0
            // Out from the edge to just past the border, in quarter pixels, each at the nearest pixel: a border of a
            // pixel or so (a small preview's) is then never stepped over.
            var s = 0.0
            while (s <= border + 2.0) {
                val px = kotlin.math.floor(bx + mx + nx * s).toInt()
                val py = kotlin.math.floor(by + my + ny * s).toInt()
                if (px in 0 until image.width && py in 0 until image.height) brightest = max(brightest, luma(image.getPixel(px, py)))
                s += 0.25
            }
            tried++
            // White, or, for a border thinner than two pixels on a curve (a small preview's), a line clearly brighter
            // than both the picture just inside it and what is just outside it, its white shared with its neighbours.
            val inside = luma(pixel(image, bx + mx - nx * 3, by + my - ny * 3))
            val outside = luma(pixel(image, bx + mx + nx * (border + 3), by + my + ny * (border + 3)))
            if (bordered(brightest, inside, outside, border)) found++
        }
        // Where the shape meets its box (its leftmost, rightmost, top and bottom), so a ring cut by the box's own
        // bounds is caught: straight out from each, the border is there.
        val extremes =
            listOf(
                edge.minBy { it.first } to (-1.0 to 0.0),
                edge.maxBy { it.first } to (1.0 to 0.0),
                edge.minBy { it.second } to (0.0 to -1.0),
                edge.maxBy { it.second } to (0.0 to 1.0),
            )
        val sides =
            extremes.count { (p, n) ->
                val (ex, ey) = p
                val (ux, uy) = n
                var brightest = 0.0
                var s = 0.0
                while (s <= border + 2.0) {
                    brightest = max(brightest, luma(pixel(image, bx + ex + ux * s, by + ey + uy * s)))
                    s += 0.25
                }
                bordered(
                    brightest,
                    luma(pixel(image, bx + ex - ux * 3, by + ey - uy * 3)),
                    luma(pixel(image, bx + ex + ux * (border + 3), by + ey + uy * (border + 3))),
                    border,
                )
            }
        val (rx, ry, off) = rings(image, bx + bw / 2, by + bh / 2)
        // The middle, as a 5 x 5 patch's mean.
        val patch = (-2..2).flatMap { dy -> (-2..2).map { dx -> pixel(image, bx + bw / 2 + dx, by + bh / 2 + dy) } }
        val middle =
            Color.rgb(
                patch
                    .map {
                        Color.red(it)
                    }.average()
                    .toInt(),
                patch.map { Color.green(it) }.average().toInt(),
                patch.map { Color.blue(it) }.average().toInt(),
            )
        // Along the middle row, from the first to the last pixel of a ring's own colour: the sharp picture's width,
        // as a share of the box's (a blurred copy around it is dimmed and mixed, so it is not counted).
        var first = -1
        var last = -1
        for (x in 0 until bw.toInt()) {
            val c = pixel(image, bx + x, by + bh / 2)
            if (RINGS.any { colourDistance(c, it) < SHARP_DISTANCE }) {
                if (first < 0) first = x
                last = x
            }
        }
        val sharp = if (first < 0) 0.0 else (last - first + 1) / bw
        // Halfway between the sharp picture's left end and the box's: picture there (a blurred copy), not grey.
        val besideX = if (first < 0) 0 else first / 2
        val blurBeside = isPicture(pixel(image, bx + besideX, by + bh / 2))
        return Match(
            agree.toDouble() / max(1, looked),
            found.toDouble() / max(1, tried),
            sides,
            picture.toDouble() / max(1, cells),
            rx,
            ry,
            off,
            hgt.toDouble(),
            luma(middle),
            isPicture(middle),
            sharp,
            blurBeside,
        )
    }

    /**
     * Whether the brightest pixel just outside an edge is its white border: white, or, for a border under two pixels
     * wide (a small preview's, shared between neighbouring pixels on a curve), a good part of the way from the
     * brighter of the two sides to white.
     */
    private fun bordered(
        brightest: Double,
        inside: Double,
        outside: Double,
        border: Double,
    ): Boolean {
        val side = max(inside, outside)
        return brightest >= WHITE_LUMA || (border < 2 && brightest >= side + THIN_BORDER_SHARE * (255 - side))
    }

    /** The pixel at ([x], [y]) of [image], held inside it. */
    private fun pixel(
        image: Bitmap,
        x: Double,
        y: Double,
    ): Int = image.getPixel(x.toInt().coerceIn(0, image.width - 1), y.toInt().coerceIn(0, image.height - 1))

    /**
     * The first ring's edge across and down from ([cx], [cy]) (where the middle colour ends each way), as
     * radii, and how far the middle of those edges is from ([cx], [cy]).
     */
    private fun rings(
        image: Bitmap,
        cx: Double,
        cy: Double,
    ): Triple<Double, Double, Double> {
        val middle = image.getPixel(cx.toInt(), cy.toInt())

        fun reach(
            dx: Int,
            dy: Int,
        ): Double {
            var s = 1
            while (s < 400) {
                val px = cx.toInt() + dx * s
                val py = cy.toInt() + dy * s
                if (px !in 0 until image.width || py !in 0 until image.height) break
                if (colourDistance(image.getPixel(px, py), middle) > RING_STEP) return s.toDouble()
                s++
            }
            return s.toDouble()
        }
        val l = reach(-1, 0)
        val r = reach(1, 0)
        val u = reach(0, -1)
        val d = reach(0, 1)
        val off = hypot((r - l) / 2, (d - u) / 2)
        return Triple((l + r) / 2, (u + d) / 2, off)
    }

    private fun segment(
        x: Double,
        y: Double,
        a: Pair<Double, Double>,
        b: Pair<Double, Double>,
    ): Double {
        val (ax, ay) = a
        val (bx, by) = b
        val dx = bx - ax
        val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0.0, 1.0)
        return hypot(x - (ax + t * dx), y - (ay + t * dy))
    }

    /**
     * The rings are strong colours, darker than the grey video behind where two rings blend; the border is
     * white and the video behind is a light grey, both with no colour.
     */
    private fun isPicture(c: Int): Boolean {
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        return max(r, max(g, b)) - min(r, min(g, b)) > SATURATED || luma(c) < GREY_LUMA
    }

    private fun luma(c: Int): Double = 0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)

    private fun colourDistance(
        a: Int,
        b: Int,
    ): Double {
        val dr = (Color.red(a) - Color.red(b)).toDouble()
        val dg = (Color.green(a) - Color.green(b)).toDouble()
        val db = (Color.blue(a) - Color.blue(b)).toDouble()
        return sqrt(dr * dr + dg * dg + db * db)
    }

    /** Taps [action] on the bar: a lazy row composes only the buttons on screen, so it is scrolled to first. */
    private fun tapBar(action: EditAction) {
        val t = barActionTag(action)
        val scroller = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG))
        read {
            val found = compose.onAllNodes(scroller).fetchSemanticsNodes().size
            if (found > 0) compose.onAllNodes(scroller).onFirst().performScrollToNode(hasTestTag(t))
        }
        compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { compose.onAllNodes(hasTestTag(t)).fetchSemanticsNodes().isNotEmpty() } }
        read { compose.onNodeWithTag(t).performClick() }
        settle()
    }

    /** A screenshot of the whole screen, kept in render-tests/ as [name].png. */
    private fun shot(name: String): Bitmap {
        val bitmap = checkNotNull(automation.takeScreenshot())
        FileOutputStream(File(RenderHarness.outDir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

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

        /** After the preset's 2 s intro, one item every 3 s. */
        const val FIRST_MS = 2_500L
        const val ITEM_MS = 3_000L
        const val MAIN_VIDEOS = 5
        const val SCALE = 0.4

        /** The export's border on its 1080-line canvas, as the preview scales it. */
        const val BORDER_LINES = 4.0
        const val CANVAS_LINES = 1080.0

        /** Pixels this close to the edge (beyond the border) are soft in both and left out. */
        const val EDGE_PX = 2.5

        /** About this many grid steps across the box's short side. */
        const val GRID = 120.0
        const val BORDER_POINTS = 60
        const val SATURATED = 90
        const val WHITE_LUMA = 215.0

        /** How far from the brighter side towards white a border under two pixels wide must reach. */
        const val THIN_BORDER_SHARE = 0.35

        /** The grey video behind is about 195; a blend of two rings is darker than this. */
        const val GREY_LUMA = 170.0

        /** A colour this far from the middle's is the next ring. */
        const val RING_STEP = 90.0
        const val MIN_AGREE = 0.995

        /** The rings' own colours (photo_rings.png, rings.mp4), and how near a pixel must be to one to count as sharp. */
        val RINGS = listOf(Color.rgb(220, 30, 160), Color.rgb(20, 170, 170), Color.rgb(230, 120, 20))
        const val SHARP_DISTANCE = 40.0
        const val SHARP_TOLERANCE = 0.05

        /** A ring narrower than this was not found: CI's 320 x 180 preview draws the turned cloud's first ring at 4 px. */
        const val MIN_RING_PX = 2.0
        const val RING_SCALE_TOLERANCE = 0.08
        const val RING_PIXELS = 1.5

        /** photo_rings_clear.png: a see-through disc of this radius in the middle of the 360 px high photo. */
        const val CLEAR_RADIUS = 40.0
        const val PHOTO_HEIGHT = 360.0
        const val MIN_BORDER = 0.95
    }
}
