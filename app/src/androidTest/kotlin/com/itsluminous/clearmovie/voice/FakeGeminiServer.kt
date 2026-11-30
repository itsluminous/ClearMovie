package com.itsluminous.clearmovie.voice

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.cert.Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/**
 * A fake Gemini API server for tests (cm-voice-gemini): each request gets the next of [answers]
 * (the last one repeats), or, with [respond], an answer made from the body it sent (cm-gemini-rate-limit:
 * a free tier's limits), and every request is kept, as sent, in [requests]. It is an in-process
 * connection, so no socket is opened and nothing ever reaches Google.
 */
internal class FakeGeminiServer(
    private val answers: List<Answer>,
    private val respond: ((String) -> Answer)? = null,
) {
    /** One answer: an HTTP [code] and [body], with [headers]; or [fail], thrown as the request is sent. */
    class Answer(
        val code: Int = 200,
        val body: ByteArray = ByteArray(0),
        val headers: Map<String, String> = emptyMap(),
        val fail: IOException? = null,
    )

    /** One request as the server saw it. */
    class Request(
        val url: URL,
        val method: String,
        val headers: Map<String, String>,
        val body: String,
        val followsRedirects: Boolean?,
        val connectTimeout: Int,
        val readTimeout: Int,
    )

    val requests = mutableListOf<Request>()

    /** How many connections were opened. */
    var opens = 0
        private set

    fun open(url: URL): Connection {
        val fixed = if (respond == null) answers[minOf(opens, answers.size - 1)] else null
        opens++
        return Connection(url, fixed)
    }

    inner class Connection(
        url: URL,
        private val fixed: Answer?,
    ) : HttpsURLConnection(url) {
        private val sent = mutableMapOf<String, String>()
        private val out = ByteArrayOutputStream()
        private var followed: Boolean? = null
        private var done = false
        private var made: Answer? = null

        /** The answer: the fixed one, or made from the body once it is sent. */
        private val answer: Answer
            get() = fixed ?: made ?: checkNotNull(respond)(out.toString(Charsets.UTF_8.name())).also { made = it }

        override fun setRequestProperty(
            key: String,
            value: String,
        ) {
            sent[key] = value
        }

        override fun setInstanceFollowRedirects(followRedirects: Boolean) {
            followed = followRedirects
        }

        override fun getOutputStream(): OutputStream {
            fixed?.fail?.let { throw it }
            return out
        }

        private fun finish() {
            if (done) return
            done = true
            requests +=
                Request(url, requestMethod, sent.toMap(), out.toString(Charsets.UTF_8.name()), followed, connectTimeout, readTimeout)
        }

        override fun getResponseCode(): Int {
            fixed?.fail?.let { throw it }
            finish()
            return answer.code
        }

        override fun getHeaderField(name: String): String? = answer.headers[name]

        override fun getInputStream(): InputStream {
            finish()
            if (answer.code >= 400) throw IOException("HTTP ${answer.code}")
            return ByteArrayInputStream(answer.body)
        }

        override fun getErrorStream(): InputStream? = if (answer.code >= 400) ByteArrayInputStream(answer.body) else null

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getCipherSuite() = "TLS_AES_128_GCM_SHA256"

        override fun getLocalCertificates(): Array<Certificate>? = null

        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    companion object {
        /** [samples] as Google's raw 16-bit little-endian PCM. */
        fun l16(samples: ShortArray): ByteArray =
            ByteBuffer
                .allocate(samples.size * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply { samples.forEach { putShort(it) } }
                .array()

        /** [samples] in a WAV file, 16-bit mono at [rate], as Gemini's TTS models send by default. */
        fun wav(
            samples: ShortArray,
            rate: Int,
        ): ByteArray {
            val data = l16(samples)
            val b = ByteBuffer.allocate(44 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
            b
                .put("fmt ".toByteArray())
                .putInt(16)
                .putShort(1)
                .putShort(1)
                .putInt(rate)
                .putInt(rate * 2)
                .putShort(2)
                .putShort(16)
            b.put("data".toByteArray()).putInt(data.size).put(data)
            return b.array()
        }

        /** An Interactions answer whose model output is [audio], as `mime` at [rate] (null: no sample_rate given). */
        fun answer(
            audio: ByteArray,
            mime: String = "audio/l16",
            rate: Int? = 24_000,
        ): Answer {
            val data = Base64.getEncoder().encodeToString(audio)
            val rateField = if (rate == null) "" else ""","sample_rate":$rate"""
            val json =
                """{"id":"v1_x","status":"completed","steps":[""" +
                    """{"type":"user_input","content":[{"type":"text","text":"hi"}]},""" +
                    """{"type":"model_output","content":[{"type":"audio","mime_type":"$mime"$rateField,"data":"$data"}]}""" +
                    """],"usage":{"total_tokens":10}}"""
            return Answer(200, json.toByteArray())
        }

        /** An Interactions error answer. */
        fun error(
            code: Int,
            name: String,
            message: String = "error",
            headers: Map<String, String> = emptyMap(),
        ) = Answer(code, """{"error":{"code":"$name","message":"$message"}}""".toByteArray(), headers)

        /**
         * The answer to [body] as a voice would say it (cm-gemini-rate-limit): each part of its text a
         * [partMs] tone at [hz], a long silence wherever the text has a `<long pause>`.
         */
        fun speech(
            body: String,
            partMs: Int = 1_200,
            hz: Double = 440.0,
        ): Answer {
            val text =
                org.json
                    .JSONObject(
                        body,
                    ).getJSONArray("input")
                    .getJSONObject(0)
                    .getJSONArray("content")
                    .getJSONObject(0)
                    .getString("text")
            val parts = text.split("<long pause>").count { it.isNotBlank() }
            val out = ArrayList<Short>()
            repeat(24 * 150) { out += 0 }
            repeat(parts) { i ->
                if (i > 0) repeat(24 * 900) { out += 0 }
                tone(partMs, hz = hz).forEach { out += it }
            }
            repeat(24 * 150) { out += 0 }
            return answer(l16(out.toShortArray()))
        }

        /** A tone of [ms] at [rate], loud enough to hear in an export. */
        fun tone(
            ms: Int,
            rate: Int = 24_000,
            hz: Double = 440.0,
        ): ShortArray = ShortArray(rate * ms / 1000) { i -> (Math.sin(2 * Math.PI * hz * i / rate) * 12_000).toInt().toShort() }
    }
}
