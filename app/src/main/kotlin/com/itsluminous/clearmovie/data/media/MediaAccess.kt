package com.itsluminous.clearmovie.data.media

import android.content.ContentResolver
import android.net.Uri
import androidx.core.net.toUri
import com.itsluminous.clearmovie.data.db.ClearMovieDatabase
import com.itsluminous.clearmovie.data.db.MediaGrantEntity
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.files.SafeFileName
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.Clip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.EndingClip
import com.itsluminous.clearmovie.domain.model.IntroClip
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.playedMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** One link of an intake and what will happen to it. */
data class PlannedItem(
    val source: Uri,
    val resolution: Resolution,
)

/** What an intake will do, before anything is copied. */
data class IntakePlan(
    val items: List<PlannedItem>,
    val budget: CopyBudget.Verdict,
) {
    val toCopy: List<Resolution.NeedsCopy> get() = items.mapNotNull { it.resolution as? Resolution.NeedsCopy }
    val copyBytes: Long get() = toCopy.sumOf { it.info.sizeBytes ?: CopyBudget.UNKNOWN_SIZE_GUESS }
    val unreadableCount: Int get() = items.count { it.resolution is Resolution.Unreadable }
}

/** One item after the intake: its [ref], or null when it could not be kept. */
data class IntakeItem(
    val source: Uri,
    val ref: MediaRef?,
    val info: SourceInfo?,
)

/** Whether a clip's media can be opened right now. */
enum class MediaStatus {
    AVAILABLE,

    /** Deleted or moved: the timeline shows the clip in the error colour with Replace first, and export waits. */
    MISSING,

    /**
     * It may exist, but access was withdrawn (for example photo access turned
     * off, or lowered to selected photos, after a MediaStore link was kept):
     * the editor shows it like [MISSING], and when full access would open it
     * again ([opensWithFullAccess]) says so, with Allow all photos.
     */
    NO_ACCESS,
}

/**
 * Gallery media for projects (ARCHITECTURE section 9): resolving picked and
 * shared links ([plan]), copying what must be copied within the copy budget
 * ([execute]), and finding missing media when a project opens ([check]).
 *
 * The flow for the Photo Picker today, and for shares from cm-share on:
 * `plan` resolves every link at once, while its grant is fresh, and works out
 * the [CopyBudget]; the caller asks the user when the verdict says so; then
 * `execute` persists the grants it used and copies the rest into the
 * project's media folder, with progress. Cancelling `execute` (cancelling its
 * coroutine) deletes every copy that intake made, finished or not.
 */
class MediaAccess(
    private val resolver: ContentResolver,
    private val mediaResolver: MediaResolver,
    private val gateway: MediaStoreGateway,
    private val grants: UriGrants,
    private val copier: MediaCopier,
    private val files: AppFiles,
    private val db: ClearMovieDatabase,
    private val freeBytes: () -> Long,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val randomToken: () -> String = {
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .take(TOKEN_LENGTH)
    },
) {
    /**
     * Links a [plan] has marked or kept as about to be used, with how many
     * plans hold each (the Photo Picker and a share can plan at the same
     * time, and may hold the same link). Changed only under [grantMutex].
     */
    private val pendingGrants = HashMap<String, Int>()

    private fun hold(uri: String) {
        pendingGrants[uri] = (pendingGrants[uri] ?: 0) + 1
    }

    /** Drops one hold on [uri]; true when no plan holds it any more. */
    private fun drop(uri: String): Boolean {
        val left = (pendingGrants[uri] ?: 0) - 1
        if (left > 0) pendingGrants[uri] = left else pendingGrants.remove(uri)
        return left <= 0
    }

    /**
     * Guards the short bookkeeping in [plan] and [reconcileGrants], never a
     * call into another app's provider: a shared link can name any app's
     * provider, and one that hangs must not block every later intake.
     */
    private val grantMutex = Mutex()

    suspend fun plan(
        uris: List<Uri>,
        access: MediaAccessState,
    ): IntakePlan {
        var resolved: List<PlannedItem>? = null
        try {
            return withContext(dispatcher) {
                // Every link is marked pending before it is resolved (which may persist its grant), so
                // reconcileGrants never releases a grant this plan has just taken. Marks this plan added
                // and did not need are dropped again afterwards.
                val marked = uris.map { it.toString() }.toSet()
                grantMutex.withLock { marked.forEach(::hold) }
                val items =
                    try {
                        uris.map { PlannedItem(it, mediaResolver.resolve(it, access)) }.also { resolved = it }
                    } finally {
                        val kept =
                            resolved
                                .orEmpty()
                                .mapNotNullTo(mutableSetOf()) {
                                    (it.resolution as? Resolution.Linked)
                                        ?.takeIf { l ->
                                            l.persistedGrant
                                        }?.uri
                                }
                        withContext(NonCancellable) { grantMutex.withLock { (marked - kept).forEach { drop(it) } } }
                    }
                val copies = items.mapNotNull { (it.resolution as? Resolution.NeedsCopy)?.let { c -> c.info.sizeBytes ?: -1L } }
                IntakePlan(items, CopyBudget.evaluate(copies, freeBytes(), partialAccess = access == MediaAccessState.Partial))
            }
        } catch (e: CancellationException) {
            // Cancelled after links were resolved: give back the grants they took.
            resolved?.let { withContext(NonCancellable) { abandon(IntakePlan(it, CopyBudget.Verdict.Fits)) } }
            throw e
        }
    }

    /**
     * The user turned [plan] down (Choose fewer, or Back): gives back the
     * grants it persisted that no project uses.
     */
    suspend fun abandon(plan: IntakePlan) {
        withContext(dispatcher) {
            plan.items.forEach { item ->
                val linked = item.resolution as? Resolution.Linked ?: return@forEach
                if (!linked.persistedGrant) return@forEach
                // Released only when no other plan still holds it and no project uses it.
                val free = grantMutex.withLock { drop(linked.uri) }
                if (free && db.grants().usersOf(linked.uri) == 0) grants.release(linked.uri)
            }
        }
    }

    /**
     * Releases persisted grants that no project uses and no intake is about
     * to use: left over when the app stopped between [plan] and [execute].
     * Every grant the app persists is for project media or for a preset file
     * used where it is (cm-frame-area), and both are recorded in
     * `media_grants`, so this is safe.
     */
    suspend fun reconcileGrants(persisted: List<String>) {
        withContext(dispatcher) {
            grantMutex.withLock {
                persisted.filter { it !in pendingGrants.keys && db.grants().usersOf(it) == 0 }.forEach(grants::release)
            }
        }
    }

    /**
     * Carries out [plan] for project [projectId], which must already have a
     * row (see `ProjectRepository.createDraft`). [onProgress] gets the bytes
     * copied so far and the total to copy. Items that cannot be read any more
     * come back with a null ref. Throws `CancellationException` when cancelled,
     * after removing this intake's copies.
     */
    suspend fun execute(
        projectId: ProjectId,
        plan: IntakePlan,
        onProgress: (copied: Long, total: Long) -> Unit = { _, _ -> },
    ): List<IntakeItem> =
        withContext(dispatcher) {
            val total = plan.copyBytes
            var done = 0L
            val made = mutableListOf<java.io.File>()
            val addedGrants = mutableListOf<String>()
            try {
                val result =
                    plan.items.map { item ->
                        when (val r = item.resolution) {
                            is Resolution.Linked -> {
                                if (r.persistedGrant) {
                                    if (db.grants().usersOf(r.uri, projectId.value) == 0) {
                                        db.grants().add(MediaGrantEntity(r.uri, projectId.value))
                                        addedGrants += r.uri
                                    }
                                }
                                IntakeItem(item.source, MediaRef.Store(r.uri), r.info)
                            }

                            is Resolution.Unreadable -> {
                                IntakeItem(item.source, null, null)
                            }

                            is Resolution.NeedsCopy -> {
                                val name = SafeFileName.build(randomToken(), r.info.displayName, r.info.mime)
                                val ref = MediaRef.Copied(name)
                                val target = files.copiedFile(projectId, ref)
                                val base = done
                                try {
                                    val copied =
                                        copier.copy(
                                            open = { resolver.openInputStream(r.source) },
                                            target = target,
                                            expectedBytes = r.info.sizeBytes,
                                            maxBytes = MediaCopier.limitFor(r.info.sizeBytes, freeBytes()),
                                        ) { bytes, _ -> onProgress(base + bytes, total) }
                                    made += copied.file
                                    done = base + (r.info.sizeBytes ?: copied.sizeBytes)
                                    IntakeItem(item.source, ref, r.info)
                                } catch (e: CopyFailedException) {
                                    if (e.reason == CopyFailedException.Reason.WRITE_FAILED) throw e
                                    done = base + (r.info.sizeBytes ?: 0L)
                                    IntakeItem(item.source, null, r.info)
                                }
                            }
                        }
                    }
                // Done: this plan's holds go once, now its grants have project rows.
                withContext(NonCancellable) {
                    grantMutex.withLock {
                        plan.items.forEach {
                            (it.resolution as? Resolution.Linked)
                                ?.takeIf { l ->
                                    l.persistedGrant
                                }?.let { l -> drop(l.uri) }
                        }
                    }
                }
                result
            } catch (e: Throwable) {
                // Cancelled, or the phone is full: this intake leaves nothing behind. abandon drops
                // this plan's holds once and releases each grant no project and no other plan uses.
                made.forEach { it.delete() }
                withContext(NonCancellable) {
                    for (uri in addedGrants) db.grants().remove(uri, projectId.value)
                    abandon(plan)
                }
                throw e
            }
        }

    /**
     * The status of every clip in [project] that plays gallery or copied
     * media, given the current photo and video [access].
     */
    suspend fun check(
        project: Project,
        access: MediaAccessState,
    ): Map<ClipId, MediaStatus> =
        withContext(dispatcher) {
            project.tracks
                .flatMap { it.clips }
                .mapNotNull { clip -> clip.mediaRef()?.let { clip.id to status(project.id, it, access) } }
                .toMap()
        }

    /** The clips of [project] whose media is not [MediaStatus.AVAILABLE]. */
    suspend fun missing(
        project: Project,
        access: MediaAccessState,
    ): Map<ClipId, MediaStatus> = check(project, access).filterValues { it != MediaStatus.AVAILABLE }

    /**
     * Whether [ref] in project [projectId] can be opened. Preset slots are
     * checked by `PresetStore`. MediaStore hides items the app may not read
     * instead of refusing, so an empty answer for a MediaStore link without
     * full access (and without a persisted grant) means "no access", not "deleted".
     */
    fun status(
        projectId: ProjectId,
        ref: MediaRef,
        access: MediaAccessState,
    ): MediaStatus =
        when (ref) {
            is MediaRef.Store -> {
                val uri = ref.uri.toUri()
                val granted = grants.isPersisted(ref.uri)
                // Another app's file is opened only when the app holds a grant for it.
                when (gateway.state(uri, mayOpen = granted)) {
                    LinkState.PRESENT -> {
                        MediaStatus.AVAILABLE
                    }

                    LinkState.NO_ACCESS -> {
                        MediaStatus.NO_ACCESS
                    }

                    LinkState.GONE -> {
                        if (MediaStoreGateway.isMediaStore(uri) && !access.isFull &&
                            !granted
                        ) {
                            MediaStatus.NO_ACCESS
                        } else {
                            MediaStatus.MISSING
                        }
                    }
                }
            }

            is MediaRef.Copied -> {
                if (runCatching {
                        files
                            .copiedFile(
                                projectId,
                                ref,
                            ).isFile
                    }.getOrDefault(false)
                ) {
                    MediaStatus.AVAILABLE
                } else {
                    MediaStatus.MISSING
                }
            }

            is MediaRef.Preset -> {
                MediaStatus.AVAILABLE
            }
        }

    companion object {
        const val TOKEN_LENGTH = 8

        /**
         * Whether [ref] opens again once the app may see every photo and video:
         * a MediaStore link to one item outside the audio collection, as kept
         * under full access (images, video, or a photo or video in the file and
         * downloads collections). Such a clip reads [MediaStatus.NO_ACCESS]
         * while access is lowered, and Allow all photos brings it back. Music
         * and sounds are not photo and video access: callers leave out sound
         * items as well.
         */
        fun opensWithFullAccess(ref: MediaRef): Boolean {
            if (ref !is MediaRef.Store) return false
            val uri = ref.uri.toUri()
            return MediaStoreGateway.isMediaStoreItem(uri) && uri.pathSegments.getOrNull(1) != "audio"
        }

        /** The media a clip plays, if any (an intro or ending plays its preset slot unless it was replaced). */
        fun Clip.mediaRef(): MediaRef? =
            when (this) {
                is MediaClip -> media
                is OverlayClip -> media
                is AudioClip -> playedMedia
                is IntroClip -> media
                is EndingClip -> media
                else -> null
            }
    }
}
