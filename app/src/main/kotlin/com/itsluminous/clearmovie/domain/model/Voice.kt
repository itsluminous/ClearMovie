package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * The voices a voice item can be spoken in (cm-voice-choice). [NONE] is "No
 * change": the item plays the recording as it was made. The other voices
 * come from a [Source] (cm-voice-phone-tts): the bundled voice pack's
 * speakers ([BuiltInVoice], a Kokoro voice each, so an id sounds the same on
 * every phone), Piper's two Hindi voices in an add-on of the pack
 * ([PiperVoice], cm-voice-piper), one of the phone's own text-to-speech
 * voices ([PhoneVoice], which only the phone it is on may have), or one of
 * Google Gemini's voices ([GeminiVoice], cm-voice-gemini: made online, only
 * once the user has agreed and added their own key). A voice is stored
 * by its [id]; a preset can store one as its default. A new source adds its
 * own kind of voice here and to [Source]. The labels live in the app's strings.
 */
@Serializable(with = VoiceChoiceSerializer::class)
sealed interface VoiceChoice {
    /** The stored name of this voice. */
    val id: String

    /** A short name for test tags and logs (an enum's own name for [BuiltInVoice]). */
    val name: String

    /** Where the voice is made. */
    val source: Source

    /** Whether the voice is known to be male or female (null: No change, or not known). */
    val gender: Gender? get() = null

    /** The voice pack's accent (null for every other voice). */
    val accent: Accent? get() = null

    /** The speaker in the voice pack, or -1 for a voice that is not one of its speakers. */
    val speaker: Int get() = -1

    /** Whether this voice is in Hindi HD's voices file only (cm-hindi-voices). */
    val needsHd: Boolean get() = false

    /**
     * Whether this voice is one of Piper's (cm-voice-piper): its model is the Piper add-on of the
     * voice pack, spoken by the pack's engine, so even typed words need that add-on and the engine.
     */
    val needsPiper: Boolean get() = false

    /**
     * Whether making this voice takes the voice pack's voices file: the pack's own speakers, and No
     * change (finding words for it asks for the voices too, so a voice can be made from them next).
     * A voice from elsewhere needs nothing from the pack for typed words, and only its speech
     * recognizer for spoken ones.
     */
    val usesPack: Boolean get() = source == Source.NONE || source == Source.PACK

    /** Whether this voice can say words in [language] ("No change" always can: it says nothing new). */
    fun speaks(language: SpokenLanguage): Boolean

    /** This voice, or for [language] it cannot say, the Indian voice of the same gender (No change stays). */
    fun forLanguage(language: SpokenLanguage): VoiceChoice =
        when {
            speaks(language) -> this
            gender == Gender.MALE -> BuiltInVoice.INDIAN_MALE
            else -> BuiltInVoice.INDIAN_FEMALE
        }

    /**
     * Where a voice is made: nowhere (No change), the voice pack's voices, Piper's Hindi voices (an
     * add-on of the pack, cm-voice-piper), the phone's own text-to-speech, or Google's Gemini API
     * (cm-voice-gemini, the only one made off the phone).
     */
    enum class Source { NONE, PACK, PIPER, PHONE, GEMINI }

    enum class Gender { MALE, FEMALE }

    /** Indian voices speak English and Hindi; British and American voices speak English only. */
    enum class Accent(
        val languages: Set<SpokenLanguage>,
    ) {
        BRITISH(setOf(SpokenLanguage.ENGLISH)),
        INDIAN(setOf(SpokenLanguage.ENGLISH, SpokenLanguage.HINDI)),
        AMERICAN(setOf(SpokenLanguage.ENGLISH)),
    }

    companion object {
        val NONE: VoiceChoice get() = BuiltInVoice.NONE
        val BRITISH_MALE: VoiceChoice get() = BuiltInVoice.BRITISH_MALE
        val BRITISH_FEMALE: VoiceChoice get() = BuiltInVoice.BRITISH_FEMALE
        val INDIAN_MALE: VoiceChoice get() = BuiltInVoice.INDIAN_MALE
        val INDIAN_FEMALE: VoiceChoice get() = BuiltInVoice.INDIAN_FEMALE
        val INDIAN_MALE_2: VoiceChoice get() = BuiltInVoice.INDIAN_MALE_2
        val INDIAN_FEMALE_2: VoiceChoice get() = BuiltInVoice.INDIAN_FEMALE_2
        val AMERICAN_MALE: VoiceChoice get() = BuiltInVoice.AMERICAN_MALE
        val AMERICAN_FEMALE: VoiceChoice get() = BuiltInVoice.AMERICAN_FEMALE

        /** No change and the voice pack's voices, in menu order: No change first. */
        val entries: List<VoiceChoice> get() = BuiltInVoice.entries

        /** The voice pack's voices to offer, in menu order, after No change. */
        val MENU: List<VoiceChoice> get() = BuiltInVoice.entries

        /** The voice pack's own voices, without No change. */
        val PACK: List<VoiceChoice> get() = BuiltInVoice.entries.filter { it != BuiltInVoice.NONE }

        /** The voice with [id], or null for an id this version does not know (or a malformed one). */
        fun fromId(id: String?): VoiceChoice? =
            BuiltInVoice.entries.firstOrNull { it.id == id }
                ?: PiperVoice.entries.firstOrNull { it.id == id }
                ?: GeminiVoice.entries.firstOrNull { it.id == id }
                ?: PhoneVoice.fromId(id)

        /** The voice pack's voices that can say words in [language], No change first. */
        fun forLanguage(language: SpokenLanguage): List<VoiceChoice> = MENU.filter { it.speaks(language) }
    }
}

/** No change and the voice pack's speakers (cm-voice-choice). */
enum class BuiltInVoice(
    override val id: String,
    override val gender: VoiceChoice.Gender?,
    override val accent: VoiceChoice.Accent?,
    override val speaker: Int,
    override val needsHd: Boolean = false,
) : VoiceChoice {
    NONE("none", null, null, -1),
    BRITISH_MALE("british_male", VoiceChoice.Gender.MALE, VoiceChoice.Accent.BRITISH, 26),
    BRITISH_FEMALE("british_female", VoiceChoice.Gender.FEMALE, VoiceChoice.Accent.BRITISH, 21),
    INDIAN_MALE("indian_male", VoiceChoice.Gender.MALE, VoiceChoice.Accent.INDIAN, 33),
    INDIAN_FEMALE("indian_female", VoiceChoice.Gender.FEMALE, VoiceChoice.Accent.INDIAN, 31),
    INDIAN_MALE_2("indian_male_2", VoiceChoice.Gender.MALE, VoiceChoice.Accent.INDIAN, 34, needsHd = true),
    INDIAN_FEMALE_2("indian_female_2", VoiceChoice.Gender.FEMALE, VoiceChoice.Accent.INDIAN, 32, needsHd = true),
    AMERICAN_MALE("american_male", VoiceChoice.Gender.MALE, VoiceChoice.Accent.AMERICAN, 16),
    AMERICAN_FEMALE("american_female", VoiceChoice.Gender.FEMALE, VoiceChoice.Accent.AMERICAN, 3),
    ;

    override val source: VoiceChoice.Source get() = if (this == NONE) VoiceChoice.Source.NONE else VoiceChoice.Source.PACK

    override fun speaks(language: SpokenLanguage): Boolean = accent?.languages?.contains(language) ?: true
}

/**
 * Piper's Hindi voices (cm-voice-piper): rhasspy's `hi_IN` pratham (male) and priyamvada
 * (female), in the voice pack's Piper add-on and spoken by its engine. They say Hindi only, and
 * are licensed for non-commercial use only (CC BY-NC-SA 4.0). [model] is the model file's name
 * without `.onnx`.
 */
enum class PiperVoice(
    override val id: String,
    override val gender: VoiceChoice.Gender,
    val model: String,
) : VoiceChoice {
    HINDI_MALE("piper_hindi_male", VoiceChoice.Gender.MALE, "hi_IN-pratham-medium"),
    HINDI_FEMALE("piper_hindi_female", VoiceChoice.Gender.FEMALE, "hi_IN-priyamvada-medium"),
    ;

    override val source: VoiceChoice.Source get() = VoiceChoice.Source.PIPER
    override val needsPiper: Boolean get() = true

    override fun speaks(language: SpokenLanguage): Boolean = language == SpokenLanguage.HINDI

    /** Its id, so a test tag or log names it apart from the pack's voices. */
    override fun toString(): String = id
}

/**
 * Google Gemini's voices (cm-voice-gemini): four of the Gemini API's prebuilt text-to-speech voices,
 * [apiName] as the API names them, made online with the user's own key once they have agreed to
 * send the words to Google. Each says English and Hindi (the API finds the language itself, and is
 * told it, with an Indian accent). Google's Cloud Chirp 3 HD list, which uses the same voices, gives
 * their gender.
 */
enum class GeminiVoice(
    override val id: String,
    override val gender: VoiceChoice.Gender,
    val apiName: String,
) : VoiceChoice {
    MALE("gemini_charon", VoiceChoice.Gender.MALE, "Charon"),
    FEMALE("gemini_kore", VoiceChoice.Gender.FEMALE, "Kore"),
    MALE_2("gemini_orus", VoiceChoice.Gender.MALE, "Orus"),
    FEMALE_2("gemini_aoede", VoiceChoice.Gender.FEMALE, "Aoede"),
    ;

    override val source: VoiceChoice.Source get() = VoiceChoice.Source.GEMINI

    override fun speaks(language: SpokenLanguage): Boolean = true

    /** Its id, so a test tag or log names it apart from the pack's voices. */
    override fun toString(): String = id
}

/** The languages and regions of the phone's own voices the app offers (cm-voice-phone-tts), in menu order. */
enum class PhoneLocale(
    /** The BCP 47 tag stored in a [PhoneVoice]'s id. */
    val tag: String,
    val language: SpokenLanguage,
) {
    HINDI("hi-IN", SpokenLanguage.HINDI),
    INDIAN_ENGLISH("en-IN", SpokenLanguage.ENGLISH),
    BRITISH_ENGLISH("en-GB", SpokenLanguage.ENGLISH),
    AMERICAN_ENGLISH("en-US", SpokenLanguage.ENGLISH),
    ;

    companion object {
        fun fromTag(tag: String): PhoneLocale? = entries.firstOrNull { it.tag == tag }
    }
}

/**
 * One of the phone's own text-to-speech voices (cm-voice-phone-tts): voice [voiceName] of the
 * engine app [engine], which says words in [locale]'s language only. Stored as
 * `phone:<locale>:<engine>:<voice>`; only voices that work without the internet are offered.
 * Another phone, or this one after the voice was removed, may not have it: an item already made
 * in it still plays its file, and only making it again needs the voice.
 */
data class PhoneVoice(
    val locale: PhoneLocale,
    val engine: String,
    val voiceName: String,
) : VoiceChoice {
    init {
        require(ENGINE.matches(engine)) { "engine name" }
        require(VOICE.matches(voiceName)) { "voice name" }
    }

    override val id: String get() = "$PREFIX${locale.tag}:$engine:$voiceName"
    override val name: String get() = "phone_" + voiceName.lowercase().replace(Regex("[^a-z0-9]"), "_")
    override val source: VoiceChoice.Source get() = VoiceChoice.Source.PHONE

    override fun speaks(language: SpokenLanguage): Boolean = language == locale.language

    override fun toString(): String = name

    companion object {
        private const val PREFIX = "phone:"

        /** An Android package name. */
        private val ENGINE = Regex("[A-Za-z][A-Za-z0-9_]{0,49}(\\.[A-Za-z0-9_]{1,50}){1,9}")

        /** A voice name as engines give them (`hi-in-x-hia-local`): no colons, no spaces. */
        private val VOICE = Regex("[A-Za-z0-9._#@+-]{1,100}")

        /** The voice for [engine]'s [voiceName] in [locale], or null for a name the app cannot store. */
        fun of(
            locale: PhoneLocale,
            engine: String,
            voiceName: String,
        ): PhoneVoice? = if (ENGINE.matches(engine) && VOICE.matches(voiceName)) PhoneVoice(locale, engine, voiceName) else null

        /** The phone voice stored as [id], or null for anything else (the id comes from untrusted JSON). */
        fun fromId(id: String?): PhoneVoice? {
            if (id == null || !id.startsWith(PREFIX) || id.length > 300) return null
            val parts = id.removePrefix(PREFIX).split(':')
            if (parts.size != 3) return null
            val locale = PhoneLocale.fromTag(parts[0]) ?: return null
            return of(locale, parts[1], parts[2])
        }
    }
}

/** A voice stored as its id; an id this version does not know is refused, as an unknown enum value was. */
object VoiceChoiceSerializer : KSerializer<VoiceChoice> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.itsluminous.clearmovie.VoiceChoice", PrimitiveKind.STRING)

    override fun serialize(
        encoder: Encoder,
        value: VoiceChoice,
    ) = encoder.encodeString(value.id)

    override fun deserialize(decoder: Decoder): VoiceChoice {
        val id = decoder.decodeString()
        return VoiceChoice.fromId(id) ?: throw SerializationException("unknown voice")
    }
}

/** The language the words of a voice item are in. Hinglish words count as Hindi. */
@Serializable
enum class SpokenLanguage(
    val id: String,
) {
    @SerialName("en")
    ENGLISH("en"),

    @SerialName("hi")
    HINDI("hi"),
    ;

    companion object {
        fun fromId(id: String?): SpokenLanguage? = entries.firstOrNull { it.id == id }
    }
}

/** Where a voice item's words came from. */
@Serializable
enum class WordsSource {
    /** Said into the microphone, then recognized (and checked by the user). */
    @SerialName("spoken")
    SPOKEN,

    /** Typed by the user: there is no recording, so "No change" does not apply. */
    @SerialName("typed")
    TYPED,
}

/** One phrase of a voice item: its words, said from [startMs] of the item's own file. */
@Serializable
data class VoicePhrase(
    val startMs: Long,
    val text: String,
)

/**
 * A voice item spoken in another voice (cm-voice-choice). [phrases] are the
 * words, each at its time in the item's file; [generated] is the file made
 * by speaking them in [voice], as long as the item's own file, so trims,
 * splits and handles stay right. With [voice] "No change" there is no
 * [generated] file and the item plays its recording: the words are kept, so
 * choosing a voice again need not recognize them again. The recording itself
 * ([AudioClip.media]) is never touched.
 */
@Serializable
data class VoiceOver(
    val voice: VoiceChoice,
    val language: SpokenLanguage,
    val source: WordsSource,
    val phrases: List<VoicePhrase>,
    val generated: MediaRef.Copied? = null,
) {
    /** All the words, phrase after phrase. */
    val text: String get() = phrases.joinToString(" ") { it.text }

    companion object {
        /** At most this many phrases, and [Limits.MAX_TEXT_LENGTH] letters in each (the JSON is untrusted). */
        const val MAX_PHRASES = 500
    }
}

/** The file this sound plays: the voice made for it when it has one, otherwise its own. */
val AudioClip.playedMedia: MediaRef get() = voiceOver?.generated ?: media

/**
 * Sets the words and voice of voice item [id] (one undo step). A null
 * [voiceOver] makes it a plain recording again. Refused (unchanged) for an
 * item that is not a sound, or a typed item set to "No change".
 */
fun Project.setVoiceOver(
    id: ClipId,
    voiceOver: VoiceOver?,
): Project {
    val clip = clip(id) as? AudioClip ?: return this
    if (voiceOver != null && voiceOver.source == WordsSource.TYPED && voiceOver.voice == VoiceChoice.NONE) return this
    if (clip.voiceOver?.source == WordsSource.TYPED && voiceOver == null) return this
    return replaceClip(clip.copy(voiceOver = voiceOver))
}

/** "No change": voice item [id] plays its recording again; its words are kept. */
fun Project.useOwnVoice(id: ClipId): Project {
    val clip = clip(id) as? AudioClip ?: return this
    val over = clip.voiceOver ?: return this
    if (over.source == WordsSource.TYPED) return this
    return replaceClip(clip.copy(voiceOver = over.copy(voice = VoiceChoice.NONE, generated = null)))
}

/**
 * A typed voice item spoken again (another voice or other words): it plays
 * [media], [lengthMs] long, from its own start, cut where the next item on
 * its row or the video ends. Refused (unchanged) for an item that is not typed.
 */
fun Project.setTypedVoice(
    id: ClipId,
    media: MediaRef.Copied,
    lengthMs: Long,
    voiceOver: VoiceOver,
): Project {
    val clip = clip(id) as? AudioClip ?: return this
    if (clip.voiceOver?.source != WordsSource.TYPED || voiceOver.source != WordsSource.TYPED ||
        voiceOver.voice == VoiceChoice.NONE
    ) {
        return this
    }
    val track = trackOf(id) ?: return this
    val next = track.clips.filter { it.id != id && it.startMs >= clip.startMs }.minOfOrNull { it.startMs } ?: Long.MAX_VALUE
    val videoEnd = mainLayout().lastOrNull()?.endMs ?: Long.MAX_VALUE
    val length = minOf(lengthMs, next - clip.startMs, videoEnd - clip.startMs, Limits.MAX_MEDIA_MS)
    if (length < Limits.MIN_CLIP_MS) return this
    return replaceClip(
        clip.copy(
            media = media,
            sourceDurationMs = lengthMs,
            trimStartMs = 0,
            trimEndMs = length,
            durationMs = length,
            fadeInMs = 0,
            fadeOutMs = 0,
            voiceOver = voiceOver.copy(generated = null),
        ),
    )
}

private fun Project.replaceClip(clip: AudioClip): Project {
    val track = trackOf(clip.id) ?: return this
    return withTrackClips(track.id, track.clips.map { if (it.id == clip.id) clip else it }).normalized()
}

/**
 * Spoken items that name a voice but have no voice file (an earlier build
 * stored that while a voice was being made) as words waiting for a voice:
 * they play their recording, as they did. Everything else is unchanged.
 */
internal fun Project.withVoicesThatPlay(): Project {
    fun fixed(c: Clip): Clip {
        val o = (c as? AudioClip)?.voiceOver ?: return c
        return if (o.source == WordsSource.SPOKEN && o.voice != VoiceChoice.NONE &&
            o.generated == null
        ) {
            c.copy(voiceOver = o.copy(voice = VoiceChoice.NONE))
        } else {
            c
        }
    }
    if (tracks.none { t -> t.clips.any { fixed(it) !== it } }) return this
    return copy(tracks = tracks.map { t -> t.copy(clips = t.clips.map(::fixed)) })
}

/** Why a [VoiceOver] read from storage is not valid, or null when it is. */
internal fun VoiceOver.problem(clip: AudioClip): String? =
    when {
        phrases.size > VoiceOver.MAX_PHRASES -> "too many phrases"
        phrases.any { it.text.length > Limits.MAX_TEXT_LENGTH } -> "phrase too long"
        phrases.any { it.startMs !in 0..clip.sourceDurationMs } -> "phrase outside the item"
        phrases.zipWithNext().any { (a, b) -> b.startMs < a.startMs } -> "phrases out of order"
        voice == VoiceChoice.NONE && generated != null -> "a voice file with No change"
        source == WordsSource.SPOKEN && voice != VoiceChoice.NONE && generated == null -> "a voice with no voice file"
        voice != VoiceChoice.NONE && !voice.speaks(language) -> "a voice that cannot say the words"
        source == WordsSource.TYPED && voice == VoiceChoice.NONE -> "typed words with No change"
        generated != null && !VoiceRecordingFiles.isRecording(generated.relPath) -> "voice file name"
        else -> null
    }
