package com.itsluminous.clearmovie.ui

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.data.media.AndroidWaveforms
import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.BuiltInVoice
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetMedia
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.VoiceOver
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.ui.editor.EditorActions
import com.itsluminous.clearmovie.ui.editor.EditorScreen
import com.itsluminous.clearmovie.ui.editor.EditorScreenState
import com.itsluminous.clearmovie.ui.editor.EditorUi
import com.itsluminous.clearmovie.ui.editor.PlayheadUi
import com.itsluminous.clearmovie.ui.editor.timeline.InsertSide
import com.itsluminous.clearmovie.ui.editor.timeline.LocalWaveforms
import com.itsluminous.clearmovie.ui.editor.timeline.TimelineZoom
import com.itsluminous.clearmovie.ui.editor.timeline.WaveState
import com.itsluminous.clearmovie.ui.editor.timeline.WaveStateKey
import com.itsluminous.clearmovie.ui.editor.timeline.WaveformSource
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Evidence for cm-audio-waveform: the editor's sound rows with and without
 * waveforms, read from real files by the real decoder, at the opening zoom,
 * Fit all and zoomed in, light and dark, English and Hindi; and a scrolling,
 * zooming and playing demo to film. Runs only when asked (`-e waveShots
 * <prefix>` or `-e waveDemo before|after`), so CI skips it. The sounds
 * (made by ffmpeg, never committed) go in the app's files folder under
 * `waveform-media/`: steps.m4a (2 s each of silence, a quiet tone, a loud
 * tone, silence, a loud tone), silence.m4a, quiet.m4a, loud.m4a, voice.m4a
 * (loud throughout) and voice-made.m4a (the voice made for it: loud only in
 * its second second).
 */
@RunWith(AndroidJUnit4::class)
class WaveformScreenshots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var screen: (@Composable () -> Unit) by mutableStateOf({})
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val mediaDir: File get() = File(checkNotNull(context.getExternalFilesDir(null)), "waveform-media").apply { mkdirs() }

    private fun sound(name: String) = MediaRef.Copied(name)

    private fun photo(n: Int) = PhotoClip(ClipId("p$n"), MediaRef.Store("content://media/external/images/media/$n"), 3000)

    /** Four photos (12 s); a music row, a voice row and a sound row whose items have known levels. */
    private fun project(photos: Int = 4): Project {
        val ids = SequentialIds("w")
        val spoken =
            VoiceOver(
                BuiltInVoice.INDIAN_FEMALE,
                SpokenLanguage.ENGLISH,
                WordsSource.TYPED,
                listOf(VoicePhrase(1000, "Welcome")),
                generated = MediaRef.Copied(MADE),
            )
        return ProjectFactory
            .blank(ProjectId("waves"), ids)
            .addToMain((1..photos).map(::photo), ids = ids)
            // The whole steps file, repeated to the video's end in the demo.
            .addTimedClip(
                AudioClip(ClipId("music"), sound("steps.m4a"), 0, minOf(10_000L, photos * 3000L), 10_000, repeat = photos > 4),
                AudioRole.MUSIC,
                ids,
            ).addTimedClip(AudioClip(ClipId("made"), sound("voice.m4a"), 0, 4000, 4000, voiceOver = spoken), AudioRole.VOICE, ids)
            // The plain recording, faded in and out over a second each.
            .addTimedClip(
                AudioClip(ClipId("rec"), sound("voice.m4a"), 5000, 4000, 4000, fadeInMs = 1000, fadeOutMs = 1000),
                AudioRole.VOICE,
                ids,
            ).addTimedClip(AudioClip(ClipId("silent"), sound("silence.m4a"), 0, 4000, 4000), AudioRole.EFFECT, ids)
            .addTimedClip(AudioClip(ClipId("quiet"), sound("quiet.m4a"), 4000, 4000, 4000), AudioRole.EFFECT, ids)
            // Trimmed to its last 2 s and turned down 12 dB.
            .addTimedClip(
                AudioClip(ClipId("loud"), sound("loud.m4a"), 8000, 2000, 4000, trimStartMs = 2000, volumeDb = -12.0),
                AudioRole.EFFECT,
                ids,
            )
    }

    /** The bundled preset with four photos: its frame music row and its closing message (the Ending), a spoken ending. */
    private fun presetProject(): Project {
        val ids = SequentialIds("e")
        return ProjectFactory
            .fromPreset(ProjectId("ending"), RenderHarness.preset, PresetMedia(introMs = 2000, frameMs = 20_000, endingMs = 4000), ids)
            .addToMain((1..4).map(::photo), ids = ids)
    }

    /** The real store, on a cache folder of its own, reading the test sounds by name. */
    private fun realSource(): WaveformSource {
        val root = File(context.cacheDir, "waveform-shots").apply { deleteRecursively() }
        val store = AndroidWaveforms(context, root, scope)

        // The preset's frame sound plays as its music row; its ending is the closing message.
        fun name(media: MediaRef): String? =
            when (media) {
                // The voice made for the voice item is named as the editor names it; its sound is voice-made.m4a.
                is MediaRef.Copied -> if (media.relPath == MADE) "voice-made.m4a" else media.relPath

                is MediaRef.Preset -> if (media.slot == PresetSlot.ENDING) "voice-made.m4a" else "steps.m4a"

                else -> null
            }

        fun uri(media: MediaRef): Uri? = name(media)?.let { Uri.fromFile(File(mediaDir, it)) }
        return object : WaveformSource {
            override fun cached(media: MediaRef): Peaks? = uri(media)?.let(store::cached)

            override suspend fun load(media: MediaRef): Peaks? = uri(media)?.let { store.peaks(it) }
        }
    }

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

    private enum class Zoom { OPENING, FIT_ALL, CLOSE }

    private data class Shot(
        val name: String,
        val zoom: Zoom,
        val waves: Boolean,
        val mode: ThemeMode = ThemeMode.LIGHT,
        val lang: String = "en",
        val selected: ClipId? = null,
        val size: DpSize = DpSize(411.dp, 891.dp),
        val preset: Boolean = false,
    )

    @Composable
    private fun Editor(
        project: Project,
        state: EditorScreenState,
        playheadUs: Long,
        playing: Boolean,
        preset: Boolean = false,
    ) {
        val p = if (preset) RenderHarness.preset else null
        val schedule = remember(project) { PreviewSchedule.of(RenderPlanBuilder(p).build(project)) }
        EditorScreen(
            ui = EditorUi(project = project, preset = p, schedule = schedule, canUndo = true),
            title = "Waveforms",
            playhead = PlayheadUi(playheadUs, schedule.durationUs, playing),
            preview = { m -> Box(m.background(Color(0xFF3A6EA5))) },
            thumbnail = { _, _ -> null },
            actions = actions,
            state = state,
        )
    }

    @Test
    fun waveformShots() {
        val prefix = InstrumentationRegistry.getArguments().getString("waveShots")
        assumeTrue("screenshots run only when asked", prefix != null)
        assumeTrue("test sounds not provided", File(mediaDir, "steps.m4a").isFile)
        compose.setContent { screen() }
        val plain = project()
        val withPreset = presetProject()
        val real = realSource()
        val out = File(checkNotNull(context.getExternalFilesDir(null)), "screens").apply { mkdirs() }
        val shots =
            buildList {
                for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                    val dark = if (mode == ThemeMode.DARK) "-dark" else ""
                    for (zoom in Zoom.entries) {
                        val z = zoom.name.lowercase().replace('_', '-')
                        add(Shot("before-$z$dark", zoom, waves = false, mode = mode))
                        add(Shot("after-$z$dark", zoom, waves = true, mode = mode))
                    }
                }
                add(Shot("after-opening-hi", Zoom.OPENING, waves = true, lang = "hi"))
                add(Shot("after-close-hi-dark", Zoom.CLOSE, waves = true, mode = ThemeMode.DARK, lang = "hi"))
                add(Shot("after-selected", Zoom.CLOSE, waves = true, selected = ClipId("made")))
                add(Shot("after-selected-dark", Zoom.CLOSE, waves = true, mode = ThemeMode.DARK, selected = ClipId("made")))
                add(Shot("after-landscape", Zoom.OPENING, waves = true, size = DpSize(891.dp, 411.dp)))
                add(Shot("before-preset-ending", Zoom.OPENING, waves = false, preset = true))
                add(Shot("after-preset-ending", Zoom.OPENING, waves = true, preset = true))
                add(Shot("after-preset-ending-dark", Zoom.OPENING, waves = true, mode = ThemeMode.DARK, preset = true))
                add(Shot("after-preset-ending-hi", Zoom.OPENING, waves = true, lang = "hi", preset = true))
            }
        // `-e waveOnly after-close,before-fit` takes only the shots whose names start with those words.
        val only =
            InstrumentationRegistry
                .getArguments()
                .getString("waveOnly")
                ?.split(',')
                ?.filter { it.isNotBlank() }
        for (shot in shots.filter { s -> only == null || only.any { s.name.startsWith(it) } }) {
            val zoom =
                when (shot.zoom) {
                    // The preset video's end in view, its closing message (the Ending) whole.
                    Zoom.OPENING -> {
                        if (shot.preset) {
                            ZoomState(
                                1000.0 / TimelineZoom.OPENING_DP_PER_SECOND,
                                scrollMs = 6000.0,
                                fitAll = false,
                            )
                        } else {
                            null
                        }
                    }

                    Zoom.FIT_ALL -> {
                        ZoomState(msPerDp = 1.0, fitAll = true)
                    }

                    // The close-up scale, from 0.5 s: the trim, split and fade detail.
                    Zoom.CLOSE -> {
                        ZoomState(msPerDp = 1000.0 / TimelineZoom.CLOSE_UP_DP_PER_SECOND, scrollMs = 500.0, fitAll = false)
                    }
                }
            screen = {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.ForcedSize(shot.size) then DeviceConfigurationOverride.Locales(LocaleList(shot.lang)),
                ) {
                    ClearMovieTheme(themeMode = shot.mode, dynamicColor = false) {
                        CompositionLocalProvider(LocalWaveforms provides if (shot.waves) real else WaveformSource.NONE) {
                            key(shot) {
                                val state = remember { EditorScreenState(selected = shot.selected, zoom = zoom, allRowsRequested = true) }
                                Editor(if (shot.preset) withPreset else plain, state, 1_200_000, playing = false, preset = shot.preset)
                            }
                        }
                    }
                }
            }
            if (shot.waves) waitForWaves()
            compose.waitForIdle()
            Thread.sleep(300)
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            FileOutputStream(File(out, "$prefix-${shot.name}.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Log.i(TAG, "shot ${shot.name}")
        }
    }

    /** Until every waveform on screen has its levels (or none can be read), at most 20 s. */
    private fun waitForWaves() {
        compose.waitUntil(20_000) {
            val states =
                compose
                    .onAllNodesWithWave()
                    .map { it.config[WaveStateKey] }
            states.isNotEmpty() && states.none { it == WaveState.LOADING }
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithWave() =
        onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher
                .keyIsDefined(WaveStateKey),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()

    /**
     * Scrolls, zooms and plays a minute-long video for about 24 s, a frame at
     * a time, as a finger would, for `adb shell screenrecord` and
     * `dumpsys gfxinfo` to measure. `waveDemo` is `before` (no waveforms)
     * or `after`.
     */
    @Test
    fun scrollZoomPlayDemo() {
        val which = InstrumentationRegistry.getArguments().getString("waveDemo")
        assumeTrue("the demo runs only when asked", which != null)
        assumeTrue("test sounds not provided", File(mediaDir, "steps.m4a").isFile)
        val project = project(photos = 20)
        val source = if (which == "after") realSource() else WaveformSource.NONE
        val state = EditorScreenState(zoom = null, allRowsRequested = true)
        var playheadUs by mutableStateOf(0L)
        var playing by mutableStateOf(false)
        compose.setContent {
            ClearMovieTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
                CompositionLocalProvider(LocalWaveforms provides source) { Editor(project, state, playheadUs, playing) }
            }
        }
        compose.waitForIdle()
        if (which == "after") waitForWaves()
        Thread.sleep(1500)
        Log.i(TAG, "demo start $which")
        val width = (state.spanWidth ?: 300.0).coerceAtLeast(300.0)
        val total = 60_000.0
        val frame = 16L

        fun animate(
            ms: Long,
            step: (Double) -> Unit,
        ) {
            val start = System.currentTimeMillis()
            while (true) {
                val t = ((System.currentTimeMillis() - start).toDouble() / ms).coerceAtMost(1.0)
                compose.runOnUiThread { step(t) }
                // Under the test's clock a change is drawn only when the clock moves: one frame each step.
                compose.mainClock.advanceTimeByFrame()
                if (t >= 1.0) break
                Thread.sleep(frame)
            }
        }
        val opening = 1000.0 / TimelineZoom.OPENING_DP_PER_SECOND
        // Scroll along at the opening zoom, and back.
        animate(5000) { t -> state.zoom = ZoomState(opening, scrollMs = (total - width * opening) * smooth(t), fitAll = false) }
        animate(3000) { t -> state.zoom = ZoomState(opening, scrollMs = (total - width * opening) * (1 - smooth(t)), fitAll = false) }
        // Pinch in to the close-up and out to Fit all.
        val close = 1000.0 / TimelineZoom.CLOSE_UP_DP_PER_SECOND
        val fit = total / width
        animate(4000) { t -> state.zoom = ZoomState(opening * Math.pow(close / opening, smooth(t)), scrollMs = 0.0, fitAll = false) }
        animate(4000) { t -> state.zoom = ZoomState(close * Math.pow(fit / close, smooth(t)), scrollMs = 0.0, fitAll = false) }
        // Play from 0:00 at the opening zoom: the view follows the playhead.
        compose.runOnUiThread {
            state.zoom = ZoomState(opening, 0.0, fitAll = false)
            playing = true
        }
        animate(8000) { t -> playheadUs = (t * 16_000_000).toLong() }
        compose.runOnUiThread { playing = false }
        Log.i(TAG, "demo end $which")
        // Time for `dumpsys gfxinfo` to read the frames before the process ends.
        Thread.sleep(5000)
    }

    private fun smooth(t: Double) = t * t * (3 - 2 * t)

    private companion object {
        const val TAG = "WaveformShots"
        const val MADE = "voice-madevoice1.m4a"
    }
}
