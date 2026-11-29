package com.itsluminous.clearmovie.data.voice

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.voice.PhoneTtsVoice
import com.itsluminous.clearmovie.domain.voice.PhoneVoices
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android's TextToSpeech as [PhoneTts] (cm-voice-phone-tts). It binds to the engine apps the
 * phone has (the manifest's `<queries>` lets the app see them) and writes each phrase with
 * `synthesizeToFile`, which opens the file in this app and hands the engine only its descriptor.
 * Only engines that came with the phone are used, and a voice only while the engine reports it
 * as working offline ([PhoneVoices.offline], checked again for every phrase). The words then go
 * to that engine app on the phone; what it does with them is its own (Android has no stronger
 * guarantee to ask for).
 */
class AndroidPhoneTts(
    context: Context,
) : PhoneTts {
    private val context = context.applicationContext

    override fun voices(): List<PhoneTtsVoice>? {
        val engines = (connect(null) ?: return null).use { c -> c.engines() } ?: return null
        // An engine app installed later is never started, not even to list its voices.
        return engines.distinctBy { it.name }.filter { cameWithPhone(it.name) }.flatMap { e ->
            val voices = connect(e.name)?.use { c -> c.voices() } ?: return null
            voices.map { v -> v.describe(e.name, true) }
        }
    }

    override fun open(engine: String): PhoneTts.Session? {
        // Never started at all when it did not come with the phone.
        if (!cameWithPhone(engine)) throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
        val c = connect(engine) ?: return null
        val engines = c.engines()
        // Only an engine that came with the phone, as the menu offers (an engine app installed later would get the words).
        if (engines == null || engines.none { it.name == engine }) {
            c.close()
            if (engines == null) return null
            throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
        }
        return EngineSession(c)
    }

    /**
     * Whether [engine] came with the phone (a system app, updated or not): `TextToSpeech.EngineInfo`
     * keeps that to itself, so it is read from the package (visible through the manifest's `<queries>`).
     */
    private fun cameWithPhone(engine: String): Boolean =
        runCatching {
            val flags = context.packageManager.getApplicationInfo(engine, 0).flags
            flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        }.getOrDefault(false)

    /** A TextToSpeech that finished starting, or null when the engine could not be reached in time. */
    private fun connect(engine: String?): Connection? {
        val ready = CountDownLatch(1)
        val status = AtomicInteger(TextToSpeech.ERROR)
        val tts =
            runCatching {
                TextToSpeech(context, { s ->
                    status.set(s)
                    ready.countDown()
                }, engine)
            }.getOrElse {
                Log.w(TAG, "Text-to-speech could not start", it)
                return null
            }
        if (!ready.await(START_SECONDS, TimeUnit.SECONDS) || status.get() != TextToSpeech.SUCCESS) {
            runCatching { tts.shutdown() }
            return null
        }
        return Connection(tts)
    }

    private class Connection(
        val tts: TextToSpeech,
    ) : AutoCloseable {
        /** The engine's voices; null when it could not say (its process died, say). */
        fun voices(): Set<Voice>? = runCatching { tts.voices }.getOrNull()

        /** The engines on the phone; null when they could not be read. */
        fun engines(): List<TextToSpeech.EngineInfo>? = runCatching { tts.engines.orEmpty() }.getOrNull()

        override fun close() {
            runCatching { tts.shutdown() }
        }
    }

    private class EngineSession(
        private val c: Connection,
    ) : PhoneTts.Session {
        private class Utterance {
            val done = CountDownLatch(1)
            val ok = AtomicBoolean(false)
        }

        private val utterances = ConcurrentHashMap<String, Utterance>()
        private val next = AtomicInteger()

        init {
            c.tts.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        utterances[utteranceId ?: return]?.let {
                            it.ok.set(true)
                            it.done.countDown()
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        utterances[utteranceId ?: return]?.done?.countDown()
                    }

                    override fun onError(
                        utteranceId: String?,
                        errorCode: Int,
                    ) {
                        utterances[utteranceId ?: return]?.done?.countDown()
                    }

                    override fun onStop(
                        utteranceId: String?,
                        interrupted: Boolean,
                    ) {
                        utterances[utteranceId ?: return]?.done?.countDown()
                    }
                },
            )
        }

        override fun say(
            voice: PhoneVoice,
            text: String,
            speed: Float,
            out: File,
            poll: () -> Unit,
        ): Boolean {
            // An engine that cannot list its voices now (its process died) is worth trying again; one without the voice is not.
            val voices = c.voices() ?: return false
            val v = voices.firstOrNull { it.name == voice.voiceName } ?: throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
            // Checked again here: the engine may have changed the voice since the menu was made.
            if (!PhoneVoices.offline(v.isNetworkConnectionRequired, v.features.orEmpty()) ||
                PhoneVoices.localeOf(v.locale.toLanguageTag()) != voice.locale
            ) {
                throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
            }
            if (c.tts.setVoice(v) != TextToSpeech.SUCCESS) throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
            c.tts.setSpeechRate(speed)
            val id = "clearmovie-${next.incrementAndGet()}"
            val u = Utterance()
            utterances[id] = u
            try {
                // Android's older on-phone hints, in case an engine reads them: synthesize on the phone, not on a server.
                val params =
                    Bundle().apply {
                        putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS, "true")
                        putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
                    }
                if (c.tts.synthesizeToFile(text, params, out, id) != TextToSpeech.SUCCESS) return false
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SAY_SECONDS)
                while (!u.done.await(POLL_MS, TimeUnit.MILLISECONDS)) {
                    try {
                        poll()
                    } catch (e: Throwable) {
                        c.tts.stop()
                        throw e
                    }
                    if (System.nanoTime() > deadline || out.length() > PhoneTts.MAX_WAV_BYTES) {
                        Log.w(TAG, "The phone's voice took too long, or wrote too much")
                        c.tts.stop()
                        return false
                    }
                }
                return u.ok.get() && out.length() <= PhoneTts.MAX_WAV_BYTES
            } finally {
                utterances.remove(id)
            }
        }

        override fun close() = c.close()
    }

    private companion object {
        const val TAG = "PhoneTts"

        /** How long an engine may take to start. */
        const val START_SECONDS = 10L

        /** How long one phrase may take (at most 500 letters). */
        const val SAY_SECONDS = 120L
        const val POLL_MS = 100L

        fun Voice.describe(
            engine: String,
            system: Boolean,
        ) = PhoneTtsVoice(engine, name, locale.toLanguageTag(), isNetworkConnectionRequired, features.orEmpty(), quality, system)
    }
}
