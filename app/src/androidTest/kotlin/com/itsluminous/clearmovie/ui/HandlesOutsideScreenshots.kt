package com.itsluminous.clearmovie.ui

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.ui.editor.EditorScreen
import com.itsluminous.clearmovie.ui.editor.EditorScreenState
import com.itsluminous.clearmovie.ui.editor.EditorUi
import com.itsluminous.clearmovie.ui.editor.PlayheadUi
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Evidence screenshots for cm-handles-outside: a selected item on a long
 * video at Fit all (a few dp wide: its handles and outline go outside it),
 * the first and the last item of a row, each kind of item (photo, video,
 * frame, music, voice, caption), and a normal item and a short one at the
 * editor's opening zoom, in light and dark, at the phone's full resolution.
 * Runs only when asked (`-e screenshots <prefix>`), so CI skips it. Pictures
 * go to the app's files/screens folder.
 */
@RunWith(AndroidJUnit4::class)
class HandlesOutsideScreenshots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var screen: (@Composable () -> Unit) by mutableStateOf({})

    /** A picture for a thumbnail: a vertical gradient from [top] to [bottom]. */
    private fun picture(
        top: Int,
        bottom: Int,
    ): Bitmap =
        Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply {
            val canvas = android.graphics.Canvas(this)
            val paint = android.graphics.Paint().apply { shader = LinearGradient(0f, 0f, 0f, 90f, top, bottom, Shader.TileMode.CLAMP) }
            canvas.drawRect(0f, 0f, 160f, 90f, paint)
        }

    // Neighbours in turn dark, bright and red, so each tiny item can be told from the next.
    private val pictures by lazy {
        listOf(
            picture(0xFF1C2630.toInt(), 0xFF4E5C6A.toInt()),
            picture(0xFFFFFFFF.toInt(), 0xFFCFE3F5.toInt()),
            picture(0xFFB3261E.toInt(), 0xFFE46962.toInt()),
        )
    }

    private data class Shot(
        val name: String,
        val selected: ClipId,
        val zoom: ZoomState,
        val mode: ThemeMode,
        val longer: Boolean = false,
    )

    @Test
    fun handlesOnTinyAndNormalItems() {
        val prefix = InstrumentationRegistry.getArguments().getString("screenshots")
        assumeTrue("screenshots run only when asked", prefix != null)
        compose.setContent { screen() }
        val project = HandlesOutsideProject.long()
        val schedule = PreviewSchedule.of(RenderPlanBuilder(RenderHarness.preset).build(project))
        val ui = EditorUi(project = project, preset = RenderHarness.preset, schedule = schedule, canUndo = true)
        // A 20-minute video: at Fit all a 3 s photo is under 1 dp, and is laid out a few dp wide once selected.
        val longer = HandlesOutsideProject.long(count = 400)
        val longerSchedule = PreviewSchedule.of(RenderPlanBuilder(RenderHarness.preset).build(longer))
        val longerUi = EditorUi(project = longer, preset = RenderHarness.preset, schedule = longerSchedule, canUndo = true)
        val frame =
            project.tracks
                .single { it.presetRole == PresetRole.FRAME }
                .clips
                .single { it.startMs == HandlesOutsideProject.FRAME_PIECE_MS }
        // Fit all: the timeline works out the scale from its width.
        val fit = ZoomState(msPerDp = 1.0, scrollMs = 0.0, fitAll = true, fitAllPressed = true)
        // The opening zoom: about 10 s across a phone held upright (30 ms a dp), around the middle photo.
        val open = ZoomState(msPerDp = 30.0, scrollMs = 88_000.0, fitAll = false)
        val kinds =
            listOf(
                "fit-photo" to HandlesOutsideProject.MIDDLE_PHOTO,
                "fit-video" to HandlesOutsideProject.VIDEO,
                "fit-first" to HandlesOutsideProject.FIRST,
                "fit-last" to HandlesOutsideProject.LAST,
                "fit-caption" to HandlesOutsideProject.CAPTION,
                "fit-music" to HandlesOutsideProject.MUSIC,
                "fit-voice-first" to HandlesOutsideProject.VOICE,
                "fit-frame" to frame.id,
            )
        val shots =
            ThemeMode.entries.filter { it != ThemeMode.SYSTEM }.flatMap { mode ->
                val m = mode.name.lowercase()
                kinds.map { (name, id) -> Shot("$name-$m", id, fit, mode) } +
                    listOf(
                        Shot("open-photo-$m", HandlesOutsideProject.MIDDLE_PHOTO, open, mode),
                        Shot("open-short-video-$m", HandlesOutsideProject.SHORT_VIDEO, open.copy(scrollMs = 133_000.0), mode),
                        Shot("fit20min-photo-$m", ClipId("m200"), fit, mode, longer = true),
                    )
            }
        val out = File(checkNotNull(compose.activity.getExternalFilesDir(null)), "screens").apply { mkdirs() }
        for (shot in shots) {
            screen = {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                    ClearMovieTheme(themeMode = shot.mode, dynamicColor = false) {
                        key(shot) {
                            val state = remember { EditorScreenState(selected = shot.selected, zoom = shot.zoom, allRowsRequested = true) }
                            EditorScreen(
                                ui = if (shot.longer) longerUi else ui,
                                title = "Long video",
                                playhead = PlayheadUi(0, (if (shot.longer) longerSchedule else schedule).durationUs, false),
                                preview = { m -> Box(m.background(Color(0xFF1F2A36))) },
                                thumbnail = { clip, _ ->
                                    HandlesOutsideProject.pictureIndex(clip.id)?.let { pictures[it % pictures.size] }
                                },
                                actions = HandlesOutsideProject.noActions,
                                state = state,
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()
            Thread.sleep(600)
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            FileOutputStream(File(out, "$prefix-${shot.name}.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
