package com.itsluminous.clearmovie.ui.editor

import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.media3.common.util.UnstableApi
import com.itsluminous.clearmovie.data.record.VoiceRecorder
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RecordedPiece
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.recordingClips
import com.itsluminous.clearmovie.domain.record.RecordingSync
import com.itsluminous.clearmovie.domain.record.RecordingTake
import com.itsluminous.clearmovie.render.preview.LayeredPreviewEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** What the recording panel shows while a voice is recorded (cm-record-voice). */
sealed interface RecordingUi {
    /** Where on the video the recording starts. */
    val startMs: Long

    /** The microphone is on; the picture starts in [secondsLeft]. */
    data class Countdown(
        override val startMs: Long,
        val secondsLeft: Int,
    ) : RecordingUi

    /**
     * Recording: [elapsedMs] of video gone by since the start, [leftMs] of
     * video left to speak over. [mode] says whether the voice is recorded
     * (cm-record-pauses); [ready] is false for the moment the picture or the
     * microphone takes to start, when the pauses wait.
     */
    data class Recording(
        override val startMs: Long,
        val elapsedMs: Long,
        val leftMs: Long,
        val mode: RecordingTake.Mode = RecordingTake.Mode.VOICE,
        val ready: Boolean = true,
        /** Resume voice or Resume: the microphone is being opened, and records once it is on. */
        val starting: Boolean = false,
    ) : RecordingUi

    /** Stopped: the file is being finished and put on the timeline. */
    data class Saving(
        override val startMs: Long,
    ) : RecordingUi
}

/** How a recording ended, when the editor has something to say about it. */
enum class RecordingNote {
    /** It went on the timeline; a call or leaving the app stopped it first. */
    KEPT_AFTER_INTERRUPTION,

    /** Too short to keep (Stop straight away). */
    TOO_SHORT,

    /** The microphone could not be opened (another app is using it). */
    NO_MICROPHONE,

    /** The file could not be written (the phone is full, say). */
    FAILED,

    /** The playhead is at the very end: there is no video left to speak over. */
    NO_ROOM,
}

/**
 * Records a voice over the video (cm-record-voice): the microphone opens and
 * a short countdown shows, then the preview plays from the playhead, with
 * its own sound off so it never goes back into the microphone, and what is
 * said is recorded. The recording is lined up with the picture
 * ([RecordingSync]): it starts with what was said as the first picture
 * showed. It ends at Stop, at the end of the video, when the preview stops
 * or is moved, or when the microphone is taken (a call), and what was
 * recorded is kept and put on a voice row at the playhead as one undo step
 * ([place]). Cancel keeps nothing. Lives in the editor's view model, so a
 * rotation keeps recording. Main thread only.
 *
 * Two pauses (cm-record-pauses, [RecordingTake]): Pause voice lets go of the
 * microphone while the video plays on, and Resume voice records a new item
 * from where the picture is then, so the voice row has separate items, not
 * one with a long silence; Pause both stops the microphone and the video,
 * and Resume carries the same item on from where it was held, lined up. All
 * the items of one recording go in as one undo step.
 */
@OptIn(UnstableApi::class)
internal class VoiceRecordingController(
    private val scope: CoroutineScope,
    private val engine: LayeredPreviewEngine,
    private val recordings: VoiceRecordings,
    private val projectId: ProjectId,
    /** Puts the recording's clips on the timeline (row, or null for the first free voice row) as one change; false when refused. */
    private val place: (List<AudioClip>, TrackId?) -> Boolean,
    /** The clips that went in, in the order they were said. */
    private val onPlaced: (List<ClipId>) -> Unit,
    private val onNote: (RecordingNote) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val stateFlow = MutableStateFlow<RecordingUi?>(null)
    val state: StateFlow<RecordingUi?> = stateFlow.asStateFlow()

    val active: Boolean get() = stateFlow.value != null

    init {
        // Tests only: each state the panel shows, without waiting for the screen (a slow emulator's Compose may not idle).
        onState?.let { hook -> scope.launch { state.collect { hook(it) } } }
    }

    /** One voice item being recorded: its file, its recorder, and where on the video it starts. */
    private class Item(
        val pending: VoiceRecordings.Pending,
        val recorder: VoiceRecorder,
        var startUs: Long,
    ) {
        /** When its sound started (the picture seen moving, or the microphone capturing); null until then. */
        var soundNs: Long? = null

        /** The voice it holds so far, for "too short" (the time its microphone recorded while the picture moved). */
        var voicedNs = 0L

        /** Its file being finished, once Pause voice ended it. */
        var finished: Deferred<VoiceRecorder.Result>? = null

        /** Held by Pause both and resumed: its sound goes on once the picture is seen moving again. */
        var continuing = false
    }

    private var job: Job? = null
    private var take: RecordingTake? = null
    private val items = mutableListOf<Item>()

    /** The item recorded now, or held by Pause both; null while the voice is paused. */
    private var current: Item? = null

    /** A microphone being opened for Resume voice or Resume, and the item it is for when that is a new one. */
    private var opening: Job? = null
    private var openingItem: Item? = null
    private var row: TrackId? = null
    private var durationUs = 0L
    private val samples = mutableListOf<RecordingSync.Sample>()

    /** When the voice last started on the picture's clock (for [Item.voicedNs]). */
    private var voiceFromNs: Long? = null

    /** When Play was asked for: the start used if the picture never shows moving (a part that can't be played). */
    private var playAskedNs: Long? = null

    /** Starts a recording from [atMs] of the video, for voice row [row] (null: the first free one). */
    fun start(
        row: TrackId?,
        atMs: Long,
    ) {
        if (active) return
        val schedule = engine.schedule ?: return
        engine.pause()
        durationUs = schedule.durationUs
        val startUs = (atMs * 1000).coerceIn(0, durationUs)
        if (durationUs - startUs < MIN_ROOM_US) {
            onNote(RecordingNote.NO_ROOM)
            return
        }
        this.row = row
        samples.clear()
        playAskedNs = null
        voiceFromNs = null
        val t = RecordingTake(startUs)
        take = t
        val startMs = startUs / 1000
        val first = newItem(startUs)
        items.clear()
        items += first
        current = first
        stateFlow.value = RecordingUi.Countdown(startMs, COUNTDOWN_S)
        job =
            scope.launch {
                // The microphone opens with the countdown on screen, and is warm when the picture moves.
                val opened = withContext(Dispatchers.IO) { first.recorder.start() }
                if (!opened) {
                    if (take === t) {
                        take = null
                        items.clear()
                        current = null
                        stateFlow.value = null
                        withContext(Dispatchers.IO + NonCancellable) { recordings.discard(first.pending) }
                        onNote(RecordingNote.NO_MICROPHONE)
                    }
                    return@launch
                }
                engine.seekTo(startUs)
                for (s in COUNTDOWN_S downTo 1) {
                    stateFlow.value = RecordingUi.Countdown(startMs, s)
                    delay(SECOND_MS)
                }
                play()
                var shown = 0L
                while (isActive) {
                    val now = nanoTime()
                    if (t.mode == RecordingTake.Mode.PAUSED) {
                        // Held by Pause both: nothing moves, and nothing ends it but the user (or leaving the app).
                        onSample?.invoke(now, engine.positionUs)
                        delay(TICK_MS)
                        continue
                    }
                    val sample = RecordingSync.Sample(now, engine.positionUs)
                    onSample?.invoke(sample.wallNs, sample.positionUs)
                    if (t.run == null) {
                        // Only readings after the picture moved count, and a dozen are enough.
                        if (sample.positionUs >= t.runFromUs + RecordingSync.MIN_MOVE_US) samples += sample
                        if (samples.size >= SYNC_SAMPLES) RecordingSync.playbackStartNs(samples, t.runFromUs)?.let(::moved)
                    }
                    if (now - shown >= SHOW_EVERY_NS || (t.run != null && !shownReady)) {
                        shown = now
                        publish(sample.positionUs)
                    }
                    // A call or another app taking the sound pauses the preview (cm-call-preview-freeze): cut off, not ended.
                    val cut = engine.pausedBySystem
                    val ended = sample.positionUs >= durationUs - END_SLACK_US || !engine.isPlaying
                    val run = t.run
                    // Counted as already behind by what earlier runs fell behind before Pause both (a held item keeps it).
                    val moved = run != null && RecordingSync.leftTheRecording(sample, run.startNs, run.startUs + t.behindUs)
                    val micTaken = t.mode == RecordingTake.Mode.VOICE && current?.recorder?.interrupted == true
                    if (ended || moved || micTaken) {
                        end(keep = true, interrupted = micTaken || cut || (moved && !ended), atNs = now)
                        return@launch
                    }
                    delay(if (run == null) SAMPLE_MS else TICK_MS)
                }
            }
    }

    /** Whether the panel was last shown with its pauses ready. */
    private var shownReady = false

    /** Pause voice: the microphone stops, the video plays on; the item said so far ends here. */
    fun pauseVoice() {
        val t = take ?: return
        val item = current ?: return
        if (opening != null || stateFlow.value !is RecordingUi.Recording) return
        val now = nanoTime()
        // The item ends where its voice reaches, so the next one, at the picture then, never starts over it.
        if (!t.pauseVoice(now, RecordingTake.voiceAtUs(item.startUs, item.voicedNs, voiceFromNs, now))) return
        current = null
        voiceStopped(item, now)
        item.finished = scope.async(Dispatchers.IO + NonCancellable) { item.recorder.finish(now) }
        publish(engine.positionUs)
    }

    /** Resume voice: a new item is recorded from where the picture is once the microphone is on. */
    fun resumeVoice() {
        val t = take ?: return
        if (t.mode != RecordingTake.Mode.VIDEO_ONLY || t.run == null || opening != null || stateFlow.value !is RecordingUi.Recording) return
        // A call that paused the preview a moment ago ends the recording; no microphone is opened for it.
        if (engine.pausedBySystem) return end(keep = true, interrupted = true, atNs = nanoTime())
        val item = newItem(t.runFromUs)
        // The item Pause voice ended lets go of its microphone first, so two are never open at once.
        val before = items.lastOrNull()?.recorder
        openingItem = item
        openWhile {
            val opened =
                withContext(Dispatchers.IO) {
                    before?.awaitMicOff()
                    item.recorder.start()
                }
            if (openingItem !== item) return@openWhile
            openingItem = null
            opening = null
            val now = nanoTime()
            // Where the picture is now, read now: a hold-up while the voice was off counts, and readings taken
            // before a busy moment would put it too far on.
            val picture = engine.positionUs
            val at = if (opened && take === t) t.resumeVoice(now, picture) else null
            if (at == null) {
                discard(item)
                if (!opened) onNote(RecordingNote.NO_MICROPHONE)
            } else {
                // Lined up from the moment the microphone was on: where the picture was then.
                item.startUs = at
                item.soundNs = now
                item.recorder.startAt(now)
                voiceFromNs = now
                items += item
                current = item
            }
            publish(engine.positionUs)
        }
        publish(engine.positionUs)
    }

    /** Pause both: the microphone and the video stop; Resume carries the item on from here. */
    fun pauseBoth() {
        val t = take ?: return
        if (!t.canPause || opening != null || stateFlow.value !is RecordingUi.Recording) return
        val now = nanoTime()
        // A call that paused the preview a moment ago ends the recording, as it would have at the next reading.
        if (engine.pausedBySystem) return end(keep = true, interrupted = true, atNs = now)
        engine.pause()
        var heldUs = engine.positionUs
        val item = current
        val r = t.run
        val voiceUs =
            if (t.mode == RecordingTake.Mode.VOICE && item != null && r != null) {
                RecordingTake.voiceAtUs(item.startUs, item.voicedNs, voiceFromNs, now)
            } else {
                null
            }
        if (voiceUs != null && r != null) {
            // The picture is held where the voice is: a preview that fell behind (or ran ahead of) the voice is
            // moved there, so nothing said is cut off and what is said after Resume lines up with its picture.
            // Within this run, as the take holds it.
            val target = voiceUs.coerceIn(r.startUs, (durationUs - END_SLACK_US).coerceAtLeast(r.startUs))
            if (abs(target - heldUs) > ALIGN_SLACK_US) {
                engine.seekTo(target)
                heldUs = target
            }
        }
        // Cut at the tap, never before the item's sound started.
        val cutNs = t.pauseBoth(heldUs, now, voiceUs)?.let { cut -> item?.soundNs?.let { maxOf(cut, it) } ?: cut }
        if (cutNs != null && item != null) {
            item.recorder.pauseAt(cutNs)
            voiceStopped(item, cutNs)
        }
        samples.clear()
        publish(heldUs)
    }

    /**
     * Resume after Pause both: what ran before runs again. The held item's microphone opens again,
     * then the video plays on and the item carries on, lined up; with the voice paused before,
     * the video plays on and the microphone stays off, as the user had it.
     */
    fun resume() {
        val t = take ?: return
        if (t.mode != RecordingTake.Mode.PAUSED || opening != null || stateFlow.value !is RecordingUi.Recording) return
        val held = current
        if (held == null) {
            t.resume()
            play()
            publish(t.runFromUs)
            return
        }
        openWhile {
            val opened = withContext(Dispatchers.IO) { held.recorder.resume() }
            if (take !== t || t.mode != RecordingTake.Mode.PAUSED) return@openWhile
            opening = null
            held.continuing = true
            if (!opened) {
                held.continuing = false
                if (held.recorder.ended) {
                    // The recording ended on its own while held (the microphone was taken): keep what it has.
                    end(keep = true, interrupted = true, atNs = nanoTime())
                } else {
                    // The microphone is taken: still paused, so Resume (or Stop) can be tried again.
                    onNote(RecordingNote.NO_MICROPHONE)
                    publish(t.runFromUs)
                }
                return@openWhile
            }
            t.resume()
            play()
            publish(t.runFromUs)
        }
        publish(t.runFromUs)
    }

    /** Stop: keeps what was recorded. */
    fun stop(interrupted: Boolean = false) = end(keep = true, interrupted = interrupted, atNs = nanoTime())

    /** Cancel: keeps nothing. */
    fun cancel() = end(keep = false, interrupted = false, atNs = nanoTime())

    /** The view model is going: a recording still running is dropped, off the main thread. */
    fun release() {
        if (take == null) return
        val all = items.toList() + listOfNotNull(openingItem)
        take = null
        items.clear()
        current = null
        openingItem = null
        opening?.cancel()
        opening = null
        job?.cancel()
        Thread {
            for (item in all) {
                item.recorder.cancel()
                recordings.discard(item.pending)
            }
        }.start()
    }

    /**
     * Runs [block], which opens a microphone, as the job [opening] holds, put there before it
     * starts. The block starts at once on the main thread, and `withContext` returns without
     * suspending when the main thread was held up past the moment its work finished; the block
     * can then end, and clear [opening], before `launch` even returns. Set after that, [opening]
     * would never be cleared and the pauses would stay off for the rest of the recording (seen on
     * CI's Android 10 emulator). However the block ends, [opening] is cleared if it is still this job.
     */
    private fun openWhile(block: suspend CoroutineScope.() -> Unit) {
        lateinit var job: Job
        job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    block()
                } finally {
                    if (opening === job) opening = null
                }
            }
        opening = job
        job.start()
    }

    private fun newItem(startUs: Long): Item {
        val p = recordings.newRecording(projectId)
        return Item(p, recordings.recorder(p), startUs)
    }

    /** Plays the preview for the next run, without its sound; the loop then sees when the picture moves. */
    private fun play() {
        samples.clear()
        engine.monitorGain = 0f
        val now = nanoTime()
        playAskedNs = now
        // Until the picture is seen moving, the voice counts from Play (for "too short").
        if (take?.mode == RecordingTake.Mode.VOICE) voiceFromNs = now
        engine.play()
    }

    /** The picture was seen moving from where the run started, at [startNs]: the item's sound starts or goes on then. */
    private fun moved(startNs: Long) {
        val t = take ?: return
        val item = current
        when (t.moved(startNs)) {
            RecordingTake.Sound.BEGINS -> {
                item?.soundNs = startNs
                item?.recorder?.startAt(startNs)
                voiceFromNs = startNs
            }

            RecordingTake.Sound.CONTINUES -> {
                item?.recorder?.continueAt(startNs)
                item?.continuing = false
                voiceFromNs = startNs
            }

            null -> {
                Unit
            }
        }
    }

    private fun voiceStopped(
        item: Item,
        atNs: Long,
    ) {
        voiceFromNs?.let { item.voicedNs += (atNs - it).coerceAtLeast(0) }
        voiceFromNs = null
    }

    private fun discard(item: Item) {
        scope.launch(Dispatchers.IO + NonCancellable) {
            item.recorder.cancel()
            recordings.discard(item.pending)
        }
    }

    /** Shows the panel with the picture at [positionUs]. */
    private fun publish(positionUs: Long) {
        val t = take ?: return
        if (stateFlow.value !is RecordingUi.Recording && stateFlow.value !is RecordingUi.Countdown) return
        val at = (if (t.mode == RecordingTake.Mode.PAUSED) t.runFromUs else positionUs).coerceIn(t.startUs, durationUs)
        val ready = opening == null && (t.run != null || t.mode == RecordingTake.Mode.PAUSED)
        shownReady = ready
        // While a microphone opens (Resume voice, Resume) the panel says so, then Recording once it is on.
        val starting = opening != null
        val mode = if (starting) RecordingTake.Mode.VOICE else t.mode
        // Both from the picture's time, so they add up to what the playback strip shows.
        stateFlow.value =
            RecordingUi.Recording(t.startUs / 1000, (at - t.startUs) / 1000, (durationUs - at) / 1000, mode, ready, starting)
    }

    private fun end(
        keep: Boolean,
        interrupted: Boolean,
        atNs: Long,
    ) {
        val now = stateFlow.value ?: return
        if (now is RecordingUi.Saving) return
        val t = take ?: return
        job?.cancel()
        job = null
        opening?.cancel()
        opening = null
        openingItem?.let(::discard)
        openingItem = null
        engine.pause()
        engine.monitorGain = 1f
        val all = items.toList()
        val last = current
        take = null
        items.clear()
        current = null
        if (last != null && t.mode == RecordingTake.Mode.VOICE) voiceStopped(last, atNs)
        // The picture's start; if it never showed moving, when Play was asked for (kept, lined up as well as can be).
        val fallback = RecordingSync.playbackStartNs(samples, t.runFromUs) ?: playAskedNs
        // A held item resumed whose picture was never seen moving again goes on from then too, as a first one would.
        if (last != null && last.continuing && fallback != null) last.recorder.continueAt(fallback)
        // Ended now: a microphone being opened for a held item is never handed over (it would record after Stop).
        // Only once its sound has a start, so the end cannot reach the recorder before the start does.
        if (last?.soundNs != null) last.recorder.endAt(atNs)
        val startMs = now.startMs
        val first = all.firstOrNull()
        if (!keep || now is RecordingUi.Countdown || first == null || (first.soundNs == null && fallback == null)) {
            // Nothing to keep: cancelled, or stopped in the countdown.
            stateFlow.value = null
            engine.seekTo(t.startUs)
            for (item in all) {
                scope.launch(Dispatchers.IO + NonCancellable) {
                    item.finished?.await()
                    item.recorder.cancel()
                    recordings.discard(item.pending)
                }
            }
            return
        }
        stateFlow.value = RecordingUi.Saving(startMs)
        val savingNs = nanoTime()
        scope.launch {
            val pieces = mutableListOf<RecordedPiece>()
            val kept = mutableListOf<Item>()
            var lost = false
            for (item in all) {
                val finished = item.finished
                val result =
                    withContext(Dispatchers.IO + NonCancellable) {
                        finished?.await() ?: item.recorder.finish(atNs, item.soundNs ?: fallback)
                    }
                val ok = result.ok && withContext(Dispatchers.IO + NonCancellable) { recordings.keep(item.pending) }
                if (ok) {
                    pieces += RecordedPiece(item.pending.ref, item.startUs / 1000, result.durationMs)
                    kept += item
                } else {
                    if (item.voicedNs >= TOO_SHORT_MS * 1_000_000) lost = true
                    withContext(Dispatchers.IO + NonCancellable) { recordings.discard(item.pending) }
                }
            }
            val clips = recordingClips(pieces, durationUs / 1000)
            val placed = clips.isNotEmpty() && place(clips, row)
            // An item left out (too short to play), or all of them when the change was refused, is not kept.
            val used = if (placed) clips.map { it.media }.toSet() else emptySet()
            for (item in kept) {
                if (item.pending.ref !in used) withContext(Dispatchers.IO + NonCancellable) { recordings.discard(item.pending) }
            }
            // A refused placement has been said already ("That can't be done"): nothing more to add.
            val refused = clips.isNotEmpty() && !placed
            // Stop to on the timeline (cm-voice-progress): the panel shows Saving meanwhile.
            Log.i(TAG, "Recording saved in ${(nanoTime() - savingNs) / 1_000_000} ms: ${clips.size} of ${all.size} items")
            stateFlow.value = null
            engine.seekTo(t.startUs)
            when {
                placed -> {
                    onPlaced(clips.map { it.id })
                    if (interrupted) onNote(RecordingNote.KEPT_AFTER_INTERRUPTION)
                    // An item that could not be saved is said too, after the others went in.
                    if (lost) onNote(RecordingNote.FAILED)
                }

                refused -> {
                    Unit
                }

                // Nothing long enough to play, and nothing lost: too short, rather than failed.
                !lost -> {
                    onNote(RecordingNote.TOO_SHORT)
                }

                else -> {
                    onNote(RecordingNote.FAILED)
                }
            }
        }
    }

    companion object {
        private const val TAG = "VoiceRecording"

        /** Tests only: each reading of the preview while recording (the moment, and the video's time then). */
        @VisibleForTesting
        @Volatile
        var onSample: ((wallNs: Long, positionUs: Long) -> Unit)? = null

        /** Tests only: each state of the recording panel, for a controller made while it is set. */
        @VisibleForTesting
        @Volatile
        var onState: ((RecordingUi?) -> Unit)? = null

        const val COUNTDOWN_S = 3
        private const val SECOND_MS = 1000L

        /** Less video than this after the playhead is too little to record over. */
        const val MIN_ROOM_US = 1_000_000L

        /** An item that could not be saved after this much voice is said to have failed, not to be too short. */
        private const val TOO_SHORT_MS = 500L

        /** The video counts as ended this close to its end (the last frame). */
        private const val END_SLACK_US = 40_000L

        /** Moving samples taken before the picture's start is worked out. */
        private const val SYNC_SAMPLES = 12

        /** How often the preview is read while the start is worked out, and after. */
        private const val SAMPLE_MS = 8L
        private const val TICK_MS = 50L
        private const val SHOW_EVERY_NS = 200_000_000L

        /** At Pause both the held picture is moved to where the voice is when they are further apart than this (a frame). */
        private const val ALIGN_SLACK_US = 20_000L
    }
}
