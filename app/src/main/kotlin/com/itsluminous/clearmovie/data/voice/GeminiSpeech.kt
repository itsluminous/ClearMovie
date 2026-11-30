package com.itsluminous.clearmovie.data.voice

import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLConnection
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/**
 * The Gemini API's text-to-speech (cm-voice-gemini), and the only code besides the voice pack
 * downloader ([PackDownloader]) that uses the internet. It sends one request's words, with the
 * user's own key, to [ENDPOINT] and nowhere else, over HTTPS (the network security config trusts
 * no other host but the pack's), and reads back its sound. `NetworkUseConventionTest` and
 * `scripts/verify-release-apks.sh` fail the build if any other code uses the network.
 *
 * Only [GeminiVoiceSource] calls it, and only once the user has agreed to send the words to Google
 * and added a key. The key goes in the `x-goog-api-key` header, never in the address, and is never
 * logged or put in an error. A redirect is refused rather than followed. The request asks Google
 * not to store it (`store: false`). Call off the main thread.
 */
class GeminiSpeech internal constructor(
    private val opener: Opener?,
) {
    /** The app's client. */
    constructor() : this(null)

    /** Opens connections in tests, in place of the network (a fake server: tests never reach Google). */
    internal fun interface Opener {
        fun open(url: URL): HttpURLConnection
    }

    /** One phrase said: mono 16-bit samples at [rate]. */
    class Audio(
        val samples: ShortArray,
        val rate: Int,
    )

    /**
     * One request, which another thread can [cancel] while it waits on Google: its connection is
     * closed at once, so Stop, or Gemini voices turned off or the key removed, ends it without
     * waiting for the answer.
     */
    class Call {
        @Volatile
        private var connection: URLConnection? = null

        @Volatile
        var cancelled: Boolean = false
            private set

        internal fun attach(c: URLConnection) {
            connection = c
            if (cancelled) (c as? HttpURLConnection)?.disconnect()
        }

        fun cancel() {
            cancelled = true
            (connection as? HttpURLConnection)?.disconnect()
        }
    }

    // A method of this class, not a lambda, so the release build keeps the network call here
    // (proguard-rules.pro keeps this class whole), where scripts/verify-release-apks.sh looks for it.
    private fun connect(url: URL): URLConnection = opener?.open(url) ?: url.openConnection()

    /**
     * [text] said in [voice] (in [language], with an Indian accent), with [key]. Throws a
     * [VoiceFailure]: [VoiceFailure.Reason.GEMINI_BAD_KEY] for a key Google refuses (or one that
     * cannot be a key), [VoiceFailure.Reason.GEMINI_BUSY] for a rate limit or a busy server (with
     * its Retry-After, if given), [VoiceFailure.Reason.GEMINI_QUOTA] for a used-up daily limit,
     * [VoiceFailure.Reason.GEMINI_CREDIT] for used-up prepaid credit,
     * [VoiceFailure.Reason.GEMINI_REFUSED] for words Google will not say,
     * [VoiceFailure.Reason.OFFLINE] and [VoiceFailure.Reason.TIMED_OUT], or
     * [VoiceFailure.Reason.FAILED] for anything else.
     */
    fun say(
        key: String,
        text: String,
        voice: GeminiVoice,
        language: SpokenLanguage,
        call: Call = Call(),
    ): Audio {
        if (!validKey(key)) throw VoiceFailure(VoiceFailure.Reason.GEMINI_BAD_KEY)
        require(text.isNotBlank() && text.length <= MAX_TEXT) { "words" }
        val body = request(text, voice, language).toByteArray(Charsets.UTF_8)
        if (call.cancelled) throw VoiceFailure(VoiceFailure.Reason.FAILED)
        val connection = connect(URL(ENDPOINT))
        // HTTPS to Google's host only: anything else is never sent the key.
        if (connection !is HttpsURLConnection || connection.url.host != HOST || connection.url.protocol != "https") {
            throw VoiceFailure(VoiceFailure.Reason.FAILED)
        }
        call.attach(connection)
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = readTimeoutMs(text)
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("x-goog-api-key", key)
            connection.setFixedLengthStreamingMode(body.size)
            val code =
                try {
                    // A cancel can come before the connection starts, when closing it does nothing: then nothing is sent.
                    if (call.cancelled) throw VoiceFailure(VoiceFailure.Reason.FAILED)
                    connection.outputStream.use {
                        if (call.cancelled) throw VoiceFailure(VoiceFailure.Reason.FAILED)
                        it.write(body)
                    }
                    connection.responseCode
                } catch (e: IOException) {
                    throw network(e)
                }
            if (code == HttpURLConnection.HTTP_OK) {
                val answer =
                    try {
                        read(connection.inputStream, MAX_ANSWER_BYTES)
                    } catch (e: IOException) {
                        throw network(e)
                    } ?: throw VoiceFailure(VoiceFailure.Reason.FAILED)
                return audio(answer) ?: throw VoiceFailure(VoiceFailure.Reason.FAILED)
            }
            val error = runCatching { connection.errorStream?.let { read(it, MAX_ERROR_BYTES) } }.getOrNull()
            throw failure(code, error, connection.getHeaderField("Retry-After"))
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** The Gemini API's host: the only one the network security config trusts besides the voice pack's. */
        const val HOST = "generativelanguage.googleapis.com"

        /** Interactions, the API Google recommends; its TTS models need v1beta. */
        const val ENDPOINT = "https://$HOST/v1beta/interactions"

        /** Gemini 3.8 Flash TTS: Google's text-to-speech model for the most natural voices and regional accents. */
        const val MODEL = "gemini-3.8-flash-tts"

        /** The sound asked for: raw 16-bit little-endian mono PCM at this rate. */
        const val RATE = 24_000

        /** How each phrase is read, given apart from the words so it is never read aloud. */
        const val STYLE = "Clear, warm and steady, like a TV news anchor."

        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 60_000

        /**
         * How long to wait for [text]'s answer: [READ_TIMEOUT_MS], and 100 ms more a letter past the
         * first 300, as a long request's sound is made whole before Google answers (cm-gemini-rate-limit).
         * Stop still closes it at once.
         */
        fun readTimeoutMs(text: String): Int = READ_TIMEOUT_MS + 100 * maxOf(0, text.length - 300)

        /** One request's letters at most: a voice item's phrases joined ([GeminiBatches]), with their pause tags. */
        private const val MAX_TEXT = GeminiBatches.MAX_CHARS

        /**
         * About four and a half minutes of 24 kHz sound, in base64 and JSON: a request is at most
         * [GeminiBatches.MAX_CHARS] letters, about two minutes said. Kept to that, as the answer is
         * copied a few times as it is read.
         */
        internal const val MAX_ANSWER_BYTES = 16 * 1024 * 1024
        private const val MAX_ERROR_BYTES = 64 * 1024

        /** A key as AI Studio gives it: printable, no spaces or line breaks (it goes in a header), of a sane length. */
        private val KEY = Regex("[\\x21-\\x7E]{20,256}")

        /** Whether [key] can be a Gemini API key (it is never checked online here). */
        fun validKey(key: String): Boolean = KEY.matches(key)

        /** The request body for [text] in [voice] and [language]. */
        internal fun request(
            text: String,
            voice: GeminiVoice,
            language: SpokenLanguage,
        ): String =
            JSONObject()
                .put("model", MODEL)
                .put(
                    "input",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "user_input")
                            .put(
                                "content",
                                JSONArray().put(
                                    JSONObject()
                                        .put("type", "text")
                                        .put("text", text)
                                        .put(
                                            "annotations",
                                            JSONArray().put(JSONObject().put("type", "speech_metadata").put("style", STYLE)),
                                        ),
                                ),
                            ),
                    ),
                ).put("response_format", JSONObject().put("type", "audio").put("mime_type", "audio/l16").put("sample_rate", RATE))
                .put(
                    "generation_config",
                    JSONObject().put(
                        "speech_config",
                        JSONArray().put(JSONObject().put("voice", voice.apiName).put("language", languageTag(language))),
                    ),
                ).put("store", false)
                .toString()

        private fun languageTag(language: SpokenLanguage): String =
            when (language) {
                SpokenLanguage.HINDI -> "hi-IN"
                SpokenLanguage.ENGLISH -> "en-IN"
            }

        /** At most [max] bytes of [input]; null when there are more. */
        private fun read(
            input: InputStream,
            max: Int,
        ): ByteArray? =
            input.use { s ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    if (out.size() + n > max) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }

        /** A connection that failed: no route to Google ([VoiceFailure.Reason.OFFLINE]), or too slow to answer. */
        private fun network(e: IOException): VoiceFailure =
            // No name lookup, no route, no connection, a connection dropped, or a secure connection a
            // network in between (a captive portal) broke: all read as "cannot reach Google".
            VoiceFailure(if (e is SocketTimeoutException) VoiceFailure.Reason.TIMED_OUT else VoiceFailure.Reason.OFFLINE)

        /**
         * The phrase's sound in Google's answer ([answer], JSON): its last audio part, as samples (as
         * Google's own SDKs read it, `output_audio`, and its docs' REST example); null for anything
         * it cannot read, however malformed.
         */
        internal fun audio(answer: ByteArray): Audio? =
            try {
                audioIn(answer)
            } catch (e: RuntimeException) {
                null
            }

        private fun audioIn(answer: ByteArray): Audio? {
            val json = runCatching { JSONObject(String(answer, Charsets.UTF_8)) }.getOrNull() ?: return null
            val steps = json.optJSONArray("steps") ?: return null
            var found: JSONObject? = null
            for (i in 0 until steps.length()) {
                val step = steps.optJSONObject(i) ?: continue
                if (step.optString("type") != "model_output") continue
                val content = step.optJSONArray("content") ?: continue
                for (k in 0 until content.length()) {
                    val part = content.optJSONObject(k) ?: continue
                    if (part.optString("type") == "audio" && part.has("data")) found = part
                }
            }
            val part = found ?: return null
            val bytes =
                try {
                    Base64.getMimeDecoder().decode(part.getString("data"))
                } catch (e: IllegalArgumentException) {
                    return null
                } catch (e: JSONException) {
                    return null
                }
            val mime = part.optString("mime_type").lowercase()
            return when {
                isWav(bytes) -> {
                    wav(bytes)
                }

                mime.isEmpty() || mime.startsWith("audio/l16") || mime.startsWith("audio/pcm") -> {
                    val rate = part.optInt("sample_rate", 0).takeIf { it > 0 } ?: rateIn(mime) ?: RATE
                    pcm(bytes, rate)
                }

                else -> {
                    null
                }
            }
        }

        private fun isWav(b: ByteArray) =
            b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WAVE"

        /** `rate=24000` in a MIME type such as `audio/L16;codec=pcm;rate=24000`. */
        private fun rateIn(mime: String): Int? =
            Regex("rate=(\\d{4,6})")
                .find(mime)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()

        private fun pcm(
            bytes: ByteArray,
            rate: Int,
        ): Audio? {
            if (rate !in 8_000..48_000 || bytes.size < 2) return null
            val samples = ShortArray(bytes.size / 2)
            ByteBuffer
                .wrap(bytes, 0, samples.size * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
                .get(samples)
            return Audio(samples, rate)
        }

        /** A WAV answer of 16-bit mono PCM, as Gemini's TTS models send by default; anything else is refused. */
        private fun wav(b: ByteArray): Audio? {
            val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            // In Long throughout: a chunk's size comes from the answer and may be near 4 GB.
            var at = 12L
            var rate = 0
            var ok = false
            while (at + 8 <= b.size) {
                val i = at.toInt()
                val id = String(b, i, 4, Charsets.US_ASCII)
                val size = buf.getInt(i + 4).toLong() and 0xffffffffL
                val start = at + 8
                when (id) {
                    "fmt " -> {
                        if (size < 16 || start + 16 > b.size) return null
                        val f = start.toInt()
                        ok = buf.getShort(f).toInt() == 1 && buf.getShort(f + 2).toInt() == 1 && buf.getShort(f + 14).toInt() == 16
                        rate = buf.getInt(f + 4)
                    }

                    "data" -> {
                        if (!ok) return null
                        val end = minOf(b.size.toLong(), start + size).toInt()
                        return pcm(b.copyOfRange(start.toInt(), end), rate)
                    }
                }
                at = start + size + (size and 1)
            }
            return null
        }

        /**
         * The `error` object of an error answer. Google sends it as `{"error": ...}`, or, for a key that is
         * not valid on the Interactions endpoint, inside an array: `[{"error": ...}]`.
         */
        private fun errorObject(text: String): JSONObject? =
            if (text.trimStart().startsWith("[")) {
                JSONArray(text).optJSONObject(0)?.optJSONObject("error")
            } else {
                JSONObject(text).optJSONObject("error")
            }

        /** An error answer as a [VoiceFailure]: [code], the API's own error code in [body], and its Retry-After. */
        internal fun failure(
            code: Int,
            body: ByteArray?,
            retryAfter: String?,
        ): VoiceFailure {
            val error = body?.let { runCatching { errorObject(String(it, Charsets.UTF_8)) }.getOrNull() }
            // Interactions' own codes (rate_limit_exceeded), or the older API's status (RESOURCE_EXHAUSTED).
            val name = (error?.opt("code") as? String ?: error?.optString("status").orEmpty()).lowercase()
            val message = error?.optString("message").orEmpty().lowercase()
            val details =
                error
                    ?.optJSONArray("details")
                    ?.toString()
                    .orEmpty()
                    .lowercase()
            // Retry-After, or a RetryInfo's retryDelay in the details.
            // A wait of more than an hour is kept as an hour: still longer than the job ever waits, so it ends at once.
            val waitMs = (retryAfter?.trim()?.toLongOrNull() ?: retryDelay(details))?.takeIf { it >= 0 }?.coerceAtMost(3600)?.times(1000)
            // A used-up daily limit can come as RESOURCE_EXHAUSTED too, with its quota named per day.
            val daily = DAILY.any { it in message || it in details }
            return when {
                name in BLOCKED -> {
                    VoiceFailure(VoiceFailure.Reason.GEMINI_REFUSED)
                }

                code == 401 || code == 403 || name == "authentication" || name == "permission_denied" -> {
                    VoiceFailure(
                        VoiceFailure.Reason.GEMINI_BAD_KEY,
                    )
                }

                code == 400 && ("api key" in message || "api_key" in message) -> {
                    VoiceFailure(VoiceFailure.Reason.GEMINI_BAD_KEY)
                }

                // Prepaid credit used up (402): no wait helps, and it is not the daily limit.
                code == 402 || name == "payment_required" -> {
                    VoiceFailure(VoiceFailure.Reason.GEMINI_CREDIT)
                }

                // Interactions' own code for a used-up day.
                name == "quota_exceeded" -> {
                    VoiceFailure(VoiceFailure.Reason.GEMINI_QUOTA)
                }

                code == 429 && daily -> {
                    VoiceFailure(VoiceFailure.Reason.GEMINI_QUOTA)
                }

                code == 429 -> {
                    VoiceFailure(VoiceFailure.Reason.GEMINI_BUSY, waitMs)
                }

                code == 504 -> {
                    VoiceFailure(VoiceFailure.Reason.TIMED_OUT)
                }

                code >= 500 -> {
                    VoiceFailure(VoiceFailure.Reason.GEMINI_BUSY, waitMs)
                }

                else -> {
                    VoiceFailure(VoiceFailure.Reason.FAILED)
                }
            }
        }

        /** Where Google's day ends: daily limits reset at midnight Pacific time (its rate limits page). */
        private val PACIFIC = java.time.ZoneId.of("America/Los_Angeles")

        /** When a daily limit used up at [nowMs] resets: the next midnight Pacific time, in ms since 1970. */
        fun dailyResetMs(nowMs: Long): Long =
            java.time.Instant
                .ofEpochMilli(nowMs)
                .atZone(PACIFIC)
                .toLocalDate()
                .plusDays(1)
                .atStartOfDay(PACIFIC)
                .toInstant()
                .toEpochMilli()

        /** How a used-up daily limit is named in an error's message or details. */
        private val DAILY = listOf("per day", "perday", "daily")

        /** A RetryInfo's retryDelay ("37s") in an error's [details] (lowercased JSON), in whole seconds. */
        private fun retryDelay(details: String): Long? =
            Regex(""""retrydelay":"(\d{1,9})(\.\d+)?s"""")
                .find(details)
                ?.groupValues
                ?.get(1)
                ?.toLongOrNull()

        /** The API's codes for words it will not say (its generation blocked codes). */
        private val BLOCKED = setOf("safety", "recitation", "language", "prohibited_content", "spii", "blocklist", "content_blocked")
    }
}
