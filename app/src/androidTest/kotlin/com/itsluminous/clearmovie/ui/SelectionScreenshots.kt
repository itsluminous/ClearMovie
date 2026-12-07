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
import androidx.compose.ui.graphics.Brush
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
import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetMedia
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addCaptionFor
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.ui.editor.EditorActions
import com.itsluminous.clearmovie.ui.editor.EditorScreen
import com.itsluminous.clearmovie.ui.editor.EditorScreenState
import com.itsluminous.clearmovie.ui.editor.EditorUi
import com.itsluminous.clearmovie.ui.editor.PlayheadUi
import com.itsluminous.clearmovie.ui.editor.timeline.InsertSide
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Evidence screenshots for cm-selection-glow: the selected item's outline on
 * each kind of item (a plain photo, a photo and a video with pictures, one
 * dark and one near-white, the frame, music, a voice item and a caption with
 * its box on the preview), in light and dark, at the phone's full
 * resolution. Runs only when asked (`-e screenshots <prefix>`), so CI skips
 * it. Pictures go to the app's files/screens folder.
 */
@RunWith(AndroidJUnit4::class)
class SelectionScreenshots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var screen: (@Composable () -> Unit) by mutableStateOf({})

    private fun media(n: String) = MediaRef.Store("content://media/external/images/media/$n")

    /** The preset project: a dark photo, a near-white video, a plain photo, a caption, music and a voice clip. */
    private val project: Project by lazy {
        val ids = SequentialIds("s")
        ProjectFactory
            .fromPreset(ProjectId("shots"), RenderHarness.preset, PresetMedia(introMs = 4000, frameMs = 20_000, endingMs = 4000), ids)
            .addToMain(
                listOf(
                    PhotoClip(ClipId("p1"), media("p1"), 3000),
                    VideoClip(ClipId("v1"), media("v1"), sourceDurationMs = 5000),
                    PhotoClip(ClipId("p2"), media("p2"), 3000),
                ),
                ids = ids,
            ).addCaptionFor(ClipId("v1"), "Happy birthday", ids, ClipId("cap"))
            .addTimedClip(AudioClip(ClipId("music"), media("music"), 0, 6000, 6000), AudioRole.MUSIC, ids)
            .addTimedClip(AudioClip(ClipId("voice"), media("voice"), 8000, 3000, 3000), AudioRole.VOICE, ids)
            // Shorter than one trim handle at the zoom the shots use: its handles reach past it.
            .addTimedClip(AudioClip(ClipId("short"), media("short"), 13_000, 400, 400), AudioRole.VOICE, ids)
    }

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

    private val dark by lazy { picture(0xFF1C2630.toInt(), 0xFF4E5C6A.toInt()) }
    private val bright by lazy { picture(0xFFFFFFFF.toInt(), 0xFFCFE3F5.toInt()) }

    private val actions =
        object : EditorActions {
            override fun back() = Unit

            override fun export() = Unit

            override fun togglePlay() = Unit

            override fun fixPreset() = Unit

            override fun edit(change: Project.() -> Project): Boolean = false

            override fun undo() = Unit

            override fun redo() = Unit

            override fun seek(ms: Long) = Unit

            override fun pickForInsert(
                anchor: ClipId,
                side: InsertSide,
            ) = Unit

            override fun pickForReplace(clipId: ClipId) = Unit

            override fun pickToAdd() = Unit

            override fun insertCard(
                anchor: ClipId,
                side: InsertSide,
                text: String?,
                color: ArgbColor,
            ) = Unit

            override fun playPart(clipId: ClipId) = Unit

            override fun pickForRow(
                trackId: TrackId,
                atMs: Long,
            ) = Unit
        }

    /** One picture: [selected] from [startMs], [durationMs] long, whole on screen. */
    private data class Shot(
        val name: String,
        val selected: ClipId,
        val startMs: Long,
        val durationMs: Long,
        val mode: ThemeMode,
    )

    @Test
    fun selectedItems() {
        val prefix = InstrumentationRegistry.getArguments().getString("screenshots")
        assumeTrue("screenshots run only when asked", prefix != null)
        compose.setContent { screen() }
        val schedule = PreviewSchedule.of(RenderPlanBuilder(RenderHarness.preset).build(project))
        val ui = EditorUi(project = project, preset = RenderHarness.preset, schedule = schedule, canUndo = true)
        val frame =
            project.tracks
                .single { it.presetRole == PresetRole.FRAME }
                .clips
                .single()
        val cap = project.requireClip(ClipId("cap"))
        val kinds =
            listOf(
                Triple("photo-dark-picture", ClipId("p1"), 4000L to 3000L),
                Triple("video-bright-picture", ClipId("v1"), 7000L to 5000L),
                Triple("photo-plain", ClipId("p2"), 12_000L to 3000L),
                Triple("frame", frame.id, frame.startMs to 6000L),
                Triple("music", ClipId("music"), 0L to 6000L),
                Triple("voice", ClipId("voice"), 8000L to 3000L),
                Triple("caption", cap.id, cap.startMs to cap.durationMs),
            )
        val shots =
            ThemeMode.entries.filter { it != ThemeMode.SYSTEM }.flatMap { mode ->
                kinds.map { (name, id, span) -> Shot("$name-${mode.name.lowercase()}", id, span.first, span.second, mode) } +
                    // A voice item narrower than one trim handle (about 20 dp): the handles reach past it.
                    Shot("voice-narrow-${mode.name.lowercase()}", ClipId("short"), 12_000L, 3000L, mode)
            }
        val out = File(checkNotNull(compose.activity.getExternalFilesDir(null)), "screens").apply { mkdirs() }
        // The playhead inside the caption, paused: its box shows on the preview when it is the one selected.
        val playheadUs = (cap.startMs + cap.durationMs / 2) * 1000
        for (shot in shots) {
            val msPerDp = maxOf(20.0, shot.durationMs / 220.0)
            val zoom = ZoomState(msPerDp = msPerDp, scrollMs = shot.startMs - 60 * msPerDp, fitAll = false)
            screen = {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                    ClearMovieTheme(themeMode = shot.mode, dynamicColor = false) {
                        key(shot) {
                            val state = remember { EditorScreenState(selected = shot.selected, zoom = zoom, allRowsRequested = true) }
                            EditorScreen(
                                ui = ui,
                                title = "Birthday",
                                playhead = PlayheadUi(playheadUs, schedule.durationUs, false),
                                // A picture light at the left and dark at the right, so the caption's box crosses both.
                                preview = { m ->
                                    Box(
                                        m.background(
                                            Brush.horizontalGradient(listOf(Color(0xFFF4F1E8), Color(0xFFDCE6F0), Color(0xFF1F2A36))),
                                        ),
                                    )
                                },
                                thumbnail = { clip, _ ->
                                    when (clip.id) {
                                        ClipId("p1") -> dark
                                        ClipId("v1") -> bright
                                        else -> null
                                    }
                                },
                                actions = actions,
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
