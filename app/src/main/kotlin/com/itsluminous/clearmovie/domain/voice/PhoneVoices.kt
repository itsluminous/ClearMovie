package com.itsluminous.clearmovie.domain.voice

import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice

/**
 * One voice a text-to-speech engine on the phone has, as Android reports it (cm-voice-phone-tts):
 * the engine's package, the voice's name, its locale as a BCP 47 tag, whether it needs the
 * internet, its features, its quality (Android's 100 to 500), and whether the engine came with
 * the phone (`TextToSpeech.EngineInfo.system`).
 */
data class PhoneTtsVoice(
    val engine: String,
    val name: String,
    val localeTag: String,
    val networkRequired: Boolean,
    val features: Set<String>,
    val quality: Int = 0,
    val systemEngine: Boolean = true,
)

/** Which of the phone's own voices the app offers, and in what order (cm-voice-phone-tts). */
object PhoneVoices {
    /**
     * The features that mean a voice may synthesize over the internet, or its data is not on the
     * phone yet: Android's `TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS` and
     * `KEY_FEATURE_NOT_INSTALLED` (a unit test checks they are the platform's). Android documents
     * `KEY_FEATURE_NETWORK_TIMEOUT_MS` and `KEY_FEATURE_NETWORK_RETRIES_COUNT` as settings for a
     * voice's network requests; Google's engine lists both on every voice, its on-phone `-local`
     * ones that need no connection too, so they alone do not mark a voice as a network one.
     */
    val NOT_OFFLINE: Set<String> = setOf("networkTts", "notInstalled")

    /**
     * Google's alias for "this language's default voice" (`en-US-language`). Which voice it stands
     * for is the engine's choice and may be a network one, so an alias is never offered or used.
     */
    const val LANGUAGE_ALIAS = "legacySetLanguageVoice"

    /**
     * Whether a voice works without the internet, so the words never leave the phone: it does not
     * need a connection, does not synthesize over the network, is installed, and is a voice of its
     * own rather than an engine's alias for one.
     */
    fun offline(
        networkRequired: Boolean,
        features: Set<String>,
    ): Boolean = !networkRequired && features.none { it in NOT_OFFLINE } && LANGUAGE_ALIAS !in features

    /** The app's locale for [tag] (`hi-IN`, also `hi` or `hin-IND`), or null for a language it does not offer. */
    fun localeOf(tag: String): PhoneLocale? {
        val parts = tag.replace('_', '-').split('-')
        val language = parts.firstOrNull()?.lowercase() ?: return null
        val country = parts.drop(1).firstOrNull { it.length == 2 || (it.length == 3 && it.all(Char::isLetter)) }?.uppercase()
        return when (language) {
            "hi", "hin" -> {
                PhoneLocale.HINDI
            }

            "en", "eng" -> {
                when (country) {
                    "IN", "IND" -> PhoneLocale.INDIAN_ENGLISH
                    "GB", "GBR" -> PhoneLocale.BRITISH_ENGLISH
                    "US", "USA" -> PhoneLocale.AMERICAN_ENGLISH
                    else -> null
                }
            }

            else -> {
                null
            }
        }
    }

    /**
     * The voices to offer from [all]: offline ones of the engines that came with the phone (an
     * engine app installed later is not offered: the words would go to it), in Hindi or Indian,
     * British or American English, each once, grouped by locale in [PhoneLocale] order, best
     * quality first, then by engine and name, so the numbers shown stay the same while the
     * phone's voices do.
     */
    fun offered(all: List<PhoneTtsVoice>): List<PhoneVoice> =
        all
            .asSequence()
            .filter { it.systemEngine && offline(it.networkRequired, it.features) }
            .mapNotNull { v -> localeOf(v.localeTag)?.let { l -> PhoneVoice.of(l, v.engine, v.name)?.let { it to v.quality } } }
            .distinctBy { it.first.id }
            .sortedWith(
                compareBy<Pair<PhoneVoice, Int>> { it.first.locale.ordinal }
                    .thenByDescending { it.second }
                    .thenBy { it.first.engine }
                    .thenBy { it.first.voiceName },
            ).map { it.first }
            .toList()
}
