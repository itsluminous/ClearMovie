package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Upgrades stored project JSON from older schema versions, one version at a
 * time: `steps[n]` turns version n into version n + 1 (ARCHITECTURE section
 * 6.3). The app's own steps are [APP_STEPS].
 */
class ProjectMigrations(
    val currentVersion: Int = CURRENT_VERSION,
    private val steps: Map<Int, (JsonObject) -> JsonObject> = APP_STEPS,
    val oldestVersion: Int = (steps.keys.minOrNull() ?: currentVersion).coerceAtMost(currentVersion),
) {
    init {
        require((oldestVersion until currentVersion).all { it in steps }) { "every version from the oldest needs a step" }
    }

    /** [json] at [version], brought to [currentVersion]. */
    fun upgrade(
        json: JsonObject,
        version: Int,
    ): JsonObject {
        require(version in oldestVersion..currentVersion) { "no migration from version $version" }
        var result = json
        for (v in version until currentVersion) result = steps.getValue(v)(result)
        return result
    }

    companion object {
        /**
         * 2 (cm-captions): a caption may be attached to a photo or video
         * (`TextClip.attachedTo`). 3 (cm-aspect-ratio): the video's `shape`,
         * and `askShape`. 4 (cm-timeline-handles): a caption's or a
         * preset item's side detached by its handle (`detachedStartMs`,
         * `detachedEndMs`), and a music row's `lowerToDb`. 5
         * (cm-timeline-handles): a dragged side is a distance from its
         * item's edge rather than a time in the video. 6 (cm-frame-audio): a
         * frame's `volumeDb`, the level of the frame video's own sound. 7
         * (cm-voice-ducking): Lower for talk (`lowerWhenTalking`,
         * `lowerToDb`) on photo-and-video rows too. 8 (cm-voice-choice): a
         * voice item's words spoken in another voice (`voiceOver`). 9
         * (cm-voice-phone-tts): a voice may be one of the phone's own
         * (`phone:...`), Piper's (`piper_...`, cm-voice-piper) or Gemini's
         * (`gemini_...`, cm-voice-gemini). 10 (cm-ending-audio): a spoken
         * ending is the closing message alone, pinned to the end of the
         * video, with no held last frame on MAIN. 11
         * (cm-frame-item-controls): a frame has a video's controls (its
         * `trimStartMs`, `trimEndMs`, `speed`, `phaseMs`, `rotation`, and
         * its sound's `fadeInMs` and `fadeOutMs`), and the preset frame plays
         * its own sound, with no frame music row. 12 (cm-pip-touch): a
         * picture-in-picture item dragged on the preview has a place of its
         * own (`spot`) instead of a corner. 13 (cm-split-screen): a
         * picture-in-picture item may share the picture with the main row,
         * side by side or one above the other (`sideBySide`). 14
         * (cm-pip-shapes): a picture-in-picture item's `shape` (a rectangle, a
         * circle or a cloud) and its rectangle's `orientation` (landscape or
         * portrait). 15 (cm-place-others): a photo or video on MAIN zoomed
         * and moved in its picture area (`view`), and a frame moved or made
         * smaller (`place`). 16 (cm-more-animations): a start animation may
         * repeat (`repeat`), and Swivel and the TV news animations.
         */
        const val CURRENT_VERSION = 16

        /**
         * 1 to 2: nothing to rewrite. A version 1 caption has no `attachedTo`,
         * so it reads as a free caption and keeps its own times, exactly as
         * version 1 played it.
         *
         * 2 to 3: every older video was 16:9, so it is written as landscape
         * (and never asks for a shape). An older app refuses a version 3
         * file rather than show an upright video sideways.
         *
         * 3 to 4: nothing to rewrite. No older side is detached and no older
         * row has its own talk level, so every item follows and every row
         * ducks exactly as before. An older app refuses a version 4 file
         * rather than drop a detached side without a word.
         *
         * 4 to 5: `detachedStartMs` and `detachedEndMs` are renamed
         * `detachedStartOffsetMs` and `detachedEndOffsetMs`; their times are
         * made distances from the item's edges after reading
         * (`withDetachedSidesAsDistances`), since that needs the item's span.
         * Only unreleased builds wrote schema 4.
         *
         * 5 to 6: nothing to rewrite. An older frame has no `volumeDb`, so it
         * reads at the default, the preset frame music's level: a frame the
         * user added now plays its own sound, which older versions dropped.
         * An older app refuses a version 6 file rather than drop a frame's
         * volume without a word.
         *
         * 6 to 7: nothing to rewrite. Every older row was written with
         * `lowerWhenTalking` (true unless the user turned a music or frame
         * row's Lower for talk off), so a choice the user made is kept, and
         * rows that never had the choice take the new default: videos'
         * own sound is lowered under voices and a frame's sound under
         * music. An older app refuses a version 7 file rather than drop a
         * photo-and-video row's Lower for talk without a word.
         *
         * 7 to 8: nothing to rewrite. No older sound has a `voiceOver`, so
         * every voice item plays its recording as before. An older app
         * refuses a version 8 file rather than play a recording in place of
         * the voice the user chose without a word.
         *
         * 8 to 9: nothing to rewrite. Every older voice is one of the voice
         * pack's, which version 9 reads the same. An older app refuses a
         * version 9 file rather than fail on a phone, Piper or Gemini voice it
         * does not know.
         *
         * 9 to 10: nothing to rewrite in the JSON. After reading, a spoken
         * ending's held last frame leaves MAIN and the closing message is
         * pinned to the end of the video (`withSpokenEndingPinned`), since
         * that needs the model. An older app refuses a version 10 file rather
         * than play the closing message over a video with no time left for it.
         *
         * 10 to 11: nothing to rewrite in the JSON. An older frame has no
         * trim, speed, turn or fades, so it reads at the defaults and plays
         * all of its file as before. After reading, the frame music row's
         * sound moves onto the preset frame where that plays the same
         * (`withFrameSoundFolded`), since that needs the model. An older app
         * refuses a version 11 file rather than drop a frame's trim, speed,
         * turn or sound without a word.
         *
         * 11 to 12: nothing to rewrite. An older picture-in-picture item has
         * no `spot`, so it stays in its corner at its size: the same
         * rectangle as before, in the preview and in the export. An older app
         * refuses a version 12 file rather than put a picture the user
         * dragged back in its corner without a word.
         *
         * 12 to 13: nothing to rewrite. An older picture-in-picture item has
         * no `sideBySide`, so it stays a small picture where it was, and the
         * main row fills the window as before. An older app refuses a version
         * 13 file rather than show two videos the user put side by side as a
         * small picture over the other without a word.
         *
         * 13 to 14: nothing to rewrite. An older picture-in-picture item has
         * no `shape` or `orientation`, so it reads as the landscape
         * rectangle it always was, at the same place and size. An older app
         * refuses a version 14 file rather than show a circle or a cloud as
         * a rectangle without a word.
         *
         * 14 to 15: nothing to rewrite. An older photo or video has no
         * `view` and an older frame no `place`, so each is drawn where and
         * as large as before, in the preview and in the export. An older app
         * refuses a version 15 file rather than show a picture the user
         * zoomed, or a frame the user moved, as it was without a word.
         *
         * 15 to 16: nothing to rewrite. No older animation has a `repeat`, so
         * each plays once, as before. An older app refuses a version 16 file
         * rather than play a repeating animation once without a word, or
         * meet an animation it does not know (Swivel and the TV news ones).
         */
        val APP_STEPS: Map<Int, (JsonObject) -> JsonObject> =
            mapOf(
                1 to { old -> old },
                2 to { old -> JsonObject(old + mapOf("shape" to JsonPrimitive("landscape"), "askShape" to JsonPrimitive(false))) },
                3 to { old -> old },
                4 to { old -> renameDetachedSides(old) },
                5 to { old -> old },
                6 to { old -> old },
                7 to { old -> old },
                8 to { old -> old },
                9 to { old -> old },
                10 to { old -> old },
                11 to { old -> old },
                12 to { old -> old },
                13 to { old -> old },
                14 to { old -> old },
                15 to { old -> old },
            )
    }
}

private val DETACHED_KEYS = mapOf("detachedStartMs" to "detachedStartOffsetMs", "detachedEndMs" to "detachedEndOffsetMs")

private fun JsonObject.renamed(): JsonObject =
    if (keys.none { it in DETACHED_KEYS }) this else JsonObject(entries.associate { (k, v) -> (DETACHED_KEYS[k] ?: k) to v })

/**
 * The voice the voice sheet starts at (`voicePick`, `defaultVoiceLanguage`, cm-voice-pick-sheet), as
 * this version can read it: a pick or language it does not know (a later app's voice or language,
 * written in the same schema) is left out, so the video opens with the preset's default instead of
 * being refused. They choose only where the sheet starts, never what the video plays.
 */
internal fun JsonObject.withKnownVoicePrefs(): JsonObject {
    fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content
    val drop = mutableSetOf<String>()
    if (containsKey(VOICE_PICK_KEY)) {
        val pick = this[VOICE_PICK_KEY] as? JsonObject
        val known =
            pick != null &&
                VoiceChoice.fromId(text(pick["voice"])) != null &&
                SpokenLanguage.fromId(text(pick["language"])) != null
        if (!known) drop += VOICE_PICK_KEY
    }
    if (containsKey(DEFAULT_VOICE_LANGUAGE_KEY) && SpokenLanguage.fromId(text(this[DEFAULT_VOICE_LANGUAGE_KEY])) == null) {
        drop += DEFAULT_VOICE_LANGUAGE_KEY
    }
    return if (drop.isEmpty()) this else JsonObject(this - drop)
}

private const val VOICE_PICK_KEY = "voicePick"
private const val DEFAULT_VOICE_LANGUAGE_KEY = "defaultVoiceLanguage"

/** Schema 4 to 5: the detached-side keys of every clip and caption attachment, renamed (values unchanged). */
private fun renameDetachedSides(old: JsonObject): JsonObject {
    val tracks = old["tracks"] as? JsonArray ?: return old
    val renamed =
        JsonArray(
            tracks.map { t ->
                val track = t as? JsonObject ?: return@map t
                val clips = track["clips"] as? JsonArray ?: return@map t
                JsonObject(
                    track +
                        (
                            "clips" to
                                JsonArray(
                                    clips.map { c ->
                                        val clip = (c as? JsonObject)?.renamed() ?: return@map c
                                        val a = clip["attachedTo"] as? JsonObject
                                        if (a == null) clip else JsonObject(clip + ("attachedTo" to a.renamed()))
                                    },
                                )
                        ),
                )
            },
        )
    return JsonObject(old + ("tracks" to renamed))
}

/** The outcome of reading stored project JSON. */
sealed interface ProjectDecodeResult {
    data class Ok(
        val project: Project,
        /** The version the JSON was written in, before any migration. */
        val fromVersion: Int,
        /**
         * True when values the model derives (anchored spans, fitted
         * transitions, animations, fades) had to be worked out again; the
         * caller should save the project back.
         */
        val repaired: Boolean = false,
    ) : ProjectDecodeResult

    data class Failed(
        val reason: Reason,
        val detail: String,
    ) : ProjectDecodeResult

    enum class Reason {
        /** Larger than any real project. */
        TOO_LARGE,

        /** Not JSON, or not shaped like a project. */
        MALFORMED,

        /** Written by a newer version of the app. */
        NEWER_VERSION,

        /** An old version with no migration path. */
        UNSUPPORTED_VERSION,

        /** Readable, but breaks an invariant (see `validate`). */
        INVALID,
    }
}

/**
 * Project JSON (stored by cm-storage in Room). The form is canonical: keys in
 * declaration order, every value written (only nulls are left out),
 * four-space indentation and `schemaVersion` first, so the same project
 * always gives the same bytes and golden fixtures can be compared byte for
 * byte. When reading, optional fields may be absent and take their
 * defaults, and unknown fields are ignored. Values the model derives are
 * worked out again if they are stale (see [ProjectDecodeResult.Ok.repaired]);
 * a project that is too large, malformed, from a newer app or otherwise
 * invalid is refused with a reason, never half-loaded.
 */
class ProjectCodec(
    private val migrations: ProjectMigrations = ProjectMigrations(),
) {
    fun encode(project: Project): String {
        val body = json.encodeToJsonElement(Project.serializer(), project).jsonObject
        val versioned = JsonObject(linkedMapOf<String, JsonElement>(VERSION_KEY to JsonPrimitive(migrations.currentVersion)) + body)
        return json.encodeToString(JsonElement.serializer(), versioned) + "\n"
    }

    fun decode(text: String): ProjectDecodeResult {
        if (text.length > MAX_CHARS) return failed(ProjectDecodeResult.Reason.TOO_LARGE, "${text.length} characters")
        if (JsonGuard.nestsDeeperThan(text)) return failed(ProjectDecodeResult.Reason.MALFORMED, "nested too deeply")
        val root =
            try {
                json.parseToJsonElement(text)
            } catch (e: SerializationException) {
                return failed(ProjectDecodeResult.Reason.MALFORMED, "not JSON")
            }
        if (root !is JsonObject) return failed(ProjectDecodeResult.Reason.MALFORMED, "not an object")
        val version =
            (root[VERSION_KEY] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                ?: return failed(ProjectDecodeResult.Reason.MALFORMED, "no schemaVersion")
        if (version > migrations.currentVersion) return failed(ProjectDecodeResult.Reason.NEWER_VERSION, "version $version")
        if (version < migrations.oldestVersion) return failed(ProjectDecodeResult.Reason.UNSUPPORTED_VERSION, "version $version")
        val upgraded =
            try {
                migrations.upgrade(JsonObject(root - VERSION_KEY), version)
            } catch (e: RuntimeException) {
                // A migration step reads old JSON that may be damaged; whatever it
                // throws is a refusal, never a crash.
                return failed(ProjectDecodeResult.Reason.MALFORMED, "could not upgrade from version $version")
            }
        val decoded =
            try {
                json.decodeFromJsonElement(Project.serializer(), upgraded.withKnownVoicePrefs())
            } catch (e: IllegalArgumentException) {
                // SerializationException is an IllegalArgumentException, and so are
                // the checks in the model's constructors (ids, media references).
                return failed(ProjectDecodeResult.Reason.MALFORMED, e.message.orEmpty().take(200))
            }
        // Schema 4 kept a dragged side as its time in the video; the model keeps it as a distance from the item's edge.
        val read = if (version == 4) decoded.withDetachedSidesAsDistances() else decoded
        // Before schema 10 a spoken ending held the last frame on MAIN; it is now the closing message alone. The
        // user's items over that frame move with the speech, unless that leaves the project unreadable: then they
        // stay where they were, as they would without the move, rather than the video being refused.
        // Before schema 11 the preset frame's sound was a frame music row; the frame plays it now, where it can.
        val folded = if (version < FRAME_SOUND_FOLDED) read.withFrameSoundFolded() else read
        if (version >= SPOKEN_ENDING_PINNED) return settle(folded, read, version)
        val moved = folded.withSpokenEndingPinned(moveTail = true)
        val first = settle(moved, read, version)
        if (first is ProjectDecodeResult.Ok) return first
        val unmoved = folded.withSpokenEndingPinned(moveTail = false)
        // Refused without the move too: the reason is the file's own, not one the move made.
        return if (unmoved == moved) first else settle(unmoved, read, version)
    }

    /** [pinned] (made from [read] by the readings above) as it loads: valid, repaired, or refused with its problems. */
    private fun settle(
        pinned: Project,
        read: Project,
        version: Int,
    ): ProjectDecodeResult {
        // A voice item stored mid-way by an earlier build plays its recording (the words are kept).
        val project = pinned.withVoicesThatPlay()
        val problems = project.validate()
        if (problems.isEmpty()) return ProjectDecodeResult.Ok(project, version, repaired = project !== read)
        // Values the model derives (spans that follow MAIN, fitted transitions,
        // animations and fades) may be stale if an app update changed how they
        // are worked out. Re-deriving them repairs that. The repair never moves,
        // adds or drops a row or clip; anything else that is wrong is refused.
        val repaired =
            try {
                project.normalized(relocate = false).takeIf { it.validate().isEmpty() && it.sameItemsAs(project) }
            } catch (e: RuntimeException) {
                null
            }
        return if (repaired != null) {
            ProjectDecodeResult.Ok(repaired, version, repaired = true)
        } else {
            failed(ProjectDecodeResult.Reason.INVALID, problems.joinToString { it.detail }.take(500))
        }
    }

    // The same rows with the same items: a repair may re-sort a row by time (a caption that follows its
    // item can pass a free one), but never moves an item to another row, adds one or drops one.
    private fun Project.sameItemsAs(other: Project): Boolean =
        tracks.map { t -> t.id to t.clips.map { it.id }.toSet() } == other.tracks.map { t -> t.id to t.clips.map { it.id }.toSet() }

    private fun failed(
        reason: ProjectDecodeResult.Reason,
        detail: String,
    ) = ProjectDecodeResult.Failed(reason, detail)

    companion object {
        /** A project with thousands of clips is still well under this. */
        const val MAX_CHARS = 4 * 1024 * 1024
        private const val VERSION_KEY = "schemaVersion"

        /** The first schema in which a spoken ending is the closing message alone (cm-ending-audio). */
        private const val SPOKEN_ENDING_PINNED = 10

        /** The first schema in which the preset frame plays its own sound, with no frame music row (cm-frame-item-controls). */
        private const val FRAME_SOUND_FOLDED = 11

        internal val json =
            Json {
                prettyPrint = true
                // Every value is written, defaults included, so a stored project
                // never changes meaning when a default in the code changes later.
                encodeDefaults = true
                explicitNulls = false
                ignoreUnknownKeys = true
                classDiscriminator = "type"
            }
    }
}
