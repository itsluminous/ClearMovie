package com.itsluminous.clearmovie.domain.voice

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import org.junit.Test

/** Which of the phone's own voices are offered (cm-voice-phone-tts): only offline ones, in the app's languages, in a steady order. */
class PhoneVoicesTest {
    private val google = "com.google.android.tts"

    private fun v(
        name: String,
        tag: String,
        network: Boolean = false,
        features: Set<String> = emptySet(),
        quality: Int = 400,
        engine: String = google,
    ) = PhoneTtsVoice(engine, name, tag, network, features, quality)

    @Test
    fun `only voices that work without the internet are offered`() {
        // Google's engine lists these two settings on every voice, its on-phone ones too (seen on its real engine).
        val google = setOf("networkTimeoutMs", "networkRetriesCount")
        val all =
            listOf(
                v("hi-in-x-hia-local", "hi-IN", features = google),
                v("hi-in-x-hia-network", "hi-IN", network = true, features = google),
                // Claims to need no connection but synthesizes over the network: still left out.
                v("hi-in-x-hic-network", "hi-IN", features = setOf("networkTts")),
                // Listed but its data is not downloaded yet.
                v("hi-in-x-hib-local", "hi-IN", features = google + "notInstalled"),
                v("hi-in-x-hid-local", "hi-IN"),
            )
        assertThat(PhoneVoices.offered(all).map { it.voiceName }).containsExactly("hi-in-x-hia-local", "hi-in-x-hid-local")
        assertThat(PhoneVoices.offline(networkRequired = false, features = emptySet())).isTrue()
        assertThat(PhoneVoices.offline(networkRequired = false, features = google)).isTrue()
        assertThat(PhoneVoices.offline(networkRequired = true, features = emptySet())).isFalse()
        assertThat(PhoneVoices.offline(networkRequired = false, features = setOf("networkTts"))).isFalse()
        assertThat(PhoneVoices.offline(networkRequired = false, features = setOf("notInstalled"))).isFalse()
    }

    @Test
    fun `an engine's language alias is never offered, and only engines that came with the phone are`() {
        // Which voice an alias stands for is the engine's choice, and may be a network one.
        val alias = setOf(PhoneVoices.LANGUAGE_ALIAS)
        val all =
            listOf(
                v("en-us-x-sfg-local", "en-US"),
                v("en-US-language", "en-US", features = alias),
                v("hi-IN-language", "hi-IN", features = alias),
                // An engine app installed later would get the words: not offered.
                v("hi-IN-extra", "hi-IN", engine = "org.example.tts").copy(systemEngine = false),
            )
        assertThat(PhoneVoices.offered(all).map { it.voiceName }).containsExactly("en-us-x-sfg-local")
        assertThat(PhoneVoices.offline(networkRequired = false, features = alias)).isFalse()
    }

    @Test
    fun `Hindi and Indian, British and American English are offered, other languages are not`() {
        assertThat(PhoneVoices.localeOf("hi-IN")).isEqualTo(PhoneLocale.HINDI)
        assertThat(PhoneVoices.localeOf("hi")).isEqualTo(PhoneLocale.HINDI)
        assertThat(PhoneVoices.localeOf("hin-IND")).isEqualTo(PhoneLocale.HINDI)
        assertThat(PhoneVoices.localeOf("hi_IN")).isEqualTo(PhoneLocale.HINDI)
        assertThat(PhoneVoices.localeOf("en-IN")).isEqualTo(PhoneLocale.INDIAN_ENGLISH)
        assertThat(PhoneVoices.localeOf("eng-IND")).isEqualTo(PhoneLocale.INDIAN_ENGLISH)
        assertThat(PhoneVoices.localeOf("en-GB")).isEqualTo(PhoneLocale.BRITISH_ENGLISH)
        assertThat(PhoneVoices.localeOf("en-US")).isEqualTo(PhoneLocale.AMERICAN_ENGLISH)
        assertThat(PhoneVoices.localeOf("en-Latn-US")).isEqualTo(PhoneLocale.AMERICAN_ENGLISH)
        for (other in listOf("en", "en-AU", "ta-IN", "bn-IN", "fr-FR", "", "-")) assertThat(PhoneVoices.localeOf(other)).isNull()
    }

    @Test
    fun `voices are grouped by locale, best first, each once, and a name the app cannot store is left out`() {
        val all =
            listOf(
                v("en-us-x-sfg-local", "en-US", quality = 400),
                v("en-gb-x-gba-local", "en-GB"),
                v("hi-in-x-hid-local", "hi-IN", quality = 300),
                v("hi-in-x-hia-local", "hi-IN", quality = 400),
                v("hi-in-x-hia-local", "hi-IN", quality = 400),
                v("en-in-x-ene-local", "en-IN"),
                v("en-IN-SMTl01", "en-IN", engine = "com.samsung.SMT"),
                v("ta-in-x-tag-local", "ta-IN"),
                v("bad name", "hi-IN"),
                v("hi-in-x-hia-local", "hi-IN", engine = "not a package"),
            )
        val offered = PhoneVoices.offered(all)
        assertThat(offered.map { it.locale to it.voiceName })
            .containsExactly(
                PhoneLocale.HINDI to "hi-in-x-hia-local",
                PhoneLocale.HINDI to "hi-in-x-hid-local",
                PhoneLocale.INDIAN_ENGLISH to "en-in-x-ene-local",
                PhoneLocale.INDIAN_ENGLISH to "en-IN-SMTl01",
                PhoneLocale.BRITISH_ENGLISH to "en-gb-x-gba-local",
                PhoneLocale.AMERICAN_ENGLISH to "en-us-x-sfg-local",
            ).inOrder()
        // The same voices in another order are offered in the same order.
        assertThat(PhoneVoices.offered(all.reversed())).isEqualTo(offered)
        assertThat(PhoneVoices.offered(emptyList())).isEmpty()
    }
}
