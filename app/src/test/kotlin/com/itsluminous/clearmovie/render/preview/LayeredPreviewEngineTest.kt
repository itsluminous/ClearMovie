package com.itsluminous.clearmovie.render.preview

import android.net.Uri
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.KeySpec
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Speed
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.Transition
import com.itsluminous.clearmovie.domain.model.TransitionKind
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.applyTransitionToAll
import com.itsluminous.clearmovie.domain.model.mainSlot
import com.itsluminous.clearmovie.render.media3.MediaResolver
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * A player that only records what it is told and reports what a test sets:
 * the stand-in for ExoPlayer that lets the engine's behaviour be checked
 * without decoding anything (cm-flow residual).
 */
class FakePreviewPlayer(
    val role: PlayerRole,
    val key: KeySpec?,
) : PreviewPlayer {
    override var playWhenReady = false
    override var playbackState = Player.STATE_IDLE
    override var playbackSuppressed = false
    override var currentMediaItemIndex = 0
    override var currentPosition = 0L
    override var volume = 1f
    override var speed = 1f
    var playlist: List<Segment> = emptyList()
    val listeners = mutableListOf<Player.Listener>()
    val seeks = mutableListOf<Pair<Int, Long>>()
    var surface: TextureView? = null
    var prepared = false
    var released = false

    override fun setSegments(segments: List<Segment>) {
        playlist = segments
    }

    override fun addListener(listener: Player.Listener) {
        listeners += listener
    }

    override fun setVideoTextureView(view: TextureView) {
        surface = view
    }

    override fun clearVideoTextureView(view: TextureView) {
        if (surface === view) surface = null
    }

    override fun prepare() {
        prepared = true
        playbackState = Player.STATE_READY
    }

    override fun seekTo(
        index: Int,
        positionMs: Long,
    ) {
        seeks += index to positionMs
        currentMediaItemIndex = index
        currentPosition = positionMs
    }

    override fun release() {
        released = true
    }

    /** As if playback crossed into item [index]. */
    fun transitionTo(index: Int) {
        currentMediaItemIndex = index
        currentPosition = 0
        listeners.forEach { it.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) }
    }

    fun fail() = listeners.forEach { it.onPlayerError(PlaybackException("test", null, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)) }

    fun firstFrame() = listeners.forEach { it.onRenderedFirstFrame() }

    fun videoSize(size: VideoSize) = listeners.forEach { it.onVideoSizeChanged(size) }

    /** As ExoPlayer answers a Play the system refused the sound to: later, from its own thread, MAIN stopped. */
    fun refused() {
        playWhenReady = false
        listeners.toList().forEach { it.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) }
    }
}

/** [LayeredPreviewEngine] driven with fake players: playlists, seeks with speed, follow and drift, volume, errors. */
@OptIn(UnstableApi::class, ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LayeredPreviewEngineTest {
    private val made = mutableListOf<FakePreviewPlayer>()
    private val scope = TestScope(StandardTestDispatcher())
    private val engine =
        LayeredPreviewEngine(ApplicationProvider.getApplicationContext(), scope) { role, key ->
            FakePreviewPlayer(role, key).also { made += it }
        }
    private val resolver =
        MediaResolver { ref ->
            Uri.parse("content://test/${(ref as? MediaRef.Store)?.uri?.substringAfterLast('/') ?: ref.toString()}")
        }

    // Preset project: intro 6.5 s, a 3 s photo, a 4 s video trimmed to 1..3 s at 2x (1 s), a 6 s video, the 6 s spoken ending.
    private val project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(
                listOf(
                    Fixtures.photo("p1"),
                    VideoClip(
                        ClipId("v2"),
                        Fixtures.media("v2"),
                        sourceDurationMs = 4000,
                        trimStartMs = 1000,
                        trimEndMs = 3000,
                        speed = Speed.X2,
                    ),
                    Fixtures.video("v3", 6000),
                ),
            )
    private val schedule = PreviewSchedule.of(RenderPlanBuilder(Fixtures.preset).build(project))

    /** The players of the latest load. */
    private fun live() = made.filter { !it.released }

    private fun main() = live().single { it.role == PlayerRole.MAIN }

    private fun overlays() = live().filter { it.role == PlayerRole.OVERLAY }

    private fun sounds() = live().filter { it.role == PlayerRole.SOUND }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
        scope.runCurrent()
    }

    @Test
    fun `MAIN plays each video's trimmed part, and silence for photos, the intro file aside`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        val segments = main().playlist
        assertThat(segments).hasSize(schedule.main.size)
        val v2 = schedule.main.indexOfFirst { (it.content as? PreviewSchedule.MainContent.Video)?.media == Fixtures.media("v2") }
        val media = segments[v2] as Segment.Media
        // 1 s of timeline at 2x plays 2 s of the file: 1.0 s to 3.0 s.
        assertThat(media.startUs).isEqualTo(1_000_000)
        assertThat(media.endUs).isEqualTo(3_000_000)
        val photo = schedule.main.indexOfFirst { it.content is PreviewSchedule.MainContent.Still && it.durationUs == 3_000_000L }
        assertThat(segments[photo]).isEqualTo(Segment.Silence(3_000_000))
        assertThat(main().prepared).isTrue()
        // The frame row gets a keyed player of its own; the music and the spoken ending play in sound players.
        assertThat(overlays()).hasSize(1)
        assertThat(overlays().single().key).isEqualTo(Fixtures.preset.frame!!.key)
        assertThat(sounds()).hasSize(schedule.sounds.size)
        assertThat(engine.state.value.durationUs).isEqualTo(schedule.durationUs)
    }

    @Test
    fun `a seek lands on the item and file position the model says, at the item's speed`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        val v2 = project.mainSlot(ClipId("v2"))!!
        // 0.5 s into v2 at 2x: 1 s into the clipped part (2.0 s of the file).
        engine.seekTo((v2.startMs + 500) * 1000)
        val index = schedule.mainIndexAt((v2.startMs + 500) * 1000)
        assertThat(main().seeks.last()).isEqualTo(index to 1000L)
        assertThat(main().speed).isEqualTo(2f)
        assertThat(engine.positionUs).isEqualTo((v2.startMs + 500) * 1000)
        // Back on a normal-speed item the speed is reset.
        val v3 = project.mainSlot(ClipId("v3"))!!
        engine.seekTo((v3.startMs + 2000) * 1000)
        assertThat(main().speed).isEqualTo(1f)
        assertThat(main().seeks.last().second).isEqualTo(2000L)
        // The followers are moved to the same moment.
        assertThat(overlays().single().seeks).isNotEmpty()
    }

    @Test
    fun `play and pause reach every player, and a follower that drifts is put back in step`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        assertThat(made.all { it.playWhenReady }).isTrue()
        assertThat(engine.state.value.playing).isTrue()
        // MAIN is 3 s into the photo; the frame player has fallen 0.5 s behind.
        val p1 = project.mainSlot(ClipId("p1"))!!
        val i = schedule.mainIndexAt(p1.startMs * 1000)
        main().currentMediaItemIndex = i
        main().currentPosition = 1000
        val frame = overlays().single()
        val lane = schedule.overlays.single()
        val laneIndex = lane.indexAt((p1.startMs + 1000) * 1000)
        frame.currentMediaItemIndex = laneIndex
        frame.currentPosition = (p1.startMs + 1000 - lane.entries[laneIndex].startUs / 1000) - 500
        val seeksBefore = frame.seeks.size
        scope.advanceTimeBy(LayeredPreviewEngine.TICK_MS + 1)
        idle()
        assertThat(frame.seeks.size).isGreaterThan(seeksBefore)
        engine.pause()
        // Paused: MAIN, the sound and the frame stop (see below).
        assertThat(main().playWhenReady).isFalse()
        assertThat(sounds().none { it.playWhenReady }).isTrue()
        assertThat(engine.state.value.playing).isFalse()
    }

    /** MAIN is held back for [reason], as ExoPlayer reports it: playWhenReady kept, the clock stopped. */
    private fun holdBack(reason: Int) {
        main().playbackSuppressed = reason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        main().listeners.toList().forEach { it.onPlaybackSuppressionReasonChanged(reason) }
    }

    /** Puts MAIN 1 s into the photo with the frame player 0.5 s behind it, so a sync would move the frame. */
    private fun frameBehind(): FakePreviewPlayer {
        val p1 = project.mainSlot(ClipId("p1"))!!
        main().currentMediaItemIndex = schedule.mainIndexAt((p1.startMs + 1000) * 1000)
        main().currentPosition = 1000
        val frame = overlays().single()
        val lane = schedule.overlays.single()
        val laneIndex = lane.indexAt((p1.startMs + 1000) * 1000)
        frame.currentMediaItemIndex = laneIndex
        frame.currentPosition = (p1.startMs + 1000 - lane.entries[laneIndex].startUs / 1000) - 500
        return frame
    }

    @Test
    fun `a call taking the sound pauses the whole preview, and Play plays it again (cm-call-preview-freeze)`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        val frame = frameBehind()
        // The phone rings: ExoPlayer holds MAIN back (focus lost for a moment) and keeps playWhenReady.
        holdBack(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        idle()
        // Paused as Pause pauses: every player at once, the state the button reads, and the flag.
        assertThat(live().none { it.playWhenReady }).isTrue()
        assertThat(engine.isPlaying).isFalse()
        assertThat(engine.state.value.playing).isFalse()
        assertThat(engine.pausedBySystem).isTrue()
        // While the call goes on nothing is moved back to MAIN again and again (the repeated moment).
        val seeks = live().sumOf { it.seeks.size }
        repeat(20) { scope.advanceTimeBy(LayeredPreviewEngine.TICK_MS) }
        idle()
        assertThat(live().sumOf { it.seeks.size }).isEqualTo(seeks)
        // The call ends: ExoPlayer lifts the hold, and the preview stays paused where it stopped.
        holdBack(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertThat(live().none { it.playWhenReady }).isTrue()
        assertThat(engine.state.value.playing).isFalse()
        // Play: everything plays again from there, and the frame is put back in step.
        val at = engine.positionUs
        engine.play()
        idle()
        assertThat(engine.pausedBySystem).isFalse()
        assertThat(engine.positionUs).isEqualTo(at)
        assertThat(main().playWhenReady).isTrue()
        assertThat(frame.playWhenReady).isTrue()
        assertThat(engine.state.value.playing).isTrue()
    }

    @Test
    fun `focus lost for good stops the followers at once, as Pause does`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        val frame = frameBehind()
        // Another app plays music: ExoPlayer stops MAIN itself.
        main().playWhenReady = false
        main().listeners.toList().forEach {
            it.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        }
        // At once, not at the next tick: MAIN, the sounds and the frame stop.
        assertThat(main().playWhenReady).isFalse()
        assertThat(sounds().none { it.playWhenReady }).isTrue()
        assertThat(frame.playWhenReady).isFalse()
        assertThat(live().none { it.playWhenReady }).isTrue()
        assertThat(engine.state.value.playing).isFalse()
        assertThat(engine.pausedBySystem).isTrue()
        // A pause asked for is not the system's.
        engine.play()
        engine.pause()
        assertThat(engine.pausedBySystem).isFalse()
    }

    @Test
    fun `Play refused during a call ends paused with the frame's picture put up`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        val frame = frameBehind()
        engine.play()
        // The answer comes a moment later: paused as by the system, the button says Play, and nothing plays.
        main().refused()
        idle()
        assertThat(main().playWhenReady).isFalse()
        assertThat(engine.state.value.playing).isFalse()
        assertThat(engine.pausedBySystem).isTrue()
        assertThat(sounds().none { it.playWhenReady }).isTrue()
        assertThat(frame.playWhenReady).isFalse()
        // The call over, Play plays.
        engine.play()
        assertThat(main().playWhenReady).isTrue()
        assertThat(engine.state.value.playing).isTrue()
    }

    @Test
    fun `focus lost while stopped at the end is not a pause by the system`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        // Played to the end: ExoPlayer stops there but keeps playWhenReady set; then another app takes the sound.
        main().playbackState = Player.STATE_ENDED
        main().listeners.toList().forEach { it.onPlaybackStateChanged(Player.STATE_ENDED) }
        main().refused()
        idle()
        assertThat(engine.state.value.playing).isFalse()
        assertThat(engine.pausedBySystem).isFalse()
    }

    @Test
    fun `held back for any other reason, the followers wait with MAIN instead of being moved back to it`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        val frame = frameBehind()
        holdBack(Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT)
        idle()
        // Not paused (that reason is not a call), but no follower plays on while the clock stands.
        assertThat(engine.state.value.playing).isTrue()
        assertThat(frame.playWhenReady).isFalse()
        assertThat(sounds().none { it.playWhenReady }).isTrue()
        // The hold lifts: they play on with MAIN.
        holdBack(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertThat(frame.playWhenReady).isTrue()
    }

    @Test
    fun `a seek after playing to the end stays paused there, and Play still plays`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        // Played to the end: ExoPlayer stops there but keeps playWhenReady set.
        main().playbackState = Player.STATE_ENDED
        main().listeners.forEach { it.onPlaybackStateChanged(Player.STATE_ENDED) }
        assertThat(engine.isPlaying).isFalse()
        assertThat(main().playWhenReady).isTrue()
        // A tap on the timeline (cm-tap-seek) or the ruler moves the preview: it must not start playing.
        val p1 = project.mainSlot(ClipId("p1"))!!
        engine.seekTo((p1.startMs + 500) * 1000)
        main().playbackState = Player.STATE_READY
        // Every player stays stopped, the frame's too, as on any paused seek.
        assertThat(live().none { it.playWhenReady }).isTrue()
        assertThat(engine.isPlaying).isFalse()
        assertThat(engine.positionUs).isEqualTo((p1.startMs + 500) * 1000)
        engine.play()
        assertThat(engine.isPlaying).isTrue()
        assertThat(engine.positionUs).isEqualTo((p1.startMs + 500) * 1000)
    }

    @Test
    fun `Play after the end starts again from the start, every player playing and none paused later`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        main().playbackState = Player.STATE_ENDED
        main().listeners.forEach { it.onPlaybackStateChanged(Player.STATE_ENDED) }
        engine.play()
        main().playbackState = Player.STATE_READY
        assertThat(engine.positionUs).isEqualTo(0)
        assertThat(engine.isPlaying).isTrue()
        // Seconds later, the players are still playing.
        scope.advanceTimeBy(5_000)
        idle()
        assertThat(main().playWhenReady).isTrue()
        assertThat(overlays().all { it.playWhenReady }).isTrue()
        assertThat(engine.isPlaying).isTrue()
    }

    @Test
    fun `a follower near its next part waits at its start and starts when MAIN gets there`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        val frame = overlays().single()
        val lane = schedule.overlays.single()
        val first = lane.entries.indexOfFirst { it is PreviewSchedule.LaneEntry.Play }
        val startUs = lane.entries[first].startUs
        assertThat(startUs).isGreaterThan(LayeredPreviewEngine.PARK_AHEAD_US)
        // Far from its first part it plays its silence, as before: no decoder held yet.
        assertThat(frame.playWhenReady).isTrue()
        assertThat(frame.seeks.lastOrNull()?.first).isNotEqualTo(first)

        fun mainAt(us: Long) {
            val i = schedule.mainIndexAt(us)
            main().currentMediaItemIndex = i
            main().currentPosition = (us - schedule.main[i].startUs) / 1000
        }
        // A second before it: it waits, paused, at its part's start, decoding it already.
        mainAt(startUs - 1_000_000)
        frame.currentPosition = (startUs - 1_000_000) / 1000
        scope.advanceTimeBy(LayeredPreviewEngine.TICK_MS + 1)
        idle()
        assertThat(frame.playWhenReady).isFalse()
        assertThat(frame.seeks.last()).isEqualTo(first to 0L)
        val seeksWaiting = frame.seeks.size
        // Ticks while it waits do not move it again.
        scope.advanceTimeBy(LayeredPreviewEngine.TICK_MS * 3 + 1)
        idle()
        assertThat(frame.seeks.size).isEqualTo(seeksWaiting)
        // MAIN reaches the part's start: the frame starts where it waits, without a seek.
        mainAt(startUs)
        scope.advanceTimeBy(1_000)
        idle()
        assertThat(frame.playWhenReady).isTrue()
        assertThat(frame.seeks.size).isEqualTo(seeksWaiting)
        assertThat(engine.state.value.overlayVisible).containsExactly(true)
    }

    @Test
    fun `a paused seek within a gap leaves the frame player in its silence, then seeks it to its picture`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        val frame = overlays().single()
        val lane = schedule.overlays.single()
        val first = lane.entries.indexOfFirst { it is PreviewSchedule.LaneEntry.Play }
        val seeksAtLoad = frame.seeks.size
        // Into the intro, before the frame starts: the keyed player stays where it is in its silence.
        engine.seekTo(lane.entries[first].startUs / 2)
        assertThat(frame.seeks.size).isEqualTo(seeksAtLoad)
        assertThat(frame.playWhenReady).isFalse()
        assertThat(engine.state.value.overlayVisible).containsExactly(false)
        // Onto the photo: the frame is sought there, and held there, paused.
        val p1 = project.mainSlot(ClipId("p1"))!!
        engine.seekTo((p1.startMs + 500) * 1000)
        assertThat(frame.seeks.last().first).isEqualTo(lane.indexAt((p1.startMs + 500) * 1000))
        assertThat(frame.playWhenReady).isFalse()
        assertThat(engine.state.value.overlayVisible).containsExactly(true)
    }

    @Test
    fun `MAIN's surface is drawn hidden from a photo on until the next video's first picture`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        assertThat(engine.state.value.mainSurfaceReady).isFalse()
        main().firstFrame()
        assertThat(engine.state.value.mainSurfaceReady).isTrue()
        // MAIN moves on to the photo: it plays silence there, and its surface keeps the intro's last picture.
        val p1 = project.mainSlot(ClipId("p1"))!!
        main().transitionTo(schedule.mainIndexAt(p1.startMs * 1000))
        assertThat(engine.state.value.mainSurfaceReady).isFalse()
        // On to the next video: still the old picture until this one's first is drawn.
        val v2 = project.mainSlot(ClipId("v2"))!!
        main().transitionTo(schedule.mainIndexAt(v2.startMs * 1000))
        assertThat(engine.state.value.mainSurfaceReady).isFalse()
        main().firstFrame()
        assertThat(engine.state.value.mainSurfaceReady).isTrue()
        // A seek onto the photo hides it again.
        engine.seekTo((p1.startMs + 500) * 1000)
        assertThat(engine.state.value.mainSurfaceReady).isFalse()
    }

    @Test
    fun `an edit that reloads the players keeps showing MAIN's picture until the new player draws`() {
        engine.setMainSurface(TextureView(ApplicationProvider.getApplicationContext()))
        engine.load(schedule, resolver, startUs = 0, play = false)
        main().firstFrame()
        assertThat(engine.state.value.mainSurfaceReady).isTrue()
        // A trim, say: new players, the same surface, which still holds the old player's picture.
        engine.load(schedule, resolver, startUs = 1_000_000, play = false)
        assertThat(engine.state.value.mainSurfaceReady).isTrue()
    }

    @Test
    fun `an edit that reloads the players keeps the held picture's size, so a Rotate draws it turned at its own shape`() {
        engine.setMainSurface(TextureView(ApplicationProvider.getApplicationContext()))
        engine.load(schedule, resolver, startUs = 0, play = false)
        val size = VideoSize(1280, 720)
        main().videoSize(size)
        main().firstFrame()
        // A Rotate, say: new players, the same surface still holding the old player's 1280 x 720 picture.
        engine.load(schedule, resolver, startUs = 0, play = false)
        assertThat(engine.state.value.mainSurfaceReady).isTrue()
        assertThat(engine.state.value.mainVideoSize).isEqualTo(size)
        // The new player's own size replaces it when it reports one.
        main().videoSize(VideoSize(720, 1280))
        assertThat(engine.state.value.mainVideoSize).isEqualTo(VideoSize(720, 1280))
    }

    @Test
    fun `a reload that lands on another video forgets the held picture's size, as it is not that video's`() {
        engine.setMainSurface(TextureView(ApplicationProvider.getApplicationContext()))
        val v2 = project.mainSlot(ClipId("v2"))!!
        val v3 = project.mainSlot(ClipId("v3"))!!
        engine.load(schedule, resolver, startUs = (v3.startMs + 1000) * 1000, play = false)
        main().videoSize(VideoSize(1280, 720))
        main().firstFrame()
        // A delete, say, that leaves the cursor on v2: the surface still holds v3's picture, of another shape.
        engine.load(schedule, resolver, startUs = (v2.startMs + 200) * 1000, play = false)
        assertThat(engine.state.value.mainVideoSize).isNull()
    }

    @Test
    fun `a size not yet reported for the video seeked to is not taken for it`() {
        engine.setMainSurface(TextureView(ApplicationProvider.getApplicationContext()))
        val v2 = project.mainSlot(ClipId("v2"))!!
        val v3 = project.mainSlot(ClipId("v3"))!!
        engine.load(schedule, resolver, startUs = (v2.startMs + 200) * 1000, play = false)
        main().videoSize(VideoSize(1920, 1080))
        main().firstFrame()
        // A tap on v3 right after it: the surface still shows v2, and only v2's size is known.
        engine.seekTo((v3.startMs + 1000) * 1000)
        engine.load(schedule, resolver, startUs = (v3.startMs + 1000) * 1000, play = false)
        assertThat(engine.state.value.mainVideoSize).isNull()
    }

    @Test
    fun `the tail keeps its held picture's size across a reload inside a transition, and only there`() {
        val faded =
            PreviewSchedule.of(
                RenderPlanBuilder(Fixtures.preset).build(project.applyTransitionToAll(Transition(TransitionKind.CROSSFADE, 500))),
            )
        val crossing = faded.tail.first { it.content is PreviewSchedule.MainContent.Video }
        val inside = crossing.startUs + crossing.durationUs / 2
        engine.setMainSurface(TextureView(ApplicationProvider.getApplicationContext()))
        engine.setTailSurface(TextureView(ApplicationProvider.getApplicationContext()))
        engine.load(faded, resolver, startUs = inside, play = false)
        val size = VideoSize(640, 360)
        live().single { it.role == PlayerRole.TAIL }.videoSize(size)
        // A Rotate while paused in the crossfade: the outgoing picture keeps its shape until the new tail draws.
        engine.load(faded, resolver, startUs = inside, play = false)
        assertThat(engine.state.value.tailVideoSize).isEqualTo(size)
        // Out of the transition there is no outgoing picture to hold.
        engine.load(faded, resolver, startUs = crossing.startUs + crossing.durationUs + 1_000_000, play = false)
        assertThat(engine.state.value.tailVideoSize).isNull()
    }

    @Test
    fun `a reload with no picture held on the surface forgets the old size`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        main().videoSize(VideoSize(1280, 720))
        // No surface: nothing is held, so nothing of the old size is kept.
        engine.load(schedule, resolver, startUs = 0, play = false)
        assertThat(engine.state.value.mainSurfaceReady).isFalse()
        assertThat(engine.state.value.mainVideoSize).isNull()
    }

    @Test
    fun `the music is lowered under a video's own sound, as in the export`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        val music = schedule.sounds.indexOfFirst { it.role.name == "MUSIC" }
        val v3 = project.mainSlot(ClipId("v3"))!!
        val p1 = project.mainSlot(ClipId("p1"))!!
        engine.seekTo((p1.startMs + 1500) * 1000)
        engine.pause()
        val underPhoto = sounds()[music].volume
        engine.seekTo((v3.startMs + 3000) * 1000)
        engine.pause()
        val underVideo = sounds()[music].volume
        assertThat(underVideo).isLessThan(underPhoto)
        assertThat(LayeredPreviewEngine.gainOf(schedule.sounds[music].gainDbAt((v3.startMs + 3000) * 1000))).isWithin(1e-4f).of(underVideo)
    }

    @Test
    fun `while playing, the volumes follow a ducking ramp in small steps between syncs`() {
        // cm-voice-ducking: the music's 300 ms attack before v2 (a video with sound) plays as 15 steps, not 3.
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.play()
        idle()
        val music = schedule.sounds.indexOfFirst { it.role.name == "MUSIC" }
        val p1 = project.mainSlot(ClipId("p1"))!!
        val v2 = project.mainSlot(ClipId("v2"))!!
        val index = schedule.mainIndexAt(p1.startMs * 1000)
        val volumes = mutableListOf<Float>()
        val stepMs = LayeredPreviewEngine.VOLUME_TICK_MS
        for (k in 0..15) {
            // MAIN plays on through the photo's last 300 ms, one volume step at a time.
            main().currentMediaItemIndex = index
            main().currentPosition = (v2.startMs - p1.startMs) - 300 + k * stepMs
            scope.advanceTimeBy(stepMs)
            idle()
            volumes += sounds()[music].volume
        }
        val changes = volumes.zipWithNext().count { (a, b) -> a != b }
        assertThat(changes).isAtLeast(12)
        // Each step is small: at most a 20 ms share of the 12 dB ramp, plus one step of slack for the tick's phase.
        val steps = volumes.zipWithNext().map { (a, b) -> kotlin.math.abs(20 * kotlin.math.log10(b.toDouble() / a)) }
        assertThat(steps.max()).isLessThan(2.0 * 12.0 * stepMs / 300 + 1e-3)
        assertThat(volumes.last()).isWithin(1e-3f).of(LayeredPreviewEngine.gainOf(schedule.sounds[music].gainDbAt(v2.startMs * 1000)))
    }

    @Test
    fun `a file that fails while playing pauses and moves on to the next item, and says so`() {
        engine.load(schedule, resolver, startUs = 0, play = true)
        val p1 = project.mainSlot(ClipId("p1"))!!
        engine.seekTo(p1.startMs * 1000)
        val failing = schedule.mainIndexAt(p1.startMs * 1000)
        main().fail()
        assertThat(engine.state.value.unavailable).isEqualTo(1)
        assertThat(main().playWhenReady).isFalse()
        assertThat(sounds().none { it.playWhenReady }).isTrue()
        assertThat(main().seeks.last().first).isEqualTo(failing + 1)
    }

    @Test
    fun `media that can't be found plays as silence and is counted`() {
        val broken =
            MediaResolver { ref ->
                if (ref ==
                    Fixtures.media("v3")
                ) {
                    throw IllegalArgumentException("gone")
                } else {
                    resolver.resolve(ref)
                }
            }
        engine.load(schedule, broken, startUs = 0, play = false)
        assertThat(engine.state.value.unavailable).isEqualTo(1)
        val v3 = schedule.main.indexOfFirst { (it.content as? PreviewSchedule.MainContent.Video)?.media == Fixtures.media("v3") }
        assertThat(main().playlist[v3]).isInstanceOf(Segment.Silence::class.java)
    }

    @Test
    fun `a paused seek puts every follower at its moment and plays none of them, however late its first frame comes`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        val p1 = project.mainSlot(ClipId("p1"))!!
        val at = (p1.startMs + 500) * 1000
        engine.seekTo(at)
        val frame = overlays().single()
        val lane = schedule.overlays.single()
        val i = lane.indexAt(at)
        // Sought to the exact moment, and held there: played to put its picture up, it ran on for as long as the
        // main thread was busy, past the playhead and into its next item (cm-two-pictures-paused).
        assertThat(frame.seeks.last()).isEqualTo(i to (at - lane.entries[i].startUs) / 1000)
        assertThat(live().none { it.playWhenReady }).isTrue()
        val seeks = frame.seeks.size
        scope.advanceTimeBy(3_500)
        frame.firstFrame()
        scope.advanceTimeBy(10_000)
        idle()
        assertThat(live().none { it.playWhenReady }).isTrue()
        assertThat(frame.seeks.size).isEqualTo(seeks)
    }

    @Test
    fun `a keyed frame's surface laid out at another size while paused is drawn again at the playhead once it settles`() {
        val view = TextureView(ApplicationProvider.getApplicationContext())
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.setOverlaySurface(0, view)
        val p1 = project.mainSlot(ClipId("p1"))!!
        val at = (p1.startMs + 500) * 1000
        engine.seekTo(at)
        val frame = overlays().single()
        val lane = schedule.overlays.single()
        val i = lane.indexAt(at)
        val exact = i to (at - lane.entries[i].startUs) / 1000
        val seeks = frame.seeks.size
        // A panel opens and closes: the surface is laid out smaller, then at its size again.
        view.layout(0, 0, 200, 100)
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS / 2)
        view.layout(0, 0, 400, 200)
        idle()
        // Not while the size still changes.
        assertThat(frame.seeks.size).isEqualTo(seeks)
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS + 1)
        idle()
        // Once: a millisecond of its file away, then back to the exact moment (ExoPlayer draws nothing for a seek to
        // where a player already is), and nothing plays.
        assertThat(frame.seeks.drop(seeks)).containsExactly(i to exact.second - 1, exact).inOrder()
        assertThat(live().none { it.playWhenReady }).isTrue()
        // The same size again draws nothing more.
        view.layout(0, 0, 400, 200)
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS + 1)
        idle()
        assertThat(frame.seeks.drop(seeks)).hasSize(2)
    }

    @Test
    fun `a keyed frame resized at the very start of its item steps a millisecond on and back`() {
        val view = TextureView(ApplicationProvider.getApplicationContext())
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.setOverlaySurface(0, view)
        val lane = schedule.overlays.single()
        val i = lane.entries.indexOfFirst { it is PreviewSchedule.LaneEntry.Play }
        engine.seekTo(lane.entries[i].startUs)
        val frame = overlays().single()
        val seeks = frame.seeks.size
        view.layout(0, 0, 200, 100)
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS + 1)
        idle()
        assertThat(frame.seeks.drop(seeks)).containsExactly(i to 1L, i to 0L).inOrder()
    }

    @Test
    fun `a Two pictures row resized while paused is not sought again, its picture is only scaled`() {
        val row = TrackId("side")
        val p1 = project.mainSlot(ClipId("p1"))!!
        val withSide =
            project
                .addSideBySideRow(row)
                .addToTrack(row, Fixtures.video("s1", 3000, pip = PipPlacement.DEFAULT), p1.startMs)
        val sideSchedule = PreviewSchedule.of(RenderPlanBuilder(Fixtures.preset).build(withSide))
        val side =
            sideSchedule.overlays.indexOfFirst { lane ->
                lane.entries.any { it is PreviewSchedule.LaneEntry.Play && it.key == null }
            }
        assertThat(side).isAtLeast(0)
        val view = TextureView(ApplicationProvider.getApplicationContext())
        engine.load(sideSchedule, resolver, startUs = 0, play = false)
        engine.setOverlaySurface(side, view)
        engine.seekTo((p1.startMs + 500) * 1000)
        val player = live().filter { it.role == PlayerRole.OVERLAY && it.key == null }.single()
        val seeks = player.seeks.size
        // A line drag: the part's surface changes size at every step, and rests.
        for (w in 200..240 step 10) {
            view.layout(0, 0, w, 100)
            scope.advanceTimeBy(20)
        }
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS * 3)
        idle()
        assertThat(player.seeks.size).isEqualTo(seeks)
    }

    @Test
    fun `a surface laid out at another size while playing is left to the playing row`() {
        val view = TextureView(ApplicationProvider.getApplicationContext())
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.setOverlaySurface(0, view)
        engine.play()
        val frame = overlays().single()
        val seeks = frame.seeks.size
        view.layout(0, 0, 200, 100)
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS + 1)
        idle()
        assertThat(frame.seeks.size).isEqualTo(seeks)
    }

    @Test
    fun `a new load or release stops watching the old surfaces`() {
        val view = TextureView(ApplicationProvider.getApplicationContext())
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.setOverlaySurface(0, view)
        engine.release()
        // Loaded again with the view not attached again: had release left it watched, its new size would redraw.
        engine.load(schedule, resolver, startUs = 0, play = false)
        val seeks = made.sumOf { it.seeks.size }
        view.layout(0, 0, 200, 100)
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS + 1)
        idle()
        assertThat(made.sumOf { it.seeks.size }).isEqualTo(seeks)
        // A new load, the same view not attached again: its size changes draw nothing either.
        engine.load(schedule, resolver, startUs = 0, play = false)
        engine.setOverlaySurface(0, view)
        engine.load(schedule, resolver, startUs = 0, play = false)
        val reloaded = made.sumOf { it.seeks.size }
        view.layout(0, 0, 300, 150)
        scope.advanceTimeBy(LayeredPreviewEngine.REDRAW_SETTLE_MS + 1)
        idle()
        assertThat(made.sumOf { it.seeks.size }).isEqualTo(reloaded)
    }

    @Test
    fun `surfaces attach to the players, a new load makes new players, and release frees them all`() {
        val view = TextureView(ApplicationProvider.getApplicationContext())
        engine.setMainSurface(view)
        engine.load(schedule, resolver, startUs = 0, play = false)
        assertThat(main().surface).isSameInstanceAs(view)
        val first = made.toList()
        engine.load(schedule, resolver, startUs = 2_000_000, play = false)
        assertThat(first.all { it.released }).isTrue()
        assertThat(main().surface).isSameInstanceAs(view)
        assertThat(engine.state.value.loads).isEqualTo(2)
        engine.release()
        assertThat(made.all { it.released }).isTrue()
    }

    @Test
    fun `the position reported follows MAIN's item and position, at its speed`() {
        engine.load(schedule, resolver, startUs = 0, play = false)
        val v2 = project.mainSlot(ClipId("v2"))!!
        val i = schedule.mainIndexAt(v2.startMs * 1000)
        main().transitionTo(i)
        main().currentPosition = 1000 // 1 s of file at 2x = 0.5 s of video
        assertThat(engine.positionUs).isEqualTo((v2.startMs + 500) * 1000)
    }
}
