package com.itsluminous.clearmovie.data.record

import android.util.Log
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.record.OtherAppTake
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the clips of a Record from another app session go: the video, its voice row, and where on it the session started. */
data class OtherAppTarget(
    val projectId: ProjectId,
    val row: TrackId?,
    val atMs: Long,
)

/** What the floating button and the notification show (cm-record-other-app). */
sealed interface OtherAppState {
    /** No session: nothing can be recorded. */
    data object Off : OtherAppState

    /** A session is on and waits for Record. */
    data class Ready(
        val target: OtherAppTarget,
    ) : OtherAppState

    /** Recording since [sinceMs] on the elapsed-time clock (`SystemClock.elapsedRealtime`). */
    data class Recording(
        val target: OtherAppTarget,
        val sinceMs: Long,
    ) : OtherAppState

    /** Stopped: the clip is being finished. */
    data class Saving(
        val target: OtherAppTarget,
    ) : OtherAppState
}

/** How one clip of a session came out, for the editor of [target]'s video. */
sealed interface OtherAppClip {
    val target: OtherAppTarget

    /** A clip with sound: [ref] is its finished file in the video's folder, [durationMs] how long it plays. */
    data class Saved(
        override val target: OtherAppTarget,
        val ref: MediaRef.Copied,
        val durationMs: Long,
    ) : OtherAppClip

    /** It heard nothing (the sound playing may not be recorded): no file is kept. */
    data class Silent(
        override val target: OtherAppTarget,
    ) : OtherAppClip

    /** Stopped straight away: nothing to keep. */
    data class TooShort(
        override val target: OtherAppTarget,
    ) : OtherAppClip

    /** Android would not start the capture, or the file could not be written. */
    data class Failed(
        override val target: OtherAppTarget,
    ) : OtherAppClip
}

/**
 * Record from another app (cm-record-other-app): one session, the time
 * between the user agreeing to Android's screen-share question and its end,
 * with any number of Record / Stop clips. Each clip is recorded as Record
 * voice records the microphone ([VoiceRecorder], AAC in M4A, in the video's
 * own folder) from a [MicSource] the session's foreground service makes
 * ([PlaybackCaptureMic]). Nothing records without a session, and a session
 * starts only from the editor's own request ([prepare]) and the user's
 * consent ([begin]). Main thread only.
 */
class OtherAppRecorder(
    private val recordings: VoiceRecordings,
    private val scope: CoroutineScope,
    private val elapsedMs: () -> Long,
) {
    private val stateFlow = MutableStateFlow<OtherAppState>(OtherAppState.Off)
    val state: StateFlow<OtherAppState> = stateFlow.asStateFlow()

    private val clipChannel = Channel<OtherAppClip>(Channel.UNLIMITED)

    /** Each clip's outcome, in order, for the editor to put on the timeline. One collector: the editor. */
    val clips: Flow<OtherAppClip> = clipChannel.receiveAsFlow()

    private val heardFlow = MutableSharedFlow<OtherAppClip>(extraBufferCapacity = 8)

    /** The same outcomes as they happen, for the session's own word on the spot (a clip that heard nothing). */
    val heard: SharedFlow<OtherAppClip> = heardFlow.asSharedFlow()

    private val unplacedFlow = MutableStateFlow(0)

    /** Clips sent that the editor has not taken yet ([placed]): Back waits for them, so none is lost. */
    val unplaced: StateFlow<Int> = unplacedFlow.asStateFlow()

    private fun send(clip: OtherAppClip) {
        unplacedFlow.value += 1
        clipChannel.trySend(clip)
        heardFlow.tryEmit(clip)
    }

    /** The editor has dealt with one clip from [clips]. */
    fun placed() {
        if (unplacedFlow.value > 0) unplacedFlow.value -= 1
    }

    private val startsFlow = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)

    /** Each session's start: true once it is Ready, false when Android gave none. Collect before starting the service. */
    val starts: SharedFlow<Boolean> = startsFlow.asSharedFlow()

    /** The editor asked for a session and Android's question is showing: where its clips go. */
    private var prepared: OtherAppTarget? = null
    private var mics: (() -> CaptureSource)? = null

    /** One clip: its file and recorder are made, and the capture opened, off the main thread ([open]). */
    private class Take {
        /** The tap on Record, on the monotonic clock. */
        val tapNs = System.nanoTime()
        var pending: VoiceRecordings.Pending? = null
        var recorder: VoiceRecorder? = null
        var mic: CaptureSource? = null

        /** When the capture opened, on the monotonic clock; 0 until then. */
        var openedNs = 0L
        lateinit var open: Job
    }

    private var take: Take? = null

    /** Called when the clip being saved is done: the session's end waits for it. */
    private val afterSave = mutableListOf<() -> Unit>()

    val active: Boolean get() = stateFlow.value != OtherAppState.Off

    /** Whether the session (or the one being asked for) puts its clips on video [id]. */
    fun targetsProject(id: ProjectId): Boolean =
        when (val s = stateFlow.value) {
            is OtherAppState.Ready -> s.target.projectId == id
            is OtherAppState.Recording -> s.target.projectId == id
            is OtherAppState.Saving -> s.target.projectId == id
            OtherAppState.Off -> prepared?.projectId == id
        }

    /** The editor is about to ask Android for a session for [target]. */
    fun prepare(target: OtherAppTarget) {
        if (active) return
        prepared = target
    }

    /** The user said no to Android's question (or it could not be shown, or never started): nothing was started. */
    fun unprepare() {
        if (!active) prepared = null
    }

    /** Android gave no screen-share session after the user agreed (a refused service start, say). */
    fun startFailed() {
        if (active) return
        prepared = null
        startsFlow.tryEmit(false)
    }

    /**
     * The session's service has its screen-share session: clips can be
     * recorded from [sources]. False (and nothing changes) when the editor
     * did not ask for one.
     */
    fun begin(sources: () -> CaptureSource): Boolean {
        val target = prepared ?: return false
        if (active) return false
        prepared = null
        mics = sources
        stateFlow.value = OtherAppState.Ready(target)
        startsFlow.tryEmit(true)
        Log.i(TAG, "Session started")
        return true
    }

    /** Record: a new clip starts now. */
    fun record() {
        val ready = stateFlow.value as? OtherAppState.Ready ?: return
        val sources = mics ?: return
        val target = ready.target
        val t = Take()
        take = t
        stateFlow.value = OtherAppState.Recording(target, elapsedMs())
        t.open =
            scope.launch {
                val opened =
                    withContext(Dispatchers.IO + NonCancellable) {
                        val pending = recordings.newRecording(target.projectId)
                        val mic = sources()
                        val recorder = VoiceRecorder(mic, pending.part)
                        t.pending = pending
                        t.mic = mic
                        t.recorder = recorder
                        recorder.start().also { if (it) t.openedNs = System.nanoTime() }
                    }
                if (!opened) {
                    if (take === t) {
                        take = null
                        if (stateFlow.value is OtherAppState.Recording) stateFlow.value = OtherAppState.Ready(target)
                    }
                    withContext(Dispatchers.IO + NonCancellable) { t.pending?.let(recordings::discard) }
                    // The one outcome of this take ([stop] sends none for it).
                    send(OtherAppClip.Failed(target))
                    return@launch
                }
                // The clip starts with what plays once the capture is open (a Stop meanwhile ends it at once).
                t.recorder?.startAt(t.openedNs)
            }
    }

    /** Stop: the clip is finished and handed to the editor; the session goes on. */
    fun stop() {
        val recording = stateFlow.value as? OtherAppState.Recording ?: return
        val t = take ?: return
        take = null
        val target = recording.target
        val stopNs = System.nanoTime()
        stateFlow.value = OtherAppState.Saving(target)
        scope.launch {
            // The capture opens first, so a Stop straight after Record never leaves one open or a file behind.
            t.open.join()
            val recorder = t.recorder
            val pending = t.pending
            val mic = t.mic
            if (t.openedNs == 0L || recorder == null || pending == null || mic == null) {
                // It did not open: [record] said so already.
                afterSaved(target)
                return@launch
            }
            var loudest = 0
            val clip =
                withContext(Dispatchers.IO + NonCancellable) {
                    val result = recorder.finish(maxOf(stopNs, t.openedNs))
                    loudest = mic.loudest
                    when (OtherAppTake.outcome(result.ok, stopNs - t.tapNs, stopNs - t.openedNs, loudest)) {
                        OtherAppTake.Outcome.TOO_SHORT -> {
                            recordings.discard(pending)
                            OtherAppClip.TooShort(target)
                        }

                        OtherAppTake.Outcome.SILENT -> {
                            recordings.discard(pending)
                            OtherAppClip.Silent(target)
                        }

                        OtherAppTake.Outcome.SAVE -> {
                            if (recordings.keep(pending)) {
                                OtherAppClip.Saved(target, pending.ref, result.durationMs)
                            } else {
                                OtherAppClip.Failed(target)
                            }
                        }

                        OtherAppTake.Outcome.FAILED -> {
                            recordings.discard(pending)
                            OtherAppClip.Failed(target)
                        }
                    }
                }
            // The level only (never the sound): what tells a clip that heard nothing.
            Log.i(TAG, "Clip: ${clip.javaClass.simpleName}, loudest sample $loudest of 32768")
            send(clip)
            afterSaved(target)
        }
    }

    private fun afterSaved(target: OtherAppTarget) {
        if (stateFlow.value is OtherAppState.Saving) stateFlow.value = OtherAppState.Ready(target)
        val waiting = afterSave.toList()
        afterSave.clear()
        waiting.forEach { it() }
    }

    /**
     * Ends the session (Stop on the notification's End, ClearMovie coming
     * back, the screen locking, Android ending the share): a clip being
     * recorded is kept as if Stop was tapped, then [onDone] runs, so the
     * caller lets go of the screen-share session only once nothing reads it.
     */
    fun end(onDone: () -> Unit = {}) {
        prepared = null
        when (stateFlow.value) {
            is OtherAppState.Recording -> {
                afterSave += { finishEnd(onDone) }
                stop()
            }

            is OtherAppState.Saving -> {
                afterSave += { finishEnd(onDone) }
            }

            else -> {
                finishEnd(onDone)
            }
        }
    }

    private fun finishEnd(onDone: () -> Unit) {
        if (stateFlow.value != OtherAppState.Off) Log.i(TAG, "Session ended")
        mics = null
        stateFlow.value = OtherAppState.Off
        onDone()
    }

    private companion object {
        const val TAG = "OtherAppRecorder"
    }
}
