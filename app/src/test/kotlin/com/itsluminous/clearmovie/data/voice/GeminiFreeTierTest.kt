package com.itsluminous.clearmovie.data.voice

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.settings.GeminiAccess
import com.itsluminous.clearmovie.data.settings.GeminiState
import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.Phrases
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Gemini voices on Google's free tier (cm-gemini-rate-limit), against [GeminiFreeTier]: a voice item
 * is made whole while the per-minute limit is waited out, and a used-up day ends the job at once.
 * Each scenario writes its request log to build/gemini-free-tier/.
 */
@RunWith(RobolectricTestRunner::class)
class GeminiFreeTierTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = "test-not-a-real-key-0123456789abcdWXYZ"

    private class Access(
        private val key: String,
    ) : GeminiAccess {
        override val state: StateFlow<GeminiState?> = MutableStateFlow(GeminiState(on = true, keyEnd = "WXYZ"))

        override fun key(): String = key

        override suspend fun agree() = Unit

        override suspend fun turnOff() = Unit

        override suspend fun saveKey(key: String) = true

        override suspend fun removeKey() = Unit
    }

    private val files by lazy { AppFiles(tmp.newFolder("files"), tmp.newFolder("cache")) }
    private val recordings by lazy { VoiceRecordings(files, { error("no microphone in this test") }, { false }) }

    /** Five typed sentences, as Type the words makes them. */
    private val typed =
        Phrases.fromTyped(
            "Welcome to the party. Thank you all for coming tonight. Dinner is served in the garden. " +
                "Please take your seats. The music starts at nine.",
        )

    /** A recording's eight phrases, four seconds apart, in a 34 s item. */
    private val recorded = (0 until 8).map { VoicePhrase(it * 4_000L, "This is phrase number ${it + 1} of the speech") }

    /** [phrases] made on [tier]; null when made (here it ends at the phone's AAC encoder, which Robolectric lacks). */
    private fun make(
        tier: GeminiFreeTier,
        phrases: List<VoicePhrase>,
        lengthMs: Long?,
        progress: (Float) -> Unit = {},
    ): VoiceFailure.Reason? {
        val e =
            runCatching {
                GeminiVoiceSource(Access(key), { GeminiSpeech { tier.server.open(it) } }, recordings, pause = tier::pause)
                    .speak(ProjectId("p"), phrases, GeminiVoice.FEMALE, SpokenLanguage.ENGLISH, lengthMs, progress)
            }.exceptionOrNull()
        if (e is IllegalStateException) throw e
        val reason = (e as? VoiceFailure)?.reason
        // The encoder's failure comes only after every phrase was said: the voice itself was made.
        return reason?.takeUnless { it == VoiceFailure.Reason.FAILED && tier.said.isNotEmpty() }
    }

    /** All the words Google said, in order, as one line: they must be the item's words exactly. */
    private fun GeminiFreeTier.words() = said.flatMap { GeminiFreeTier.parts(it) }.joinToString(" ")

    private fun List<VoicePhrase>.words() = joinToString(" ") { it.text }

    @Test
    fun `five typed sentences are made on the free tier`() {
        val tier = GeminiFreeTier(perMinute = 3, perDay = 100)
        val reason = make(tier, typed, null)
        tier.write("typed-interactions", "Five typed sentences, Interactions 429 (no wait given): ${reason ?: "made"}")
        assertThat(reason).isNull()
        assertThat(tier.words()).isEqualTo(typed.words())
    }

    @Test
    fun `a per-minute limit with Google's RetryInfo is waited out`() {
        val tier = GeminiFreeTier(perMinute = 3, perDay = 100, style = GeminiFreeTier.Style.RETRY_INFO)
        val reason = make(tier, typed, null)
        tier.write("typed-retryinfo", "Five typed sentences, RESOURCE_EXHAUSTED with RetryInfo: ${reason ?: "made"}")
        assertThat(reason).isNull()
        assertThat(tier.words()).isEqualTo(typed.words())
    }

    @Test
    fun `a recording's eight phrases are made on the free tier`() {
        val tier = GeminiFreeTier(perMinute = 3, perDay = 100)
        val reason = make(tier, recorded, 34_000)
        tier.write("recorded-interactions", "A recording's eight phrases, Interactions 429: ${reason ?: "made"}")
        assertThat(reason).isNull()
        assertThat(tier.words()).isEqualTo(recorded.words())
    }

    @Test
    fun `a used-up day ends the job at once, with no retries`() {
        listOf(GeminiFreeTier.Style.INTERACTIONS, GeminiFreeTier.Style.RETRY_INFO).forEach { style ->
            val tier = GeminiFreeTier(perMinute = 3, perDay = 10, style = style, usedToday = 10)
            val reason = make(tier, typed, null)
            tier.write("daily-${style.name.lowercase()}", "A used-up day, ${style.name}: ${reason ?: "made"}")
            assertThat(reason).isEqualTo(VoiceFailure.Reason.GEMINI_QUOTA)
            assertThat(tier.server.requests).hasSize(1)
        }
    }

    /** Forty typed sentences, about 2,400 letters: more than one request may carry. */
    private val long =
        Phrases.fromTyped((1..40).joinToString(" ") { "This is sentence number $it of a long speech for the party." })

    @Test
    fun `a long typed item goes in the fewest requests that fit, and the minute is waited out`() {
        val tier = GeminiFreeTier(perMinute = 1, perDay = 100)
        val reason = make(tier, long, null)
        tier.write("long-typed-interactions", "Forty typed sentences, 1 a minute, Interactions 429: ${reason ?: "made"}")
        assertThat(reason).isNull()
        val planned = GeminiBatches.of(long.map { it.text }).size
        assertThat(tier.said).hasSize(planned)
        // About 2,400 letters: three requests of at most 1,000, where the old code sent forty.
        assertThat(planned).isEqualTo(3)
        assertThat(tier.said.all { it.length <= GeminiBatches.MAX_CHARS }).isTrue()
        assertThat(tier.words()).isEqualTo(long.words())
    }

    @Test
    fun `while the minute is waited out the seconds left are shown, and Stop ends the wait`() {
        val tier = GeminiFreeTier(perMinute = 1, perDay = 100, style = GeminiFreeTier.Style.RETRY_INFO)
        val shown = mutableListOf<Int>()
        val progress =
            object : VoiceWaits {
                override fun invoke(p: Float) = Unit

                override fun waiting(
                    seconds: Int,
                    asked: Boolean,
                ) {
                    assertThat(asked).isTrue()
                    shown += seconds
                    // Stop, as the user's tap, once half the wait has gone.
                    if (seconds <= 30) error("stopped")
                }
            }
        assertThrows(IllegalStateException::class.java) { make(tier, long, null, progress) }
        tier.write("stop-during-wait", "Forty typed sentences, 1 a minute, Stop during the wait")
        // Google asked for about 57 s: the count starts there, a second more, and goes down.
        assertThat(shown.first()).isIn(57..59)
        assertThat(shown).isInOrder(Comparator.reverseOrder<Int>())
        assertThat(shown.last()).isEqualTo(30)
        // Nothing more was sent once stopped.
        assertThat(tier.server.requests).hasSize(2)
    }
}
