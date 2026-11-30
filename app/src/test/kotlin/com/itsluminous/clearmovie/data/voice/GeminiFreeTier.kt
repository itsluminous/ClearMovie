package com.itsluminous.clearmovie.data.voice

import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Google's free tier for the Gemini API, played by [FakeGeminiServer] (cm-gemini-rate-limit): at most
 * [perMinute] requests in any 60 s and [perDay] in a day, per project, as Google's rate limits page
 * describes them, on a clock of its own ([now]) that only the app's waits ([pause]) and each
 * request ([requestMs]) move, so a test never sleeps. Over a limit it answers 429 as the API does:
 * Interactions' `rate_limit_exceeded` or `quota_exceeded` with no wait given ([Style.INTERACTIONS]),
 * or the older RESOURCE_EXHAUSTED with a QuotaFailure and a RetryInfo ([Style.RETRY_INFO]).
 * Each request is logged with what it carried and what it got, never with its key.
 */
internal class GeminiFreeTier(
    private val perMinute: Int,
    private val perDay: Int,
    private val style: Style = Style.INTERACTIONS,
    /** How long Google takes to make the sound of one request. */
    private val requestMs: Long = 3_000,
    /** Requests already made today, before the test starts. */
    usedToday: Int = 0,
) {
    enum class Style { INTERACTIONS, RETRY_INFO }

    /** The free tier's clock, in ms from the start of the test. */
    var now = 0L
        private set

    private val served = MutableList(usedToday) { -DAY_MS / 2 }
    private val lines = mutableListOf<String>()

    /** The words of each request Google said (a 200), in order. */
    val said = mutableListOf<String>()

    /** How many requests Google refused with 429. */
    var refused = 0
        private set

    val server = FakeGeminiServer(emptyList(), ::answer)

    private var waitFrom = -1L
    private var waited = 0L

    /** The app waits [ms]: the clock moves on. */
    fun pause(ms: Long) {
        if (waitFrom < 0) waitFrom = now
        waited += ms
        now += ms
    }

    /** One line for the app's waits since the last request. */
    private fun waits() {
        if (waitFrom < 0) return
        lines += "%8.1f s  app waits %.1f s".format(Locale.ROOT, waitFrom / 1000.0, waited / 1000.0)
        waitFrom = -1
        waited = 0
    }

    /** Everything that happened, for the evidence. */
    fun log(): String {
        waits()
        return lines.joinToString("\n")
    }

    /** Writes [log] to build/gemini-free-tier/[name].log, under the module, with a [title] line. */
    fun write(
        name: String,
        title: String,
    ) {
        val dir = File("build/gemini-free-tier").apply { mkdirs() }
        val clock = "%.1f s".format(Locale.ROOT, now / 1000.0)
        val summary = "requests ${server.requests.size}, said ${said.size}, refused $refused, clock $clock"
        File(dir, "$name.log").writeText("$title\nfree tier: $perMinute a minute, $perDay a day, ${style.name}\n${log()}\n$summary\n")
    }

    private fun answer(body: String): FakeGeminiServer.Answer {
        val text =
            JSONObject(body)
                .getJSONArray("input")
                .getJSONObject(0)
                .getJSONArray("content")
                .getJSONObject(0)
                .getString("text")
        waits()
        val n = server.requests.size
        val head = "%8.1f s  #%d  %d chars, %d part(s)".format(Locale.ROOT, now / 1000.0, n, text.length, parts(text).size)
        val lastMinute = served.count { now - it < MINUTE_MS }
        val today = served.count { now - it < DAY_MS }
        return when {
            today >= perDay -> {
                refused++
                now += 200
                lines += "$head -> 429 per day ($today of $perDay used)"
                daily()
            }

            lastMinute >= perMinute -> {
                refused++
                val freeAt = served.filter { now - it < MINUTE_MS }.min() + MINUTE_MS
                val waitS = (freeAt - now + 999) / 1000
                now += 200
                lines += "$head -> 429 per minute ($lastMinute in the last 60 s; free again in $waitS s)"
                perMinute(waitS)
            }

            else -> {
                served += now
                now += requestMs
                said += text
                val sound = sound(text)
                lines += "$head -> 200, %.1f s of sound".format(Locale.ROOT, sound.size / 24_000.0)
                FakeGeminiServer.answer(FakeGeminiServer.l16(sound))
            }
        }
    }

    private fun perMinute(waitS: Long): FakeGeminiServer.Answer =
        when (style) {
            Style.INTERACTIONS -> {
                FakeGeminiServer.error(429, "rate_limit_exceeded", "You have exceeded the per-minute request limit.")
            }

            Style.RETRY_INFO -> {
                retryInfo("GenerateRequestsPerMinutePerProjectPerModel-FreeTier", perMinute, "Please retry in $waitS.2s.", "${waitS}s")
            }
        }

    private fun daily(): FakeGeminiServer.Answer =
        when (style) {
            Style.INTERACTIONS -> FakeGeminiServer.error(429, "quota_exceeded", "You have exceeded your daily quota.")

            // Google gives a retry delay with a used-up day too: waiting it out does not help.
            Style.RETRY_INFO -> retryInfo("GenerateRequestsPerDayPerProjectPerModel-FreeTier", perDay, "Please retry in 12.5s.", "12s")
        }

    private fun retryInfo(
        quotaId: String,
        value: Int,
        retry: String,
        delay: String,
    ): FakeGeminiServer.Answer {
        val body =
            """{"error":{"code":429,"message":"You exceeded your current quota. $retry","status":"RESOURCE_EXHAUSTED","details":[""" +
                """{"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaMetric":""" +
                """"generativelanguage.googleapis.com/generate_content_free_tier_requests","quotaId":"$quotaId",""" +
                """"quotaDimensions":{"location":"global","model":"gemini-3.8-flash-tts"},"quotaValue":"$value"}]},""" +
                """{"@type":"type.googleapis.com/google.rpc.Help","links":[{"description":"Learn more",""" +
                """"url":"https://ai.google.dev/gemini-api/docs/rate-limits"}]},""" +
                """{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"$delay"}]}}"""
        return FakeGeminiServer.Answer(429, body.toByteArray())
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val DAY_MS = 24 * 60 * 60_000L

        /** The parts of [text] a long pause separates (the whole text when there is none). */
        fun parts(text: String): List<String> = text.split(PAUSE).map { it.trim() }.filter { it.isNotEmpty() }

        private val PAUSE = Regex("<long pause>")

        /**
         * The sound of [text], as a voice would say it: a short silence, then each part a tone as
         * long as its words (with a breath after each sentence in it), a long silence between parts.
         */
        fun sound(text: String): ShortArray {
            val out = ArrayList<Short>()

            fun silence(ms: Int) = repeat(24 * ms) { out += 0 }
            silence(150)
            parts(text).forEachIndexed { i, part ->
                if (i > 0) silence(900)
                val sentences = part.split(Regex("(?<=[.!?\u0964,])\\s+")).filter { it.isNotBlank() }
                sentences.forEachIndexed { k, s ->
                    if (k > 0) silence(250)
                    FakeGeminiServer.tone(maxOf(300, 45 * s.length)).forEach { out += it }
                }
            }
            silence(150)
            return out.toShortArray()
        }
    }
}
