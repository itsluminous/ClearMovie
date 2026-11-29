package com.itsluminous.clearmovie.render

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetMedia
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.mainSlot
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.render.preview.ExoPreviewPlayers
import com.itsluminous.clearmovie.render.preview.LayeredPreviewEngine
import com.itsluminous.clearmovie.render.preview.PlayerRole
import com.itsluminous.clearmovie.render.preview.PreviewPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A phone call while the preview plays (cm-call-preview-freeze). The ringing
 * takes the sound for a moment (audio focus lost for a moment): only MAIN
 * asks for focus, so only MAIN stopped, while the frame, the music and the
 * outgoing video played on and were moved back to MAIN every tick, the same
 * moment shown and heard again and again under a Pause button. The real
 * engine (ExoPlayer for every role, with the preset's frame, music and
 * spoken ending) plays; the test takes the sound as Android's phone app does
 * when a call rings, and gives it back as when the call ends. The whole
 * preview must be paused through the call, picture, sound, time and button,
 * stay paused after it, and play on from there when Play is pressed.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PreviewInterruptionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val made = mutableListOf<Counted>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var engine: LayeredPreviewEngine
    private var call: AudioFocusRequest? = null

    /** Counts the seeks the engine asks of a player. */
    private class Counted(
        private val real: PreviewPlayer,
        val role: PlayerRole,
    ) : PreviewPlayer by real {
        var seeks = 0

        override fun seekTo(
            index: Int,
            positionMs: Long,
        ) {
            seeks++
            real.seekTo(index, positionMs)
        }
    }

    @Before
    fun setUp() {
        val ids = SequentialIds("c")
        val project =
            ProjectFactory
                .fromPreset(ProjectId("call"), RenderHarness.preset, PresetMedia(introMs = 2000, frameMs = 12_000, endingMs = 3000), ids)
                .addToMain(
                    listOf(
                        VideoClip(ClipId("v"), fixture("seconds.mp4"), sourceDurationMs = 10_000, trimEndMs = 6000),
                        PhotoClip(ClipId("p"), fixture("photo_blue.png"), 3000),
                    ),
                    ids = ids,
                )
        val schedule = PreviewSchedule.of(RenderPlanBuilder(RenderHarness.preset).build(project, shortSide = 720))
        val video = project.mainSlot(ClipId("v"))!!
        val real = ExoPreviewPlayers(context)
        instrumentation.runOnMainSync {
            engine = LayeredPreviewEngine(context, scope) { role, key -> Counted(real.create(role, key), role).also { made += it } }
            // In the video, the frame and the frame's music playing over it.
            engine.load(schedule, RenderHarness.resolver(), startUs = (video.startMs + 500) * 1000, play = false)
        }
        Thread.sleep(SETTLE_MS)
    }

    @After
    fun tearDown() {
        call?.let(audio::abandonAudioFocusRequest)
        instrumentation.runOnMainSync { engine.release() }
        scope.cancel()
    }

    private fun <T> onMain(read: () -> T): T {
        var value: T? = null
        instrumentation.runOnMainSync { value = read() }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun positionMs() = onMain { engine.positionUs / 1000 }

    private fun seeks() = onMain { made.filter { it.role != PlayerRole.MAIN }.sumOf { it.seeks } }

    private fun playersPlaying() = onMain { made.filter { it.playWhenReady }.map { it.role } }

    /**
     * The players playing that make a sound. Paused, a keyed frame player plays on, silent, only until its
     * paused picture is up, as after Pause; with no surface in this test that picture never comes, so the frame
     * is checked by the seeks instead.
     */
    private fun soundsPlaying() = playersPlaying().filter { it != PlayerRole.OVERLAY }

    /** Takes the sound as the phone app does when a call rings, or for good as a music app does. */
    private fun takeTheSound(gain: Int) {
        val request =
            AudioFocusRequest
                .Builder(gain)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                ).setOnAudioFocusChangeListener { }
                .build()
        call = request
        assertWithMessage(
            "the system gave the test the sound",
        ).that(audio.requestAudioFocus(request)).isEqualTo(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    private fun giveTheSoundBack() {
        call?.let(audio::abandonAudioFocusRequest)
        call = null
    }

    @Test
    fun aCallPausesTheWholePreviewAndPlayPlaysItAgain() {
        instrumentation.runOnMainSync { engine.play() }
        Thread.sleep(PLAY_MS)
        val before = positionMs()
        assertWithMessage("the preview plays before the call").that(onMain { engine.isPlaying }).isTrue()
        assertWithMessage("followers play with MAIN").that(playersPlaying()).contains(PlayerRole.OVERLAY)

        takeTheSound(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        Thread.sleep(SETTLE_MS)
        val ringingAt = positionMs()
        val seeksAt = seeks()
        Thread.sleep(HOLD_MS)
        val ringingLater = positionMs()
        val movedBack = seeks() - seeksAt
        val playing = onMain { engine.isPlaying }
        val shown = onMain { engine.state.value.playing }
        val stillPlaying = soundsPlaying()
        val line =
            "during the call: playing=$playing, button shows playing=$shown, players with sound still playing=$stillPlaying, " +
                "time $ringingAt..$ringingLater ms (played from $before), followers moved back $movedBack times in $HOLD_MS ms"
        report(line)
        assertWithMessage(line).that(playing).isFalse()
        assertWithMessage(line).that(shown).isFalse()
        assertWithMessage(line).that(stillPlaying).isEmpty()
        assertWithMessage(line).that(movedBack).isEqualTo(0)
        assertWithMessage(line).that(ringingLater).isEqualTo(ringingAt)

        giveTheSoundBack()
        Thread.sleep(SETTLE_MS)
        assertWithMessage("after the call it stays paused where it stopped").that(onMain { engine.isPlaying }).isFalse()
        assertWithMessage("after the call it stays paused where it stopped").that(positionMs()).isEqualTo(ringingAt)

        instrumentation.runOnMainSync { engine.play() }
        Thread.sleep(PLAY_MS)
        val after = positionMs()
        val again = "Play after the call: from $ringingAt ms to $after ms in $PLAY_MS ms, players playing=${playersPlaying()}"
        report(again)
        assertWithMessage(again).that(onMain { engine.state.value.playing }).isTrue()
        assertWithMessage(again).that(after - ringingAt).isAtLeast(MIN_PLAYED_MS)
        assertWithMessage(again).that(playersPlaying()).containsAtLeast(PlayerRole.MAIN, PlayerRole.OVERLAY)
    }

    /**
     * A check that the preview is paused, every player with it, when another app takes the sound for good. ExoPlayer
     * already stopped MAIN here, and the old engine stopped the followers at its next tick, so this passes on the
     * old code too: the engine now stops them at once and puts the frame's paused picture up, which the unit tests
     * check.
     */
    @Test
    fun anotherAppTakingTheSoundForGoodPausesEveryPlayer() {
        instrumentation.runOnMainSync { engine.play() }
        Thread.sleep(PLAY_MS)
        takeTheSound(AudioManager.AUDIOFOCUS_GAIN)
        Thread.sleep(SETTLE_MS)
        val line = "focus lost for good: playing=${onMain { engine.isPlaying }}, players with sound still playing=${soundsPlaying()}"
        report(line)
        assertWithMessage(line).that(onMain { engine.state.value.playing }).isFalse()
        assertWithMessage(line).that(soundsPlaying()).isEmpty()
        giveTheSoundBack()
        val at = positionMs()
        instrumentation.runOnMainSync { engine.play() }
        Thread.sleep(PLAY_MS)
        assertWithMessage("Play plays again").that(positionMs() - at).isAtLeast(MIN_PLAYED_MS)
    }

    private companion object {
        const val SETTLE_MS = 1500L
        const val PLAY_MS = 1500L
        const val HOLD_MS = 2000L

        /** Of the 1.5 s played: a slow emulator still moves this far. */
        const val MIN_PLAYED_MS = 700L
    }
}
