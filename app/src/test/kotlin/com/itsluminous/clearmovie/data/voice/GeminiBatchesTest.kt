package com.itsluminous.clearmovie.data.voice

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** A Gemini voice item's phrases in as few requests as fit, and each answer cut back into them (cm-gemini-rate-limit). */
class GeminiBatchesTest {
    @Test
    fun `phrases go in order into the fewest requests that fit`() {
        val texts = List(7) { "x".repeat(400) }
        val batches = GeminiBatches.of(texts)
        // 400 letters and a 14-letter pause between: two fit in 1,000.
        assertThat(batches)
            .containsExactly(
                GeminiBatches.Batch(0, 2),
                GeminiBatches.Batch(2, 4),
                GeminiBatches.Batch(4, 6),
                GeminiBatches.Batch(6, 7),
            ).inOrder()
        assertThat(batches.all { GeminiBatches.text(texts, it).length <= GeminiBatches.MAX_CHARS }).isTrue()
        assertThat(GeminiBatches.of(listOf("Hi."))).containsExactly(GeminiBatches.Batch(0, 1))
        assertThat(GeminiBatches.of(emptyList())).isEmpty()
        assertThat(GeminiBatches.text(listOf("One.", "Two."), GeminiBatches.Batch(0, 2))).isEqualTo("One. <long pause> Two.")
    }

    @Test
    fun `an answer is cut at its long pauses, not at a sentence's breath`() {
        val texts = listOf("Welcome to the party. Thank you all.", "Dinner is served.", "Please sit.")
        val sound = GeminiFreeTier.sound(texts.joinToString(GeminiBatches.PAUSE))
        val parts = requireNotNull(GeminiBatches.split(sound, 24_000, texts))
        assertThat(parts).hasSize(3)
        // Each part as long as its own words said alone, within the quiet kept at its edges.
        texts.forEachIndexed { i, t ->
            val alone = GeminiFreeTier.sound(t).size - 2 * 24 * 150
            assertThat(parts[i].size.toDouble()).isWithin(24.0 * 100).of(alone + 2 * 24.0 * 120)
        }
    }

    @Test
    fun `an answer whose pauses cannot be told apart is not cut`() {
        val texts = listOf("Welcome to the party.", "Dinner is served.")
        // No long pause: only one tone.
        assertThat(GeminiBatches.split(FakeGeminiServer.tone(2_000), 24_000, texts)).isNull()
        // A pause, but in the wrong place for the words: the second part would be far too long.
        val lopsided = FakeGeminiServer.tone(300) + ShortArray(24 * 900) + FakeGeminiServer.tone(6_000)
        assertThat(GeminiBatches.split(lopsided, 24_000, listOf("Welcome to the party, everyone.", "Hi."))).isNull()
        // A breath at a comma in the first phrase about as long as the pause between them: either may be it, so no cut.
        val comma =
            FakeGeminiServer.tone(1_000) + ShortArray(24 * 800) + FakeGeminiServer.tone(1_000) + ShortArray(24 * 700) +
                FakeGeminiServer.tone(600)
        val gathered = listOf("We are gathered here today, my friends, to celebrate", "Ravi and Priya")
        assertThat(GeminiBatches.split(comma, 24_000, gathered)).isNull()
        // Silence only.
        assertThat(GeminiBatches.split(ShortArray(24_000), 24_000, texts)).isNull()
        // One phrase is never cut.
        val one = FakeGeminiServer.tone(500)
        assertThat(GeminiBatches.split(one, 24_000, listOf("Hi."))!!.single()).isSameInstanceAs(one)
    }
}
