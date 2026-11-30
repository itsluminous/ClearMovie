package com.itsluminous.clearmovie.data.voice

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.settings.GeminiAccess
import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.random.Random

/**
 * Google Gemini's voices as a [VoiceSource] (cm-voice-gemini): offered only once the user has
 * agreed, in Settings, to send the words of a Gemini voice item to Google, and saved their own key
 * ([access]). A voice item goes to Google in as few requests as the API allows ([GeminiBatches],
 * cm-gemini-rate-limit): its phrases joined, with a long pause between them, and the sound cut
 * back into phrases at those pauses; a request whose pauses cannot be told apart is asked for
 * again in two halves, and so on down to single phrases. Each phrase's sound is kept for the job, sped up on the phone when it
 * must fit before the next phrase, then the phrases are fitted and written as every source's are
 * ([SpokenVoices]), so loudness and ducking treat them the same. Google's per-minute limit (or a
 * busy server) is waited out, as long as Google asks within [MAX_WAIT_MS] and the job has waited
 * less than [MAX_JOB_WAIT_MS] in all, with the time left shown ([VoiceWaits]); a used-up day, and any other failure, ends the job with its reason, for a
 * plain message and Try again. Stop, or Gemini voices turned off or the key removed, ends a
 * request or a wait at once, and no further request is sent. Only the time and length of a job
 * are logged: never its words or the key. Finding a recording's words still needs the voice
 * pack's recognizer, on the phone.
 */
class GeminiVoiceSource(
    private val access: GeminiAccess,
    private val speech: () -> GeminiSpeech,
    private val recordings: VoiceRecordings,
    /** Waits between tries (tests do not wait). */
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    /** Up to a second added to each wait, so phones do not all try again at once (tests: none). */
    private val jitter: () -> Long = { Random.nextLong(JITTER_MS) },
) : VoiceSource {
    override val kind: VoiceChoice.Source get() = VoiceChoice.Source.GEMINI

    /**
     * Each time Gemini voices become ready or stop being ready (on with a key saved). The first state
     * read counts as a change when it was not known yet as listening started, so a list made before
     * it was read is made again.
     */
    override val changes: Flow<Unit>
        get() =
            flow {
                var last = access.state.value?.ready
                access.state.filterNotNull().collect { s ->
                    if (s.ready != last) {
                        last = s.ready
                        emit(Unit)
                    }
                }
            }

    override fun voices(): List<VoiceChoice>? {
        val state = access.state.value ?: return null
        return if (state.ready) GeminiVoice.entries else emptyList()
    }

    /** Whether a request may go to Google now: Gemini voices on, a key saved. Waits briefly while not read yet. */
    private fun ready(): Boolean {
        val now = access.state.value ?: runBlocking { withTimeoutOrNull(READ_WAIT_MS) { access.state.filterNotNull().first() } }
        return now?.ready == true
    }

    /** Why nothing may be sent now: turned off, or the key removed. */
    private fun notReady(): VoiceFailure =
        VoiceFailure(if (access.state.value?.on == true) VoiceFailure.Reason.GEMINI_NO_KEY else VoiceFailure.Reason.GEMINI_OFF)

    override fun speak(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice =
        synchronized(this) {
            val gemini = requireNotNull(voice as? GeminiVoice) { "not a Gemini voice" }
            val said = phrases.filter { it.text.isNotBlank() }
            if (said.isEmpty()) throw VoiceFailure(VoiceFailure.Reason.NO_WORDS)
            if ((lengthMs ?: 0) > PackVoiceTools.MAX_MS) throw VoiceFailure(VoiceFailure.Reason.TOO_LONG)
            if (!ready()) throw notReady()
            progress(Float.NaN)
            val key = access.key() ?: throw notReady()
            val start = System.nanoTime()
            waitedMs = 0
            val client = speech()
            progress(0f)
            val texts = said.map { it.text }
            val batches = GeminiBatches.of(texts)
            // Requests sent, and requests whose pauses could not be told apart: logged, so a phone shows how many were needed.
            var sent = 0
            var unsplit = 0
            val phraseVoice =
                object : PhraseVoice {
                    /** Each phrase's sound as Google sent it, so fitting it faster asks Google nothing more. */
                    private val heard = arrayOfNulls<ShortArray>(said.size)
                    override val rate: Int get() = GeminiSpeech.RATE

                    override fun say(
                        index: Int,
                        speed: Float,
                    ): ShortArray {
                        if (heard[index] == null) {
                            val batch = batches.first { index < it.until }
                            val shown = batch.from.toFloat() / said.size * PhoneVoiceSource.SAYING_SHARE
                            val ask = { text: String -> fetch(client, key, text, gemini, language, progress, shown).also { sent++ } }

                            // Phrases [from] until [until] in one request, cut at its pauses; when they cannot be told
                            // apart, each half again, down to single phrases, so every word is still said at its time.
                            fun range(
                                from: Int,
                                until: Int,
                            ) {
                                val whole = ask(GeminiBatches.text(texts, GeminiBatches.Batch(from, until)))
                                val parts = GeminiBatches.split(whole, GeminiSpeech.RATE, texts.subList(from, until))
                                if (parts != null) {
                                    parts.forEachIndexed { k, p -> heard[from + k] = p }
                                } else {
                                    unsplit++
                                    val mid = (from + until) / 2
                                    range(from, mid)
                                    range(mid, until)
                                }
                            }
                            range(batch.from, batch.until)
                        }
                        return Tempo.faster(checkNotNull(heard[index]), GeminiSpeech.RATE, speed)
                    }
                }
            val spoken = SpokenVoices.say(said, lengthMs, phraseVoice, progress)
            val result = SpokenVoices.write(projectId, said, lengthMs, spoken, recordings, emptyList(), progress)
            // Only the time, the length and the counts, never the words or the key (cm-voice-progress).
            Log.i(
                TAG,
                "Gemini voice made in ${(System.nanoTime() - start) / 1_000_000} ms; ${result.lengthMs} ms long; " +
                    "${said.size} phrases in $sent requests (${batches.size} planned, $unsplit not split)",
            )
            result
        }

    /**
     * Stop, and Gemini voices turned off or the key removed in Settings: checked before each request
     * and every [STEP_MS] while one waits on Google, which is then cancelled (its connection closed).
     */
    private fun check(
        progress: (Float) -> Unit,
        shown: Float,
    ) {
        progress(shown)
        if (access.state.value?.ready != true) throw notReady()
    }

    /**
     * [text] from Google, at [GeminiSpeech.RATE]. The request runs on its own thread so this one can
     * [check] meanwhile. Google's per-minute limit, or a busy server, is waited out up to
     * [BUSY_TRIES] times: as long as Google asks, or 10 s, 20 s, 40 s, then 60 s when it does not
     * say, each with up to [JITTER_MS] more; asked for longer than [MAX_WAIT_MS], or past the job's
     * [MAX_JOB_WAIT_MS] in all, the user is told at once and can try again. Each step of a wait
     * tells [progress] the seconds left.
     */
    private fun fetch(
        client: GeminiSpeech,
        key: String,
        text: String,
        voice: GeminiVoice,
        language: SpokenLanguage,
        progress: (Float) -> Unit,
        shown: Float,
    ): ShortArray {
        var tries = 0
        while (true) {
            check(progress, shown)
            try {
                val audio = request { call -> client.say(key, text, voice, language, call) }.let { await(it, progress, shown) }
                return AudioPcm.resample(audio.samples, audio.rate, GeminiSpeech.RATE)
            } catch (e: VoiceFailure) {
                if (e.reason != VoiceFailure.Reason.GEMINI_BUSY || ++tries > BUSY_TRIES) throw e
                val asked = e.retryAfterMs
                if (asked != null && asked > MAX_WAIT_MS) throw e
                // Google's figure is in whole seconds, rounded down: a second more, so the limit has passed.
                val base = if (asked != null) asked + 1_000 else minOf(BUSY_WAIT_MS shl (tries - 1), LONGEST_BACKOFF_MS)
                val waitMs = base + jitter().coerceIn(0, JITTER_MS)
                if (waitedMs + waitMs > MAX_JOB_WAIT_MS) throw e
                waitedMs += waitMs
                waitOut(waitMs, asked != null, progress, shown)
            }
        }
    }

    /** How long this job has waited out limits so far. */
    private var waitedMs = 0L

    /**
     * [waitMs] waited, in steps of [STEP_MS], each telling [progress] the seconds left (and whether
     * Google [asked] for the wait), which is where a Stop takes effect, and checking Gemini is still on.
     */
    private fun waitOut(
        waitMs: Long,
        asked: Boolean,
        progress: (Float) -> Unit,
        shown: Float,
    ) {
        var waited = 0L
        while (waited < waitMs) {
            val left = ((waitMs - waited + 999) / 1000).toInt()
            if (progress is VoiceWaits) progress.waiting(left, asked) else progress(shown)
            if (access.state.value?.ready != true) throw notReady()
            val step = minOf(STEP_MS, waitMs - waited)
            pause(step)
            waited += step
        }
    }

    /** One request started on [requests], with the [GeminiSpeech.Call] that cancels it. */
    private class Pending(
        val call: GeminiSpeech.Call,
        val result: Future<GeminiSpeech.Audio>,
    )

    private fun request(say: (GeminiSpeech.Call) -> GeminiSpeech.Audio): Pending {
        val call = GeminiSpeech.Call()
        return Pending(call, requests.submit(Callable { say(call) }))
    }

    /** [pending]'s answer; meanwhile [check] runs every [STEP_MS], and a stop it throws cancels the request. */
    private fun await(
        pending: Pending,
        progress: (Float) -> Unit,
        shown: Float,
    ): GeminiSpeech.Audio {
        try {
            while (true) {
                try {
                    return pending.result.get(STEP_MS, TimeUnit.MILLISECONDS)
                } catch (e: TimeoutException) {
                    check(progress, shown)
                }
            }
        } catch (e: ExecutionException) {
            throw e.cause ?: VoiceFailure(VoiceFailure.Reason.FAILED)
        } catch (e: Throwable) {
            pending.call.cancel()
            pending.result.cancel(true)
            throw e
        }
    }

    internal companion object {
        private const val TAG = "GeminiVoice"

        /** Google's per-minute limit, or a busy server, is waited out this many times before the job ends with it. */
        const val BUSY_TRIES = 4

        /** The first wait when Google does not say how long, doubling up to [LONGEST_BACKOFF_MS]. */
        const val BUSY_WAIT_MS = 10_000L
        const val LONGEST_BACKOFF_MS = 60_000L

        /** At most this much is added to each wait. */
        const val JITTER_MS = 1_000L

        /**
         * At most this long between tries, as Google asks: a per-minute limit asks less than a minute.
         * Asked for longer, it is not a wait worth sitting through: the user is told and can try again.
         */
        const val MAX_WAIT_MS = 90_000L

        /** At most this long waited in all for one voice item: longer, the user is told and can try again. */
        const val MAX_JOB_WAIT_MS = 300_000L

        /** Stop is checked this often while waiting. */
        private const val STEP_MS = 250L

        /** How long a job waits for Gemini voices' state to be read at launch before it counts as not ready. */
        private const val READ_WAIT_MS = 2_000L

        /** The requests to Google, one at a time per job, each on a thread that does not keep the app running. */
        private val requests =
            Executors.newCachedThreadPool { r -> Thread(r, "gemini-voice").apply { isDaemon = true } }
    }
}

/** Speeds up speech without changing its pitch (cm-voice-gemini), with Media3's Sonic, as phrases are fitted. */
internal object Tempo {
    /** [samples] at [rate], [speed] times as fast (at most 2); unchanged at 1 or slower. */
    @OptIn(UnstableApi::class)
    fun faster(
        samples: ShortArray,
        rate: Int,
        speed: Float,
    ): ShortArray {
        if (speed <= 1.001f || samples.isEmpty()) return samples
        val sonic = SonicAudioProcessor()
        sonic.setSpeed(speed.coerceAtMost(MAX_SPEED))
        sonic.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        sonic.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(samples)
        val out = ArrayList<Short>(samples.size)

        fun drain() {
            val o = sonic.output.order(ByteOrder.nativeOrder())
            while (o.remaining() >= 2) out += o.short
        }
        while (input.hasRemaining()) {
            sonic.queueInput(input)
            drain()
        }
        sonic.queueEndOfStream()
        while (!sonic.isEnded) drain()
        drain()
        return out.toShortArray()
    }

    private const val MAX_SPEED = 2f
}
