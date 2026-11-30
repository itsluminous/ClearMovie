package com.itsluminous.clearmovie.data.voice

import kotlin.math.abs

/**
 * How a Gemini voice item is asked for in as few requests as the API allows (cm-gemini-rate-limit):
 * its phrases, in order, joined into requests of at most [MAX_CHARS] letters with a `<long pause>`
 * between them (a pause tag of Google's TTS, never read aloud), and each answer's sound cut back
 * into its phrases at those pauses, so every phrase still starts at its time. The words sent are
 * the phrases' own, nothing else added but the tags.
 */
internal object GeminiBatches {
    /**
     * The letters of one request at most. Google's TTS models take 8,192 input tokens and give at
     * most 16,384 output tokens (about 655 s of sound), so the API itself would take more: the
     * limit here is the phone's memory and the wait for one answer. 1,000 letters are said in
     * about 80 s, an answer of about 5 MB that is read into memory a few times over (some 40 MB at
     * its peak, [GeminiSpeech.MAX_ANSWER_BYTES]); a typical voice item of a few sentences is one request.
     */
    const val MAX_CHARS = 1_000

    /** Between two phrases of one request. */
    const val PAUSE = " <long pause> "

    /** One request: phrases [from] until [until] (exclusive) of the job. */
    data class Batch(
        val from: Int,
        val until: Int,
    ) {
        val size: Int get() = until - from
    }

    /** [texts] (each at most [MAX_CHARS]) grouped in order into the fewest requests that fit. */
    fun of(texts: List<String>): List<Batch> {
        val out = mutableListOf<Batch>()
        var from = 0
        var length = 0
        texts.forEachIndexed { i, t ->
            val added = if (i == from) t.length else length + PAUSE.length + t.length
            if (i > from && added > MAX_CHARS) {
                out += Batch(from, i)
                from = i
                length = t.length
            } else {
                length = added
            }
        }
        if (texts.isNotEmpty()) out += Batch(from, texts.size)
        return out
    }

    /** The text of [batch]: its phrases joined with [PAUSE]. */
    fun text(
        texts: List<String>,
        batch: Batch,
    ): String = texts.subList(batch.from, batch.until).joinToString(PAUSE)

    /** Silence is quieter than this share of the sound's peak. */
    private const val QUIET = 0.06

    /** Frames of this many ms are judged quiet or not. */
    private const val FRAME_MS = 10

    /** A pause between phrases is at least this long (a sentence's own breath is shorter). */
    const val MIN_PAUSE_MS = 400

    /** Frames (150 ms) a part may be off its share of the words besides the ratio: short phrases vary most. */
    private const val SLACK = 15

    /**
     * Each pause cut at is at least this many times the longest pause left uncut, so a breath at a
     * comma inside a phrase is never taken for the pause between two phrases.
     */
    private const val MARGIN = 1.5

    /** Kept around each phrase's sound when it is cut out (at most half its pause), so soft first and last sounds stay. */
    private const val EDGE_MS = 120

    /**
     * [samples] (at [rate]) of one request cut into the sounds of its [texts], at the
     * `texts.size - 1` longest pauses; null when they cannot be told apart with confidence: too
     * few pauses of [MIN_PAUSE_MS], or a part far from its share of the words. Each part keeps
     * [EDGE_MS] of quiet around its sound.
     */
    fun split(
        samples: ShortArray,
        rate: Int,
        texts: List<String>,
    ): List<ShortArray>? {
        val n = texts.size
        if (n <= 1) return listOf(samples)
        val frame = rate * FRAME_MS / 1000
        val frames = samples.size / frame
        if (frames < 2) return null
        val peak = samples.maxOf { abs(it.toInt()) }
        if (peak == 0) return null
        val quiet = maxOf(200.0, peak * QUIET)
        val loud = BooleanArray(frames) { f -> (f * frame until (f + 1) * frame).any { abs(samples[it].toInt()) > quiet } }
        val first = loud.indexOfFirst { it }
        val last = loud.indexOfLast { it }
        if (first < 0) return null
        // Quiet runs between the first and last sound: (start frame, length in frames).
        val runs = mutableListOf<Pair<Int, Int>>()
        var f = first
        while (f <= last) {
            if (!loud[f]) {
                val start = f
                while (f <= last && !loud[f]) f++
                runs += start to (f - start)
            } else {
                f++
            }
        }
        val sorted = runs.sortedByDescending { it.second }
        val chosen = sorted.take(n - 1)
        if (chosen.size < n - 1 || chosen.any { it.second * FRAME_MS < MIN_PAUSE_MS }) return null
        // The pauses cut at must stand out from every pause left in a phrase.
        val longestLeft = sorted.getOrNull(n - 1)?.second ?: 0
        if (chosen.last().second < longestLeft * MARGIN) return null
        val cuts = chosen.sortedBy { it.first }
        val edge = EDGE_MS / FRAME_MS
        // Each part from the end of the last pause to the start of the next, with some quiet kept (at most half the pause).
        val bounds =
            (0 until n).map { i ->
                val before = cuts.getOrNull(i - 1)
                val after = cuts.getOrNull(i)
                val s = if (before == null) first - edge else before.first + before.second - minOf(edge, before.second / 2)
                val e = if (after == null) last + 1 + edge else after.first + minOf(edge, after.second / 2)
                maxOf(0, s) to minOf(frames, e)
            }
        // Each part near its share of the words: else a sentence's breath was taken for a pause.
        val total = texts.sumOf { it.length }.toDouble()
        val voiced = bounds.sumOf { it.second - it.first }.toDouble()
        val fits =
            bounds.indices.all { i ->
                val expected = voiced * texts[i].length / total
                val got = (bounds[i].second - bounds[i].first).toDouble()
                got >= expected * 0.5 - SLACK && got <= expected * 2.0 + SLACK
            }
        if (!fits) return null
        return bounds.map { (s, e) -> samples.copyOfRange(s * frame, minOf(samples.size, e * frame)) }
    }
}
