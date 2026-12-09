package com.itsluminous.clearmovie.data.project

import com.itsluminous.clearmovie.data.preset.PresetStore
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MainClip
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.appendSounds
import com.itsluminous.clearmovie.domain.model.soundsStartAfterEnd
import com.itsluminous.clearmovie.domain.model.withEffectDefaultsFor
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** The outcome of [ShareDrafts.choose]. */
sealed interface ShareChoice {
    /** The video is ready for the editor. */
    data class Ready(
        val projectId: ProjectId,
    ) : ShareChoice

    /** A preset file is not set up, or was moved or deleted: setup or repair first, then choose again. */
    data object NeedsSetup : ShareChoice

    /** The shared items' video is gone (deleted elsewhere). */
    data object Gone : ShareChoice

    /** It could not be written (the phone is full); nothing changed. */
    data object NotSaved : ShareChoice
}

/** The outcome of [ShareDrafts.addTo] (cm-share-into-movie). */
sealed interface ShareAdd {
    /** The items are in [projectId]; [soundsAfterEnd]: a sound starts at or after its end, so it is not heard yet. */
    data class Added(
        val projectId: ProjectId,
        val soundsAfterEnd: Boolean,
    ) : ShareAdd

    /** The share's draft is gone (deleted elsewhere): nothing is left to add. */
    data object DraftGone : ShareAdd

    /** The video to add to could not be opened (deleted, or damaged); the draft keeps its items. */
    data object TargetGone : ShareAdd

    /** It could not be written (the phone is full); the draft keeps its items and the video what it had. */
    data object NotSaved : ShareAdd

    /** Anything else went wrong; the draft keeps its items and the video what it had. */
    data object Failed : ShareAdd
}

/** The sounds a share's draft holds, by the kind of row they are on, in their order there (cm-share-into-movie). */
fun Project.sharedSounds(): Map<AudioRole, List<AudioClip>> =
    tracks
        .filter { it.type == TrackType.AUDIO && it.presetRole == null && it.audioRole != null }
        .groupBy { it.audioRole!! }
        .mapValues { (_, rows) ->
            rows
                .flatMap { row -> row.clips.filterIsInstance<AudioClip>() }
                // Only plain sounds, as a share makes them: never a voice made from words, or one that follows a span.
                .filter { it.anchor == null && it.voiceOver == null && it.media !is MediaRef.Preset }
                .sortedBy { it.startMs }
        }.filterValues { it.isNotEmpty() }

/**
 * The pending draft of a share (ARCHITECTURE section 11.12): shared items
 * are taken in at once, while their grants last, into a new blank draft that
 * is out of the session (cm-flow D5: only the editor puts a video there). The
 * items are on its MAIN row and written before the preset pick shows, so a
 * rotation or a process death during the pick never loses them, and a draft
 * left behind shows in "My videos" with the items. [choose] then gives the
 * draft the chosen preset's intro, frame and ending, or none, keeping its
 * id, and with it the copies and grants the intake made. Shared sounds are
 * on the draft's music or voice row, and go with the photos and videos
 * (cm-share-into-movie). [addTo] puts them all in one of My videos instead,
 * and drops the draft.
 */
class ShareDrafts
    @Inject
    constructor(
        private val presets: PresetStore,
        private val projects: ProjectRepository,
    ) {
        /** A new empty draft for a share, open but not in the editor; null when it could not be written. */
        suspend fun create(): ProjectId? {
            // Asks for its shape too if it is ever opened without choosing a preset (a draft left in My videos).
            val project = ProjectFactory.blank(ProjectId(RandomIds.next()), askShape = true)
            return if (projects.createDraft(project, inEditor = false)) project.id else null
        }

        /**
         * Rebuilds [draft] from [preset]'s track template (or blank, for
         * Start without a preset) with the same id and the same photos and
         * videos, in the same order. A photo takes the preset's photo length
         * and every item its fit, as if it had been added to that preset's
         * video. Choosing again (after Back from setup) starts from the items
         * again, so it never stacks two intros.
         */
        suspend fun choose(
            draft: ProjectId,
            preset: PresetId?,
        ): ShareChoice {
            val opened = projects.open(draft, inEditor = false)
            val current =
                when (opened) {
                    is OpenResult.Opened -> opened.project
                    OpenResult.NotSaved -> return ShareChoice.NotSaved
                    else -> return ShareChoice.Gone
                }
            val base =
                if (preset == null) {
                    ProjectFactory.blank(draft, askShape = true)
                } else {
                    if (!presets.status(preset).isReady) return ShareChoice.NeedsSetup
                    val definition = presets.effectivePreset(preset) ?: return ShareChoice.NeedsSetup
                    try {
                        ProjectFactory.fromPreset(draft, definition, presets.presetMedia(preset))
                    } catch (e: IllegalArgumentException) {
                        // A bound file with an unusable length: choosing it again repairs it.
                        return ShareChoice.NeedsSetup
                    }
                }
            // The shared items are new to the chosen preset, so they take its effect defaults.
            val items = userItems(current, base)
            val next = base.copy(name = current.name).withShared(items, current.sharedSounds())
            if (!projects.update { next }) return ShareChoice.NotSaved
            return if (projects.flush()) ShareChoice.Ready(draft) else ShareChoice.NotSaved
        }

        /**
         * Puts [draft]'s photos and videos at the end of [target] (one of My
         * videos), after its last photo or video and before a video ending,
         * and its sounds after the last sound of their kind there (see
         * `appendSounds`), as [target]'s own new items: its photo length,
         * fit and effect defaults. The draft's copies and grants are handed
         * to [target] first ([ProjectRepository.shareMedia]), and the draft is
         * deleted once [target] is written. When [target] cannot be opened or
         * written, the draft stays as it was, items and all, and [target] as
         * it was.
         *
         * It is safe to repeat: the items keep their ids, so a [target] that
         * already holds them (the app stopped after writing it and before the
         * draft went) is not given them twice; only the draft is dropped.
         * Once the hand-over starts it is never cut off half way.
         */
        suspend fun addTo(
            draft: ProjectId,
            target: ProjectId,
        ): ShareAdd {
            if (draft == target) return ShareAdd.TargetGone
            val current =
                when (val opened = projects.open(draft, inEditor = false)) {
                    is OpenResult.Opened -> opened.project
                    OpenResult.NotSaved -> return ShareAdd.NotSaved
                    else -> return ShareAdd.DraftGone
                }
            val into =
                when (val opened = projects.open(target, inEditor = false)) {
                    is OpenResult.Opened -> opened.project
                    OpenResult.NotSaved -> return ShareAdd.NotSaved
                    else -> return ShareAdd.TargetGone
                }
            val items = userItems(current, into)
            val sounds = current.sharedSounds()
            val ids = items.map { it.id } + sounds.values.flatten().map { it.id }
            if (ids.any { into.clip(it) != null }) {
                // Handed over already: only the draft is left to drop.
                projects.delete(draft)
                return ShareAdd.Added(target, into.soundsStartAfterEnd(ids))
            }
            return withContext(NonCancellable) { handOver(draft, target, into, items, sounds, ids) }
        }

        private suspend fun handOver(
            draft: ProjectId,
            target: ProjectId,
            into: Project,
            items: List<MainClip>,
            sounds: Map<AudioRole, List<AudioClip>>,
            ids: List<ClipId>,
        ): ShareAdd {
            val refs = items.mapNotNull { (it as? MediaClip)?.media } + sounds.values.flatten().map { it.media }
            val moved = projects.shareMedia(draft, target, refs) ?: return ShareAdd.NotSaved
            val placed =
                try {
                    into.withShared(
                        items.map { it.withMedia(moved) },
                        sounds.mapValues { (_, list) -> list.map { it.copy(media = moved[it.media]) } },
                    )
                } catch (e: IllegalArgumentException) {
                    // A draft the model will not take as it is (never made by a share): nothing changes.
                    projects.undoShare(moved)
                    return ShareAdd.Failed
                }
            val shown = projects.open.value?.id == target && projects.update { if (it.id == target) placed else it }
            if (!shown || !projects.flush()) {
                // Nothing of the draft's goes missing or twice: [target] goes back to what it had, and the draft keeps its items.
                if (shown) projects.update { if (it.id == target) into else it }
                projects.undoShare(moved)
                return if (shown) ShareAdd.NotSaved else ShareAdd.Failed
            }
            // A draft that cannot be deleted now (the phone is full) stays in My videos, holding only items [target] has
            // too; deleting it there, or sharing it into [target] again, adds nothing twice.
            projects.delete(draft)
            return ShareAdd.Added(target, placed.soundsStartAfterEnd(ids))
        }

        /** Throws away a share's draft the user backed out of, with its copies. */
        suspend fun discard(draft: ProjectId) {
            projects.delete(draft)
        }

        private fun userItems(
            from: Project,
            base: Project,
        ): List<MainClip> =
            from.mainClips.mapNotNull {
                when (it) {
                    is PhotoClip -> {
                        PhotoClip(it.id, it.media, base.photoDurationMs, fit = base.defaultFit)
                    }

                    is VideoClip -> {
                        VideoClip(it.id, it.media, sourceDurationMs = it.sourceDurationMs, fit = base.defaultFit, hasSound = it.hasSound)
                    }

                    else -> {
                        null
                    }
                }
            }

        /** [items] at the end of MAIN, taking this video's effect defaults, then [sounds] after the last sound of their kind. */
        private fun Project.withShared(
            items: List<MainClip>,
            sounds: Map<AudioRole, List<AudioClip>>,
        ): Project {
            // The transition into the first item moves where the photos and videos start, so it comes before the sounds.
            var p = addToMain(items).withEffectDefaultsFor(items.map { it.id })
            for (role in AudioRole.entries) p = p.appendSounds(sounds[role].orEmpty(), role)
            return p
        }

        private fun MainClip.withMedia(moved: SharedMedia): MainClip =
            when (this) {
                is PhotoClip -> copy(media = moved[media])
                is VideoClip -> copy(media = moved[media])
                else -> this
            }
    }
