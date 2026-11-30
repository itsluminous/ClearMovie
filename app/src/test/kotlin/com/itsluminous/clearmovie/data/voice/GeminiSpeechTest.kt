package com.itsluminous.clearmovie.data.voice

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** The Gemini API client (cm-voice-gemini), against a fake server: never Google. Robolectric for the platform's org.json. */
@RunWith(RobolectricTestRunner::class)
class GeminiSpeechTest {
    private val key = "test-not-a-real-key-0123456789abcdefgh"

    private fun speech(server: FakeGeminiServer) = GeminiSpeech { server.open(it) }

    private fun failure(server: FakeGeminiServer): VoiceFailure =
        assertThrows(VoiceFailure::class.java) { speech(server).say(key, "Hello", GeminiVoice.MALE, SpokenLanguage.ENGLISH) }

    @Test
    fun `a phrase is posted to the Interactions API with the key in its header and asked for raw PCM`() {
        val tone = FakeGeminiServer.tone(500)
        val server = FakeGeminiServer(listOf(FakeGeminiServer.answer(FakeGeminiServer.l16(tone))))
        val audio = speech(server).say(key, "नमस्ते, आपका स्वागत है।", GeminiVoice.FEMALE, SpokenLanguage.HINDI)
        assertThat(audio.rate).isEqualTo(24_000)
        assertThat(audio.samples.toList()).isEqualTo(tone.toList())
        val r = server.requests.single()
        assertThat(r.url.toString()).isEqualTo("https://generativelanguage.googleapis.com/v1beta/interactions")
        // The key is in the header only, never in the address or the body.
        assertThat(r.url.toString()).doesNotContain(key)
        assertThat(r.body).doesNotContain(key)
        assertThat(r.headers["x-goog-api-key"]).isEqualTo(key)
        assertThat(r.headers["Content-Type"]).isEqualTo("application/json; charset=utf-8")
        assertThat(r.method).isEqualTo("POST")
        assertThat(r.followsRedirects).isFalse()
        assertThat(r.connectTimeout).isEqualTo(GeminiSpeech.CONNECT_TIMEOUT_MS)
        assertThat(r.readTimeout).isEqualTo(GeminiSpeech.READ_TIMEOUT_MS)
        val body = JSONObject(r.body)
        assertThat(body.getString("model")).isEqualTo("gemini-3.8-flash-tts")
        assertThat(body.getBoolean("store")).isFalse()
        val content = body.getJSONArray("input").getJSONObject(0)
        assertThat(content.getString("type")).isEqualTo("user_input")
        val text = content.getJSONArray("content").getJSONObject(0)
        assertThat(text.getString("type")).isEqualTo("text")
        assertThat(text.getString("text")).isEqualTo("नमस्ते, आपका स्वागत है।")
        // The way it is read goes apart from the words, so it is never read aloud.
        val annotation = text.getJSONArray("annotations").getJSONObject(0)
        assertThat(annotation.getString("type")).isEqualTo("speech_metadata")
        assertThat(annotation.getString("style")).isEqualTo(GeminiSpeech.STYLE)
        val format = body.getJSONObject("response_format")
        assertThat(format.getString("type")).isEqualTo("audio")
        assertThat(format.getString("mime_type")).isEqualTo("audio/l16")
        assertThat(format.getInt("sample_rate")).isEqualTo(24_000)
        val config = body.getJSONObject("generation_config").getJSONArray("speech_config").getJSONObject(0)
        assertThat(config.getString("voice")).isEqualTo("Kore")
        assertThat(config.getString("language")).isEqualTo("hi-IN")
        assertThat(JSONObject(speechBody(GeminiVoice.MALE, SpokenLanguage.ENGLISH)).toString()).contains("\"en-IN\"")
    }

    private fun speechBody(
        voice: GeminiVoice,
        language: SpokenLanguage,
    ) = GeminiSpeech.request("Hi", voice, language)

    @Test
    fun `each voice is one of the API's prebuilt voices`() {
        assertThat(GeminiVoice.entries.map { it.apiName }).containsExactly("Charon", "Kore", "Orus", "Aoede").inOrder()
        GeminiVoice.entries.forEach {
            assertThat(JSONObject(speechBody(it, SpokenLanguage.ENGLISH)).toString()).contains("\"voice\":\"${it.apiName}\"")
        }
    }

    @Test
    fun `a WAV answer, the models' default, is read too, and its rate kept`() {
        val tone = FakeGeminiServer.tone(200, rate = 16_000)
        val server = FakeGeminiServer(listOf(FakeGeminiServer.answer(FakeGeminiServer.wav(tone, 16_000), mime = "audio/wav", rate = null)))
        val audio = speech(server).say(key, "Hi", GeminiVoice.MALE, SpokenLanguage.ENGLISH)
        assertThat(audio.rate).isEqualTo(16_000)
        assertThat(audio.samples.toList()).isEqualTo(tone.toList())
        // A rate in the MIME type is read when there is no sample_rate.
        val l16 =
            FakeGeminiServer(
                listOf(FakeGeminiServer.answer(FakeGeminiServer.l16(tone), mime = "audio/L16;codec=pcm;rate=16000", rate = null)),
            )
        assertThat(speech(l16).say(key, "Hi", GeminiVoice.MALE, SpokenLanguage.ENGLISH).rate).isEqualTo(16_000)
    }

    @Test
    fun `an answer with no sound, or sound it cannot read, fails`() {
        val noAudio =
            FakeGeminiServer.Answer(
                200,
                """{"steps":[{"type":"model_output","content":[{"type":"text","text":"x"}]}]}""".toByteArray(),
            )
        assertThat(failure(FakeGeminiServer(listOf(noAudio))).reason).isEqualTo(VoiceFailure.Reason.FAILED)
        assertThat(failure(FakeGeminiServer(listOf(FakeGeminiServer.Answer(200, "not json".toByteArray())))).reason)
            .isEqualTo(VoiceFailure.Reason.FAILED)
        val mp3 = FakeGeminiServer.answer(byteArrayOf(1, 2, 3, 4), mime = "audio/mp3")
        assertThat(failure(FakeGeminiServer(listOf(mp3))).reason).isEqualTo(VoiceFailure.Reason.FAILED)
        val badRate = FakeGeminiServer.answer(byteArrayOf(1, 2, 3, 4), rate = 1)
        assertThat(failure(FakeGeminiServer(listOf(badRate))).reason).isEqualTo(VoiceFailure.Reason.FAILED)
    }

    @Test
    fun `each error answer has its own reason`() {
        fun reason(answer: FakeGeminiServer.Answer) = failure(FakeGeminiServer(listOf(answer)))

        assertThat(reason(FakeGeminiServer.error(401, "authentication")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BAD_KEY)
        assertThat(reason(FakeGeminiServer.error(403, "permission_denied")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BAD_KEY)
        // The older API says a bad key with 400.
        val old =
            FakeGeminiServer.Answer(
                400,
                """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""
                    .toByteArray(),
            )
        assertThat(reason(old).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BAD_KEY)
        val busy = reason(FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "7")))
        assertThat(busy.reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(busy.retryAfterMs).isEqualTo(7_000)
        assertThat(reason(FakeGeminiServer.error(429, "too_many_requests")).retryAfterMs).isNull()
        val exhausted = FakeGeminiServer.Answer(429, """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED"}}""".toByteArray())
        assertThat(reason(exhausted).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(reason(FakeGeminiServer.error(429, "quota_exceeded")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_QUOTA)
        // Prepaid credit used up is not the daily limit (cm-gemini-rate-limit).
        assertThat(reason(FakeGeminiServer.error(402, "payment_required")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_CREDIT)
        assertThat(reason(FakeGeminiServer.error(400, "safety")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_REFUSED)
        assertThat(reason(FakeGeminiServer.error(400, "prohibited_content")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_REFUSED)
        assertThat(reason(FakeGeminiServer.error(400, "invalid_request")).reason).isEqualTo(VoiceFailure.Reason.FAILED)
        assertThat(reason(FakeGeminiServer.error(503, "service_unavailable")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(reason(FakeGeminiServer.error(500, "api_error")).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(reason(FakeGeminiServer.error(504, "deadline_exceeded")).reason).isEqualTo(VoiceFailure.Reason.TIMED_OUT)
        // A redirect is never followed (the key would go with it): it fails.
        assertThat(reason(FakeGeminiServer.Answer(302, headers = mapOf("Location" to "https://example.com/"))).reason)
            .isEqualTo(VoiceFailure.Reason.FAILED)
    }

    @Test
    fun `an error answer sent as a JSON array is read too`() {
        // What the Interactions endpoint answered on 2026-11-30 for a key that is not valid: the error object inside an array.
        val badKey =
            """[{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT",""" +
                """"details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID",""" +
                """"domain":"googleapis.com","metadata":{"service":"generativelanguage.googleapis.com"}}]}}]"""
        assertThat(GeminiSpeech.failure(400, badKey.toByteArray(), null).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BAD_KEY)
        val busy = """[{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded per minute"}}]"""
        assertThat(GeminiSpeech.failure(429, busy.toByteArray(), null).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        // An empty or odd array is no error object: the code alone decides.
        assertThat(GeminiSpeech.failure(400, "[]".toByteArray(), null).reason).isEqualTo(VoiceFailure.Reason.FAILED)
        assertThat(GeminiSpeech.failure(401, "[1]".toByteArray(), null).reason).isEqualTo(VoiceFailure.Reason.GEMINI_BAD_KEY)
    }

    @Test
    fun `a daily limit said as RESOURCE_EXHAUSTED is a used-up limit, and a retryDelay is the wait`() {
        fun failure(body: String) = GeminiSpeech.failure(429, body.toByteArray(), null)

        val daily =
            failure(
                """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded for metric: """ +
                    """generate_requests_per_model_per_day","details":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]}}""",
            )
        assertThat(daily.reason).isEqualTo(VoiceFailure.Reason.GEMINI_QUOTA)
        val minute =
            failure(
                """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded per minute","details":""" +
                    """[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"37s"}]}}""",
            )
        assertThat(minute.reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(minute.retryAfterMs).isEqualTo(37_000)
        // A day-long wait is kept as long, never dropped.
        assertThat(GeminiSpeech.failure(429, """{"error":{"code":"rate_limit_exceeded"}}""".toByteArray(), "86400").retryAfterMs)
            .isEqualTo(3_600_000)
        // Retry-After, when given, wins.
        assertThat(
            GeminiSpeech.failure(429, """{"error":{"code":"rate_limit_exceeded"}}""".toByteArray(), "5").retryAfterMs,
        ).isEqualTo(5_000)
    }

    @Test
    fun `a hostile answer never crashes the job`() {
        // A WAV chunk that says it is 4 GB long, a WAV with no data, and bytes that are no WAV.
        val huge = FakeGeminiServer.wav(ShortArray(10), 24_000).copyOf(60)
        java.nio.ByteBuffer
            .wrap(huge)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .apply { position(12) }
            .put("junk".toByteArray())
            .putInt(-8)
        for (audio in listOf(huge, FakeGeminiServer.wav(ShortArray(0), 24_000).copyOf(44), "RIFFxxxxWAVE".toByteArray())) {
            val server = FakeGeminiServer(listOf(FakeGeminiServer.answer(audio, mime = "audio/wav", rate = null)))
            assertThat(failure(server).reason).isEqualTo(VoiceFailure.Reason.FAILED)
        }
        assertThat(
            GeminiSpeech.audio("""{"steps":[{"type":"model_output","content":[{"type":"audio","data":12}]}]}""".toByteArray()),
        ).isNull()
    }

    @Test
    fun `a cancelled call is never sent, and cancelling closes its connection`() {
        val server = FakeGeminiServer(listOf(FakeGeminiServer.answer(FakeGeminiServer.l16(ShortArray(10)))))
        val call = GeminiSpeech.Call()
        call.cancel()
        assertThrows(VoiceFailure::class.java) { speech(server).say(key, "Hi", GeminiVoice.MALE, SpokenLanguage.ENGLISH, call) }
        assertThat(server.opens).isEqualTo(0)
        assertThat(call.cancelled).isTrue()
    }

    @Test
    fun `no connection and a slow answer have their own reasons`() {
        assertThat(failure(FakeGeminiServer(listOf(FakeGeminiServer.Answer(fail = UnknownHostException(GeminiSpeech.HOST))))).reason)
            .isEqualTo(VoiceFailure.Reason.OFFLINE)
        assertThat(failure(FakeGeminiServer(listOf(FakeGeminiServer.Answer(fail = SocketTimeoutException("Read timed out"))))).reason)
            .isEqualTo(VoiceFailure.Reason.TIMED_OUT)
        assertThat(failure(FakeGeminiServer(listOf(FakeGeminiServer.Answer(fail = javax.net.ssl.SSLHandshakeException("portal"))))).reason)
            .isEqualTo(VoiceFailure.Reason.OFFLINE)
    }

    @Test
    fun `a key that cannot be one is refused before anything is sent`() {
        val server = FakeGeminiServer(listOf(FakeGeminiServer.answer(FakeGeminiServer.l16(ShortArray(10)))))
        listOf("", "short", "test-not-a-real-key-0123\r\nX-Evil: 1", "test key with spaces 0123456789", "ключ".repeat(10)).forEach { bad ->
            val e = assertThrows(VoiceFailure::class.java) { speech(server).say(bad, "Hi", GeminiVoice.MALE, SpokenLanguage.ENGLISH) }
            assertThat(e.reason).isEqualTo(VoiceFailure.Reason.GEMINI_BAD_KEY)
        }
        assertThat(server.opens).isEqualTo(0)
        assertThat(GeminiSpeech.validKey(key)).isTrue()
    }

    @Test
    fun `the key goes to Google's host over HTTPS only`() {
        // A connection that is not HTTPS, or to another host, is never sent the key.
        val plain =
            GeminiSpeech {
                object : HttpURLConnection(URL("http://generativelanguage.googleapis.com/v1beta/interactions")) {
                    override fun setRequestProperty(
                        key: String,
                        value: String,
                    ) = error("the key must not be set on a plain connection")

                    override fun connect() = Unit

                    override fun disconnect() = Unit

                    override fun usingProxy() = false
                }
            }
        assertThat(assertThrows(VoiceFailure::class.java) { plain.say(key, "Hi", GeminiVoice.MALE, SpokenLanguage.ENGLISH) }.reason)
            .isEqualTo(VoiceFailure.Reason.FAILED)
        val other = FakeGeminiServer(listOf(FakeGeminiServer.answer(FakeGeminiServer.l16(ShortArray(10)))))
        val elsewhere = GeminiSpeech { other.open(URL("https://evil.example.com/v1beta/interactions")) }
        assertThat(assertThrows(VoiceFailure::class.java) { elsewhere.say(key, "Hi", GeminiVoice.MALE, SpokenLanguage.ENGLISH) }.reason)
            .isEqualTo(VoiceFailure.Reason.FAILED)
        assertThat(other.requests).isEmpty()
    }

    @Test
    fun `no failure carries the key or the words`() {
        val answers =
            listOf(
                FakeGeminiServer.error(401, "authentication", "API key $key is invalid"),
                FakeGeminiServer.error(429, "rate_limit_exceeded"),
                FakeGeminiServer.Answer(fail = UnknownHostException(GeminiSpeech.HOST)),
            )
        answers.forEach { a ->
            val e = failure(FakeGeminiServer(listOf(a)))
            assertThat(e.toString()).doesNotContain(key)
            assertThat(e.toString()).doesNotContain("Hello")
            assertThat(e.cause).isNull()
        }
    }
}
