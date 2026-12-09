package com.itsluminous.clearmovie.ui.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.db.ClearMovieDatabase
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.media.CaptureTimeReader
import com.itsluminous.clearmovie.data.media.MediaAccess
import com.itsluminous.clearmovie.data.media.MediaAccessState
import com.itsluminous.clearmovie.data.media.MediaCopier
import com.itsluminous.clearmovie.data.media.MediaFacts
import com.itsluminous.clearmovie.data.media.MediaFactsProbe
import com.itsluminous.clearmovie.data.media.MediaResolver
import com.itsluminous.clearmovie.data.media.MediaStoreGateway
import com.itsluminous.clearmovie.data.media.PendingShare
import com.itsluminous.clearmovie.data.media.ResolverShareProbe
import com.itsluminous.clearmovie.data.media.ShareLinks
import com.itsluminous.clearmovie.data.media.ShareProbe
import com.itsluminous.clearmovie.data.preset.FrameSample
import com.itsluminous.clearmovie.data.preset.PresetStore
import com.itsluminous.clearmovie.data.preset.PresetStoreTest
import com.itsluminous.clearmovie.data.project.LaunchDecision
import com.itsluminous.clearmovie.data.project.ProjectRepository
import com.itsluminous.clearmovie.data.project.ShareDrafts
import com.itsluminous.clearmovie.data.settings.SettingsRepository
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.EndingClip
import com.itsluminous.clearmovie.domain.model.IntroClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.appendSounds
import com.itsluminous.clearmovie.domain.model.closingMessage
import com.itsluminous.clearmovie.domain.model.contentStartMs
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.domain.model.totalDurationMs
import com.itsluminous.clearmovie.testing.FakeMediaProvider
import com.itsluminous.clearmovie.testing.FakeOtherAppProvider
import com.itsluminous.clearmovie.testing.FakeUriGrants
import com.itsluminous.clearmovie.testing.fileDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO

/**
 * ROADMAP cm-share acceptance (Robolectric): a single photo; several; a mix
 * of photos and videos in capture order; a PDF in a mixed share skipped and
 * counted; a revoked link reported, not crashed on; another app's file
 * matched by name and size or copied; a share while a video is open asks
 * first; the preset pick and a half-done intake survive a process death; the
 * 100+ notice; and the preset's intro and ending applied to the shared items.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShareViewModelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var store: FakeMediaProvider
    private lateinit var chat: FakeOtherAppProvider
    private lateinit var db: ClearMovieDatabase
    private lateinit var files: AppFiles
    private lateinit var presets: PresetStore
    private val presetProbe = PresetStoreTest.FakeProbe()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scopes = mutableListOf<CoroutineScope>()
    private val grants = FakeUriGrants()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        store = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        chat = Robolectric.setupContentProvider(FakeOtherAppProvider::class.java, CHAT)
        db = fileDatabase(context, File(tmp.root, "db"))
        files = AppFiles(File(tmp.root, "files"), File(tmp.root, "cache"))
        presets =
            PresetStore(
                context.assets,
                context.contentResolver,
                MediaStoreGateway(context),
                db,
                files,
                MediaCopier(Dispatchers.IO, bufferBytes = 4096),
                presetProbe,
                { 50_000_000_000L },
                dispatcher = Dispatchers.IO,
            )
    }

    /** Every view model a test made: stopped before the database closes, so none writes into a closed one afterwards. */
    private val made = CopyOnWriteArrayList<ShareViewModel>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        runBlocking {
            made.forEach { vm -> vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
            withTimeoutOrNull(TIMEOUT_MS) { made.forEach { it.intake.cancelAndJoin() } }
        }
        db.close()
        Dispatchers.resetMain()
        main.close()
    }

    private fun repository() = ProjectRepository(db, files, scope())

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }

    private fun access(): MediaAccess {
        val gateway = MediaStoreGateway(context)
        return MediaAccess(
            context.contentResolver,
            MediaResolver(gateway, grants, context.packageName),
            gateway,
            grants,
            MediaCopier(),
            files,
            db,
            { 50_000_000_000L },
        )
    }

    /** Photos by type; a video plays 5 s, a sound 4 s. */
    private val probe =
        MediaFactsProbe { _, _, mime ->
            when {
                mime?.startsWith("image/") == true -> MediaFacts(null, hasVideo = false, hasAudio = false, isImage = true)
                mime?.startsWith("video/") == true -> MediaFacts(5_000, hasVideo = true, hasAudio = true, isImage = false)
                mime?.startsWith("audio/") == true -> MediaFacts(SOUND_MS, hasVideo = false, hasAudio = true, isImage = false)
                else -> null
            }
        }

    /** The provider's capture date, as `AndroidCaptureTimeReader` reads first. */
    private val times = CaptureTimeReader { _, item -> item.info?.dateTakenMs }

    private val settings =
        object : SettingsRepository {
            override val settings = flowOf(AppSettings())
            override val mediaAccessAsked = flowOf(true)

            override suspend fun setMediaAccessAsked() = Unit

            override suspend fun setThemeMode(mode: ThemeMode) = Unit

            override suspend fun setDynamicColor(enabled: Boolean) = Unit
        }

    private val pendingFile get() = File(tmp.root, "share/pending.links")

    private class Made(
        val vm: ShareViewModel,
        val nav: MutableList<ShareNav>,
    )

    private fun make(
        repo: ProjectRepository,
        saved: SavedStateHandle = SavedStateHandle(),
        shareProbe: ShareProbe = ResolverShareProbe(context.contentResolver),
    ): Made {
        val vm =
            runBlocking(main) {
                ShareViewModel(
                    saved,
                    repo,
                    access(),
                    probe,
                    times,
                    shareProbe,
                    ShareDrafts(presets, repo),
                    PendingShare(pendingFile),
                    settings,
                    Dispatchers.IO,
                )
            }
        made += vm
        val nav = CopyOnWriteArrayList<ShareNav>()
        scope().launch { vm.nav.collect { nav += it } }
        return Made(vm, nav)
    }

    private fun send(vararg uris: Uri): Intent =
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.toList()))
            clipData = ClipData.newRawUri(null, uris.first()).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
        }

    private inline fun <reified T : ShareState> Made.await(): T =
        runBlocking { withTimeout(TIMEOUT_MS) { vm.state.first { it is T } } as T }

    private fun Made.awaitNav(predicate: (ShareNav) -> Boolean) =
        runBlocking {
            withTimeout(TIMEOUT_MS) {
                while (nav.none(predicate)) kotlinx.coroutines.delay(10)
            }
        }

    private fun Made.on(block: ShareViewModel.() -> Unit) = runBlocking(main) { vm.block() }

    /**
     * Whether the pending share's file is gone, waiting up to [TIMEOUT_MS] for it: the view model
     * clears it on its own file thread after the flow ends, so a check made at once can beat it.
     */
    private fun pendingFileGone(): Boolean =
        runBlocking { withTimeoutOrNull(TIMEOUT_MS) { while (pendingFile.exists()) kotlinx.coroutines.delay(10) } } != null

    /**
     * Holds the main thread for [STALL_MS] the first time [flow] shows a value matching [predicate]
     * there. A collector on [Dispatchers.Unconfined] runs inside the setter, so the hold falls in the
     * middle of the view model's work on the main thread, as a slow runner's main thread can stall
     * (a GC pause, a JIT compile). A process-death copy of the saved state must still see all of it.
     */
    private fun <T> stallMainOnce(
        flow: Flow<T>,
        predicate: (T) -> Boolean,
    ) {
        val mainThread = runBlocking(main) { Thread.currentThread() }
        val held = AtomicBoolean(false)
        scope().launch(Dispatchers.Unconfined) {
            flow.collect {
                if (Thread.currentThread() == mainThread && predicate(it) && held.compareAndSet(false, true)) Thread.sleep(STALL_MS)
            }
        }
    }

    /**
     * The saved state as Android hands it to the new process. Android saves it on the main thread,
     * between two pieces of the view model's work there, so the copy is made on [main] too: copied
     * from the test thread, it could catch [ShareViewModel] after it published a state and before it
     * saved it (on a slow runner), and the new view model would then come back to nothing.
     */
    private fun afterProcessDeath(saved: SavedStateHandle): SavedStateHandle =
        SavedStateHandle(runBlocking(main) { saved.keys().associateWith { saved.get<Any>(it) } })

    /** Receives [intent] and, for a new video, settles the access question as the preset pick does. */
    private fun Made.share(
        intent: Intent,
        access: MediaAccessState = MediaAccessState.Full,
    ): ShareState {
        val before = vm.state.value
        on { receive(intent) }
        // A share while a video is open is sorted first, with a Preparing note, before its first question.
        val first =
            runBlocking {
                withTimeout(TIMEOUT_MS) { vm.state.first { it != before && !(it is ShareState.Preparing && it.target != null) } }
            }
        if (first is ShareState.Waiting) on { begin(access) }
        return first
    }

    private fun photo(
        name: String,
        taken: Long? = null,
    ) = store.addMedia(name, 10, dateTaken = taken)

    private fun video(
        name: String,
        taken: Long? = null,
    ) = store.addMedia(name, 10, video = true, dateTaken = taken)

    @Test
    fun `a single photo is taken in at once and waits on the share's preset pick`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val a = photo("a.jpg", taken = 1)

            assertThat(m.share(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, a))).isEqualTo(ShareState.Waiting(1, null))
            val ready = m.await<ShareState.Ready>()

            assertThat(ready.items).isEqualTo(1)
            assertThat(ready.notes.any).isFalse()
            assertThat(m.nav).contains(ShareNav.ToPick)
            val draft = repo.projectList().single()
            assertThat(draft.id).isEqualTo(ready.draft)
            assertThat(
                repo.open.value!!
                    .mainClips
                    .map { (it as PhotoClip).media },
            ).containsExactly(MediaRef.Store(a.toString()))
            // cm-flow D5: only the editor puts a video in the session.
            assertThat(repo.launchDecision()).isEqualTo(LaunchDecision.Home)
            assertThat(pendingFileGone()).isTrue()
        }

    @Test
    fun `a mix of photos and videos goes in capture order, undated items keep their place, and a PDF is skipped and counted`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val v20 = video("v20.mp4", taken = 20)
            val p30 = photo("p30.jpg", taken = 30)
            val pdf = Uri.parse("content://$CHAT/files/doc.pdf")
            chat.add(FakeMediaProvider.Row(pdf, "doc.pdf", 10, "application/pdf", bytes = ByteArray(10)))
            val undated = photo("undated.jpg")
            val p10 = photo("p10.jpg", taken = 10)

            m.share(send(v20, p30, pdf, undated, p10))
            val ready = m.await<ShareState.Ready>()

            assertThat(ready.items).isEqualTo(4)
            assertThat(ready.notes).isEqualTo(ShareNotes(notMedia = 1))
            val clips = repo.open.value!!.mainClips
            assertThat(clips.map { (it as? PhotoClip)?.media ?: (it as VideoClip).media })
                .containsExactly(
                    MediaRef.Store(p10.toString()),
                    MediaRef.Store(v20.toString()),
                    MediaRef.Store(undated.toString()),
                    MediaRef.Store(p30.toString()),
                ).inOrder()
            assertThat(clips[1]).isInstanceOf(VideoClip::class.java)
        }

    @Test
    fun `a link whose grant is gone is counted, and a share of only such links adds nothing and leaves no draft`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val revoked = Uri.parse("content://$CHAT/files/gone.jpg")
            chat.add(FakeMediaProvider.Row(revoked, "gone.jpg", 10, "image/jpeg", bytes = ByteArray(10)))
            chat.forbidden += revoked.toString()

            m.share(send(revoked))
            val nothing = m.await<ShareState.Nothing>()

            assertThat(nothing.notes.unreadable).isEqualTo(1)
            assertThat(repo.projectList()).isEmpty()
            m.on { dismiss() }
            m.awaitNav { it == ShareNav.Home }

            // Beside a good one, the revoked link is reported on the pick.
            val good = photo("ok.jpg")
            m.share(send(good, revoked))
            val ready = m.await<ShareState.Ready>()
            assertThat(ready.items).isEqualTo(1)
            assertThat(ready.notes.unreadable).isEqualTo(1)
        }

    @Test
    fun `another app's file is linked to the same item in MediaStore, else copied while the share's grant lasts`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val inGallery = photo("party.jpg")
            val viaChat = Uri.parse("content://$CHAT/files/party.jpg")
            chat.add(FakeMediaProvider.Row(viaChat, "party.jpg", 10, "image/jpeg", bytes = ByteArray(10) { 7 }))
            val chatOnly = Uri.parse("content://$CHAT/files/forwarded.jpg")
            chat.add(FakeMediaProvider.Row(chatOnly, "forwarded.jpg", 12, "image/jpeg", bytes = ByteArray(12) { 9 }))

            m.share(send(viaChat, chatOnly))
            val ready = m.await<ShareState.Ready>()

            val media =
                repo.open.value!!
                    .mainClips
                    .map { (it as PhotoClip).media }
            assertThat(media[0]).isEqualTo(MediaRef.Store(inGallery.toString()))
            val copied = media[1] as MediaRef.Copied
            assertThat(files.copiedFile(ready.draft, copied).readBytes()).isEqualTo(ByteArray(12) { 9 })
        }

    @Test
    fun `a share while a video is open in the editor asks, and Add puts the items at its end`() =
        runBlocking<Unit> {
            val repo = repository()
            val open = ProjectId("open1")
            val first = photo("first.jpg")
            val project =
                ProjectFactory
                    .blank(
                        open,
                    ).addToMain(
                        listOf(
                            PhotoClip(
                                com.itsluminous.clearmovie.domain.model
                                    .ClipId("c1"),
                                MediaRef.Store(first.toString()),
                                3000,
                            ),
                        ),
                    )
            assertThat(repo.createDraft(project, inEditor = true)).isTrue()
            val m = make(repo)
            val added = photo("added.jpg")

            assertThat(m.share(send(added))).isEqualTo(ShareState.Asking(1, open))
            m.on { addToOpen() }
            m.on { begin(MediaAccessState.Full) }
            val done = m.await<ShareState.Added>()

            assertThat(done.added).isEqualTo(1)
            m.awaitNav { it == ShareNav.ToEditor(open) }
            assertThat(m.nav).doesNotContain(ShareNav.ToPick)
            val clips =
                repo.open.value!!
                    .mainClips
                    .map { (it as PhotoClip).media }
            assertThat(clips).containsExactly(MediaRef.Store(first.toString()), MediaRef.Store(added.toString())).inOrder()
            assertThat(repo.projectList().map { it.id }).containsExactly(open)
            m.on { dismiss() }
            assertThat(m.vm.state.value).isEqualTo(ShareState.Idle)
        }

    @Test
    fun `Start a new video keeps the open video, saved`() =
        runBlocking<Unit> {
            val repo = repository()
            val open = ProjectId("open2")
            assertThat(repo.createDraft(ProjectFactory.blank(open), inEditor = true)).isTrue()
            val m = make(repo)

            m.share(send(photo("n.jpg")))
            m.on { startNewVideo() }
            m.awaitNav { it == ShareNav.ToPick }
            m.on { begin(MediaAccessState.Full) }
            val ready = m.await<ShareState.Ready>()

            assertThat(ready.draft).isNotEqualTo(open)
            assertThat(repo.projectList().map { it.id }).containsExactly(open, ready.draft)
        }

    @Test
    fun `Cancel on the question drops the share and changes nothing`() =
        runBlocking<Unit> {
            val repo = repository()
            val open = ProjectId("open3")
            assertThat(repo.createDraft(ProjectFactory.blank(open), inEditor = true)).isTrue()
            val m = make(repo)

            m.share(send(photo("x.jpg")))
            m.on { cancel() }

            assertThat(m.vm.state.value).isEqualTo(ShareState.Idle)
            assertThat(repo.projectList().map { it.id }).containsExactly(open)
            assertThat(m.nav).doesNotContain(ShareNav.Home)
            assertThat(pendingFileGone()).isTrue()
        }

    @Test
    fun `the share's preset pick survives a process death with its items`() =
        runBlocking<Unit> {
            val saved = SavedStateHandle()
            val m = make(repository(), saved)
            // The main thread stalls after the pick is published, before its saved state is written.
            stallMainOnce(m.vm.pick) { it != null }
            m.share(send(photo("a.jpg"), photo("b.jpg")))
            val ready = m.await<ShareState.Ready>()

            // The new process: a new repository with nothing open, the saved state as Android hands it back, no new intent.
            val again = make(repository(), afterProcessDeath(saved))
            val restored = again.await<ShareState.Ready>()

            assertThat(restored.draft).isEqualTo(ready.draft)
            assertThat(restored.items).isEqualTo(2)
        }

    @Test
    fun `a process death while taking the items in takes them in again, without the half-made draft`() =
        runBlocking<Unit> {
            val repo = repository()
            val stale = ProjectId("stale")
            assertThat(repo.createDraft(ProjectFactory.blank(stale), inEditor = false)).isTrue()
            files.projectMediaDir(stale).mkdirs()
            File(files.projectMediaDir(stale), "half.jpg.part").writeText("x")
            val a = photo("a.jpg")
            PendingShare(pendingFile).save(listOf(a))
            val saved =
                SavedStateHandle(
                    mapOf(
                        ShareViewModel.KEY_PHASE to ShareViewModel.PHASE_TAKING_IN,
                        ShareViewModel.KEY_DRAFT to stale.value,
                        ShareViewModel.KEY_ON_PICK to true,
                    ),
                )
            val m = make(repository(), saved)

            assertThat(m.await<ShareState.Waiting>()).isEqualTo(ShareState.Waiting(1, null))
            m.on { begin(MediaAccessState.Full) }
            val ready = m.await<ShareState.Ready>()

            assertThat(ready.draft).isNotEqualTo(stale)
            assertThat(ready.items).isEqualTo(1)
            assertThat(repository().projectList().map { it.id }).containsExactly(ready.draft)
            assertThat(files.projectDir(stale).exists()).isFalse()
        }

    @Test
    fun `more than 100 items say how long the video gets first, and Cancel adds nothing`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val many = (1..101).map { photo("p$it.jpg") }.toTypedArray()

            m.share(send(*many))
            val notice = m.await<ShareState.ManyItems>()

            assertThat(notice.count).isEqualTo(101)
            // 101 photos at 3 s: about 5 minutes.
            assertThat(notice.minutes).isEqualTo(5)
            assertThat(repo.projectList()).isEmpty()
            m.on { cancel() }
            m.awaitNav { it == ShareNav.Home }
            assertThat(m.vm.state.value).isEqualTo(ShareState.Idle)
            assertThat(repo.projectList()).isEmpty()

            m.share(send(*many))
            m.await<ShareState.ManyItems>()
            m.on { continueMany() }
            assertThat(m.await<ShareState.Ready>().items).isEqualTo(101)
        }

    @Test
    fun `links past 500 are left out and counted`() =
        runBlocking<Unit> {
            val m = make(repository())
            val uris = (1..503).map { Uri.parse("content://media/external/images/media/${10_000 + it}") }
            uris.forEach { store.add(FakeMediaProvider.Row(it, "${it.lastPathSegment}.jpg", 10, "image/jpeg")) }

            m.share(send(*uris.toTypedArray()))
            m.await<ShareState.ManyItems>().let { assertThat(it.count).isEqualTo(ShareLinks.MAX_ITEMS) }
            m.on { continueMany() }
            val ready = m.await<ShareState.Ready>()

            assertThat(ready.items).isEqualTo(ShareLinks.MAX_ITEMS)
            assertThat(ready.notes.overLimit).isEqualTo(3)
        }

    @Test
    fun `Start without a preset opens the editor, and a preset not set up goes to its setup first`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            m.share(send(photo("a.jpg")))
            val ready = m.await<ShareState.Ready>()

            m.on { choose(PresetId("event-frame")) }
            m.awaitNav { it == ShareNav.ToSetup(PresetId("event-frame"), ready.draft) }
            m.on { choose(null) }
            m.awaitNav { it == ShareNav.ToEditor(ready.draft) }
            assertThat(repo.open.value!!.presetId).isNull()

            m.on { editorShown(ready.draft) }
            assertThat(m.vm.state.value).isEqualTo(ShareState.Idle)
        }

    @Test
    fun `a chosen preset brings its intro, frame and ending around the shared items, which keep their order`() =
        runBlocking<Unit> {
            bindPreset()
            val repo = repository()
            val m = make(repo)
            val a = photo("a.jpg", taken = 1)
            val b = video("b.mp4", taken = 2)
            m.share(send(b, a))
            val ready = m.await<ShareState.Ready>()

            m.on { choose(PresetId("event-frame")) }
            m.awaitNav { it == ShareNav.ToEditor(ready.draft) }

            val project = repo.open.value!!
            assertThat(project.id).isEqualTo(ready.draft)
            assertThat(project.presetId).isEqualTo(PresetId("event-frame"))
            val main = project.main.clips
            assertThat(main.first()).isInstanceOf(IntroClip::class.java)
            // Its spoken ending is the closing message over the last item, not a clip on MAIN (cm-ending-audio).
            assertThat(main.none { it is EndingClip }).isTrue()
            assertThat(project.closingMessage()!!.endMs).isEqualTo(project.totalDurationMs())
            assertThat(main.drop(1).map { (it as? PhotoClip)?.media ?: (it as VideoClip).media })
                .containsExactly(MediaRef.Store(a.toString()), MediaRef.Store(b.toString()))
                .inOrder()
            assertThat(project.tracks.flatMap { it.clips }.any { it is com.itsluminous.clearmovie.domain.model.OverlayClip }).isTrue()
            // Choosing again (Back from setup, then another choice) starts from the items, never two intros.
            assertThat(
                com.itsluminous.clearmovie.data.project
                    .ShareDrafts(presets, repo)
                    .choose(ready.draft, PresetId("event-frame")),
            ).isEqualTo(
                com.itsluminous.clearmovie.data.project.ShareChoice
                    .Ready(ready.draft),
            )
            assertThat(
                repo.open.value!!
                    .main.clips
                    .count { it is IntroClip },
            ).isEqualTo(1)
            assertThat(
                repo.open.value!!
                    .mainClips
                    .count { it is PhotoClip || it is VideoClip },
            ).isEqualTo(2)
        }

    @Test
    fun `Cancel on the preset pick throws the draft and its copies away`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val chatOnly = Uri.parse("content://$CHAT/files/only.jpg")
            chat.add(FakeMediaProvider.Row(chatOnly, "only.jpg", 12, "image/jpeg", bytes = ByteArray(12)))
            m.share(send(chatOnly))
            val ready = m.await<ShareState.Ready>()
            assertThat(files.projectMediaDir(ready.draft).listFiles()!!.toList()).hasSize(1)

            m.on { cancel() }
            m.awaitNav { it == ShareNav.Home }

            assertThat(repository().projectList()).isEmpty()
            assertThat(files.projectDir(ready.draft).exists()).isFalse()
        }

    @Test
    fun `a second share while one waits on its pick asks, Add joins them, and Cancel goes back to the first`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            m.share(send(photo("a.jpg", taken = 5)))
            val first = m.await<ShareState.Ready>()

            assertThat(m.share(send(photo("b.jpg", taken = 1)))).isEqualTo(ShareState.Asking(1, first.draft, toWaitingShare = true))
            // The pick behind the question still shows the first share's items.
            assertThat(m.vm.pick.value).isEqualTo(first)
            m.on { cancel() }
            assertThat(m.vm.state.value).isEqualTo(first)

            m.share(send(photo("c.jpg", taken = 9)))
            m.on { addToOpen() }
            m.on { begin(MediaAccessState.Full) }
            runBlocking { withTimeout(TIMEOUT_MS) { m.vm.state.first { it is ShareState.Ready && it.items == 2 } } }
            assertThat(repo.projectList().map { it.id }).containsExactly(first.draft)
            assertThat(m.nav).doesNotContain(ShareNav.Home)
        }

    @Test
    fun `a share with nothing usable says so where the user is, and a replay from Recents or a non-share is ignored`() =
        runBlocking<Unit> {
            val m = make(repository())

            m.share(Intent(Intent.ACTION_SEND))
            assertThat(m.await<ShareState.Nothing>().notes).isEqualTo(ShareNotes())
            m.on { dismiss() }
            assertThat(m.nav).doesNotContain(ShareNav.Home)

            m.on { receive(send(photo("a.jpg")).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)) }
            m.on { receive(Intent(Intent.ACTION_MAIN)) }
            Thread.sleep(300)
            assertThat(m.vm.state.value).isEqualTo(ShareState.Idle)
        }

    @Test
    fun `Start a new video from the editor closes it, so neither a later share nor a restart takes it for open`() =
        runBlocking<Unit> {
            val repo = repository()
            val open = ProjectId("open4")
            assertThat(repo.createDraft(ProjectFactory.blank(open), inEditor = true)).isTrue()
            val m = make(repo)
            val many = (1..101).map { photo("m$it.jpg") }.toTypedArray()

            m.share(send(*many))
            m.on { startNewVideo() }
            m.awaitNav { it == ShareNav.ToPick }
            m.on { begin(MediaAccessState.Full) }
            m.await<ShareState.ManyItems>()
            m.on { cancel() }
            m.awaitNav { it == ShareNav.Home }

            assertThat(repo.launchDecision()).isEqualTo(LaunchDecision.Home)
            // The next share starts a new video straight away instead of asking about the closed one.
            assertThat(m.share(send(photo("next.jpg")))).isEqualTo(ShareState.Waiting(1, null))
            assertThat(repo.projectList().map { it.id }).contains(open)
        }

    @Test
    fun `a share arriving on a launcher video's review or photo screen does not leave that empty video behind`() =
        runBlocking<Unit> {
            val repo = repository()
            val launcher = ProjectId("fromlauncher")
            assertThat(repo.createDraft(ProjectFactory.blank(launcher), inEditor = false)).isTrue()
            val m = make(repo)

            m.share(send(photo("a.jpg")))
            val ready = m.await<ShareState.Ready>()

            assertThat(repo.projectList().map { it.id }).containsExactly(ready.draft)
        }

    @Test
    fun `shares that arrive while one is being taken in are handled after it, in order, none lost`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val many = (1..101).map { photo("q$it.jpg") }.toTypedArray()
            m.share(send(*many))
            m.await<ShareState.ManyItems>()
            // Two more shares come in while the notice is up.
            m.on { receive(send(photo("second.jpg"))) }
            m.on { receive(send(photo("third.jpg"))) }
            Thread.sleep(200)
            assertThat(m.vm.state.value).isInstanceOf(ShareState.ManyItems::class.java)

            m.on { continueMany() }
            val first = m.await<ShareState.Ready>()
            // The second is asked about at once, against the waiting share.
            val asking = m.await<ShareState.Asking>()
            assertThat(asking).isEqualTo(ShareState.Asking(1, first.draft, toWaitingShare = true))
            m.on { addToOpen() }
            m.on { begin(MediaAccessState.Full) }
            runBlocking { withTimeout(TIMEOUT_MS) { m.vm.state.first { it is ShareState.Asking } } }
            m.on { addToOpen() }
            m.on { begin(MediaAccessState.Full) }
            val all = runBlocking { withTimeout(TIMEOUT_MS) { m.vm.state.first { it is ShareState.Ready && it.items == 103 } } }
            assertThat((all as ShareState.Ready).draft).isEqualTo(first.draft)
        }

    @Test
    fun `Choose fewer on the copy question says how to share fewer, and the draft and its copies go`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = makeWithFree(repo, free = 3_000_000_000L)
            val big = Uri.parse("content://$CHAT/files/big.mp4")
            chat.add(FakeMediaProvider.Row(big, "big.mp4", 1_500_000_000L, "video/mp4", bytes = ByteArray(10)))

            m.share(send(big))
            runBlocking {
                withTimeout(
                    TIMEOUT_MS,
                ) {
                    m.vm.intake.state
                        .first { it is com.itsluminous.clearmovie.ui.media.IntakeState.Confirm }
                }
            }
            m.on { chooseFewer() }
            val failed = m.await<ShareState.Failed>()

            assertThat(failed.reason).isEqualTo(FailReason.CHOOSE_FEWER)
            assertThat(repo.projectList()).isEmpty()
            m.on { dismiss() }
            m.awaitNav { it == ShareNav.Home }
        }

    @Test
    fun `a provider that never answers is counted as could not be opened, and the rest go on`() =
        runBlocking<Unit> {
            val stuck = Uri.parse("content://$CHAT/files/stuck.jpg")
            val hanging =
                object : ShareProbe {
                    val real = ResolverShareProbe(context.contentResolver)

                    override fun typeOf(uri: Uri): String? {
                        if (uri == stuck) Thread.sleep(60_000)
                        return real.typeOf(uri)
                    }

                    override fun durationMs(uri: Uri): Long? = real.durationMs(uri)
                }
            val repo = repository()
            val m = make(repo, shareProbe = hanging)
            val good = photo("good.jpg")

            val started = System.currentTimeMillis()
            m.share(send(stuck, good))
            val ready = m.await<ShareState.Ready>()

            assertThat(System.currentTimeMillis() - started).isLessThan(ShareViewModel.PROVIDER_TIMEOUT_MS + 10_000)
            assertThat(ready.items).isEqualTo(1)
            assertThat(ready.notes.unreadable).isEqualTo(1)
        }

    @Test
    fun `a process death on the add-or-new question asks again`() =
        runBlocking<Unit> {
            val repo = repository()
            val open = ProjectId("open5")
            assertThat(repo.createDraft(ProjectFactory.blank(open), inEditor = true)).isTrue()
            val saved = SavedStateHandle()
            val m = make(repo, saved)
            // The main thread stalls once the question's phase is saved, before the video it is about.
            stallMainOnce(saved.getStateFlow<String?>(ShareViewModel.KEY_PHASE, null)) { it == ShareViewModel.PHASE_ASKING }
            m.share(send(photo("a.jpg"), photo("b.jpg")))
            assertThat(m.vm.state.value).isEqualTo(ShareState.Asking(2, open))

            val again = make(repository(), afterProcessDeath(saved))
            assertThat(again.await<ShareState.Asking>()).isEqualTo(ShareState.Asking(2, open))
            again.on { addToOpen() }
            again.on { begin(MediaAccessState.Full) }
            assertThat(again.await<ShareState.Added>().added).isEqualTo(2)
        }

    @Test
    fun `a list of other parcelables in place of links is refused, never a crash`() {
        val intent =
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf<android.os.Parcelable>(Intent(), android.os.Bundle(), photo("ok.jpg")),
            )
        val shared = ShareLinks.readSafely(intent)!!
        assertThat(shared.uris).hasSize(1)
        assertThat(shared.refused).isEqualTo(2)
    }

    @Test
    fun `a provider that hangs costs its links once, not once per link, and a provider that throws is no answer`() =
        runBlocking<Unit> {
            val stuckA = Uri.parse("content://$CHAT/files/a.jpg")
            val stuckB = Uri.parse("content://$CHAT/files/b.jpg")
            val stuckC = Uri.parse("content://$CHAT/files/c.jpg")
            val throwing = Uri.parse("content://com.example.bad/x.jpg")
            val probeOf =
                object : ShareProbe {
                    val real = ResolverShareProbe(context.contentResolver)

                    override fun typeOf(uri: Uri): String? {
                        if (uri.authority == CHAT) Thread.sleep(60_000)
                        if (uri == throwing) throw SecurityException("no")
                        return real.typeOf(uri)
                    }

                    override fun durationMs(uri: Uri): Long? = real.durationMs(uri)
                }
            val m = make(repository(), shareProbe = probeOf)
            val good = photo("good.jpg")

            val started = System.currentTimeMillis()
            m.share(send(stuckA, stuckB, stuckC, throwing, good))
            val ready = m.await<ShareState.Ready>()

            // One time limit for the hanging provider, not three.
            assertThat(System.currentTimeMillis() - started).isLessThan(2 * ShareViewModel.PROVIDER_TIMEOUT_MS)
            assertThat(ready.items).isEqualTo(1)
            assertThat(ready.notes.unreadable).isEqualTo(4)
        }

    @Test
    fun `adding to the open video when nothing in the share can be used says nothing was added, never 0 were added`() =
        runBlocking<Unit> {
            val repo = repository()
            val open = ProjectId("open6")
            assertThat(repo.createDraft(ProjectFactory.blank(open), inEditor = true)).isTrue()
            val m = make(repo)
            val revoked = Uri.parse("content://$CHAT/files/gone2.jpg")
            chat.add(FakeMediaProvider.Row(revoked, "gone2.jpg", 10, "image/jpeg", bytes = ByteArray(10)))
            chat.forbidden += revoked.toString()

            m.share(send(revoked))
            m.on { addToOpen() }
            m.on { begin(MediaAccessState.Full) }
            val nothing = m.await<ShareState.Nothing>()

            assertThat(nothing.notes.unreadable).isEqualTo(1)
            assertThat(repo.projectList().map { it.id }).containsExactly(open)
        }

    @Test
    fun `while a preset is applied the pick stays busy until the editor shows, so a queued share waits`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            m.share(send(photo("a.jpg")))
            val ready = m.await<ShareState.Ready>()

            m.on { choose(null) }
            m.awaitNav { it == ShareNav.ToEditor(ready.draft) }
            assertThat((m.vm.state.value as ShareState.Ready).choosing).isTrue()
            m.on { receive(send(photo("later.jpg"))) }
            Thread.sleep(300)
            assertThat(m.vm.state.value).isInstanceOf(ShareState.Ready::class.java)

            m.on { screenShown(ready.draft) }
            // Now the queued share is asked about against the video the editor shows.
            assertThat(m.await<ShareState.Asking>().target).isEqualTo(ready.draft)
        }

    @Test
    fun `a process death while a message shows over a waiting share brings that share's pick back`() =
        runBlocking<Unit> {
            val saved = SavedStateHandle()
            val m = make(repository(), saved)
            m.share(send(photo("a.jpg"), photo("b.jpg")))
            val first = m.await<ShareState.Ready>()
            m.share(Intent(Intent.ACTION_SEND))
            m.await<ShareState.Nothing>()

            val again = make(repository(), afterProcessDeath(saved))
            val restored = again.await<ShareState.Ready>()
            assertThat(restored.draft).isEqualTo(first.draft)
            assertThat(restored.items).isEqualTo(2)
        }

    @Test
    fun `the editor on screen counts as the open video even when the session names none`() =
        runBlocking<Unit> {
            val repo = repository()
            val shown = ProjectId("shown")
            // The editor shows a video that has no photos yet and is not in the session (a failed session write).
            assertThat(repo.createDraft(ProjectFactory.blank(shown), inEditor = false)).isTrue()
            val m = make(repo)
            m.on { screenShown(shown) }

            assertThat(m.share(send(photo("a.jpg")))).isEqualTo(ShareState.Asking(1, shown))
            assertThat(repo.projectList().map { it.id }).contains(shown)
        }

    // ---------------------------------------------------------------- cm-share-into-movie

    /** A sound shared from another app (a chat or music app): copied while the grant lasts, or linked when its grant can be kept. */
    private fun song(
        name: String,
        keepGrant: Boolean = false,
    ): Uri {
        val uri = Uri.parse("content://$CHAT/files/$name")
        chat.add(FakeMediaProvider.Row(uri, name, 20, "audio/mpeg", bytes = ByteArray(20) { 3 }))
        if (keepGrant) grants.persistable += uri.toString()
        return uri
    }

    private fun Project.soundRows(role: AudioRole) =
        tracks.filter {
            it.type == TrackType.AUDIO && it.audioRole == role &&
                it.presetRole == null
        }

    private fun Project.sounds(role: AudioRole) = soundRows(role).flatMap { it.clips }.map { it as AudioClip }

    @Test
    fun `a shared sound asks Music or Voice first, then waits on the pick on that row`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val a = song("talk.mp3")

            m.share(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, a))
            assertThat(m.await<ShareState.AskingRow>()).isEqualTo(ShareState.AskingRow(sounds = 1, visuals = 0))
            assertThat(m.vm.withSounds.value).isTrue()
            // Nothing is taken in, and no draft made, before the answer.
            assertThat(repo.projectList()).isEmpty()

            m.on { chooseSoundRow(AudioRole.VOICE) }
            assertThat(m.vm.state.value).isEqualTo(ShareState.Waiting(1, null))
            m.on { begin(MediaAccessState.Full) }
            val ready = m.await<ShareState.Ready>()

            assertThat(ready.items).isEqualTo(0)
            assertThat(ready.voice to ready.music).isEqualTo(1 to 0)
            val draft = repo.open.value!!
            assertThat(draft.mainClips).isEmpty()
            val sound = draft.sounds(AudioRole.VOICE).single()
            // No intro: the first sound starts at the start, and plays its whole file.
            assertThat(sound.startMs to sound.durationMs).isEqualTo(0L to SOUND_MS)
            // Copied while the share's grant lasts, as a photo from a chat app is.
            assertThat(files.copiedFile(ready.draft, sound.media as MediaRef.Copied).readBytes()).isEqualTo(ByteArray(20) { 3 })
            assertThat(m.vm.shareDraft.value).isEqualTo(ready.draft)
        }

    @Test
    fun `a mixed share puts photos on MAIN and sounds on the chosen row, and a preset starts the sounds after its intro`() =
        runBlocking<Unit> {
            bindPreset()
            val repo = repository()
            val m = make(repo)
            val pdf = Uri.parse("content://$CHAT/files/doc.pdf")
            chat.add(FakeMediaProvider.Row(pdf, "doc.pdf", 10, "application/pdf", bytes = ByteArray(10)))

            m.share(send(photo("a.jpg", taken = 1), song("one.mp3"), pdf, song("two.mp3")))
            assertThat(m.await<ShareState.AskingRow>()).isEqualTo(ShareState.AskingRow(sounds = 2, visuals = 1))
            m.on { chooseSoundRow(AudioRole.MUSIC) }
            m.on { begin(MediaAccessState.Full) }
            val ready = m.await<ShareState.Ready>()
            assertThat(listOf(ready.items, ready.music, ready.voice)).containsExactly(1, 2, 0).inOrder()
            assertThat(ready.notes).isEqualTo(ShareNotes(notMedia = 1))

            m.on { choose(PresetId("event-frame")) }
            m.awaitNav { it == ShareNav.ToEditor(ready.draft) }
            val project = repo.open.value!!
            assertThat(project.main.clips.first()).isInstanceOf(IntroClip::class.java)
            val music = project.sounds(AudioRole.MUSIC)
            assertThat(music.map { it.startMs }).containsExactly(project.contentStartMs(), project.contentStartMs() + SOUND_MS).inOrder()
            assertThat(project.contentStartMs()).isGreaterThan(0L)
            // The preset's spoken ending still closes the video, on its own row.
            assertThat(project.closingMessage()!!.endMs).isEqualTo(project.totalDurationMs())
            assertThat(project.mainClips.count { it is PhotoClip }).isEqualTo(1)
        }

    @Test
    fun `choosing one of My videos puts the photos and videos at its end and the sounds after its last sound, and drops the draft`() =
        runBlocking<Unit> {
            val repo = repository()
            val home = ProjectId("home1")
            val old = photo("old.jpg")
            val oldSong = song("old.mp3", keepGrant = true)
            val existing =
                ProjectFactory
                    .blank(home)
                    .addToMain(listOf(PhotoClip(ClipId("o1"), MediaRef.Store(old.toString()), 9000)))
                    .appendSounds(listOf(AudioClip(ClipId("os"), MediaRef.Store(oldSong.toString()), 0, 2500, 2500)), AudioRole.MUSIC)
                    .rename("Birthday")
            assertThat(repo.createDraft(existing, inEditor = false)).isTrue()
            assertThat(repo.close()).isTrue()
            val m = make(repo)
            val p = photo("new.jpg", taken = 1)
            val copied = song("copied.mp3")
            val linked = song("linked.mp3", keepGrant = true)

            m.share(send(p, copied, linked))
            m.await<ShareState.AskingRow>()
            m.on { chooseSoundRow(AudioRole.MUSIC) }
            m.on { begin(MediaAccessState.Full) }
            val ready = m.await<ShareState.Ready>()
            val draftCopy = (
                repo.open.value!!
                    .sounds(AudioRole.MUSIC)
                    .first()
                    .media as MediaRef.Copied
            )
            assertThat(db.grants().usersOf(linked.toString(), ready.draft.value)).isEqualTo(1)

            m.on { chooseVideo(home) }
            val added = m.await<ShareState.Added>()
            m.awaitNav { it == ShareNav.ToEditor(home) }

            assertThat(added).isEqualTo(ShareState.Added(1, ShareNotes(), music = 2, voice = 0, afterEnd = false))
            val project = repo.open.value!!
            assertThat(project.id).isEqualTo(home)
            assertThat(project.name).isEqualTo("Birthday")
            assertThat(project.mainClips.map { (it as PhotoClip).media })
                .containsExactly(MediaRef.Store(old.toString()), MediaRef.Store(p.toString()))
                .inOrder()
            // The video's own photo length, for its new photo too.
            assertThat(project.mainClips.last().durationMs).isEqualTo(project.photoDurationMs)
            val music = project.sounds(AudioRole.MUSIC)
            assertThat(project.soundRows(AudioRole.MUSIC)).hasSize(1)
            assertThat(music.map { it.startMs }).containsExactly(0L, 2500L, 2500L + SOUND_MS).inOrder()
            // The copy now lives in the video's own folder; the draft and its folder are gone.
            val moved = music[1].media as MediaRef.Copied
            assertThat(moved).isEqualTo(draftCopy)
            assertThat(files.copiedFile(home, moved).readBytes()).isEqualTo(ByteArray(20) { 3 })
            assertThat(repo.projectList().map { it.id }).containsExactly(home)
            assertThat(files.projectDir(ready.draft).exists()).isFalse()
            // The kept grant moved to the video before the draft went, so it was never given back.
            assertThat(music[2].media).isEqualTo(MediaRef.Store(linked.toString()))
            assertThat(db.grants().usersOf(linked.toString(), home.value)).isEqualTo(1)
            assertThat(grants.released).doesNotContain(linked.toString())
            m.on { dismiss() }
            assertThat(m.vm.state.value).isEqualTo(ShareState.Idle)
            assertThat(m.nav).doesNotContain(ShareNav.Home)
        }

    @Test
    fun `a video that cannot be opened keeps the shared items on the pick`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            m.share(send(photo("a.jpg")))
            val ready = m.await<ShareState.Ready>()

            m.on { chooseVideo(ProjectId("gone")) }
            assertThat(m.await<ShareState.Failed>().reason).isEqualTo(FailReason.VIDEO_GONE)
            assertThat(
                m.vm.pick.value
                    ?.draft,
            ).isEqualTo(ready.draft)
            m.on { dismiss() }

            assertThat(m.vm.state.value).isEqualTo(ready)
            assertThat(repo.projectList().map { it.id }).containsExactly(ready.draft)
            // The draft itself is not one of the videos to add to.
            m.on { chooseVideo(ready.draft) }
            assertThat(m.vm.state.value).isEqualTo(ready)
        }

    @Test
    fun `a sound shared while a video is open asks the row first, then add or new, and Add puts it after the last voice`() =
        runBlocking<Unit> {
            val repo = repository()
            val open = ProjectId("open2")
            val project =
                ProjectFactory
                    .blank(open)
                    .addToMain(listOf(PhotoClip(ClipId("p1"), MediaRef.Store(photo("p.jpg").toString()), 9000)))
                    .appendSounds(
                        listOf(AudioClip(ClipId("v0"), MediaRef.Store(song("v0.mp3").toString()), 0, 6000, 6000)),
                        AudioRole.VOICE,
                    )
            assertThat(repo.createDraft(project, inEditor = true)).isTrue()
            val m = make(repo)

            assertThat(m.share(send(song("hello.mp3")))).isEqualTo(ShareState.AskingRow(1, 0))
            m.on { chooseSoundRow(AudioRole.VOICE) }
            assertThat(m.vm.state.value).isEqualTo(ShareState.Asking(1, open, withSounds = true))
            m.on { addToOpen() }
            m.on { begin(MediaAccessState.Full) }
            val done = m.await<ShareState.Added>()

            assertThat(done).isEqualTo(ShareState.Added(0, ShareNotes(), music = 0, voice = 1, afterEnd = false))
            val voices = repo.open.value!!.sounds(AudioRole.VOICE)
            assertThat(voices.map { it.id.value }.first()).isEqualTo("v0")
            assertThat(voices.map { it.startMs }).containsExactly(0L, 6000L).inOrder()
            assertThat(repo.open.value!!.sounds(AudioRole.MUSIC)).isEmpty()

            // The next sound starts at 10 s, after the 9 s video: it is said.
            m.on { dismiss() }
            m.share(send(song("later.mp3")))
            m.on { chooseSoundRow(AudioRole.VOICE) }
            m.on { addToOpen() }
            m.on { begin(MediaAccessState.Full) }
            assertThat(m.await<ShareState.Added>().afterEnd).isTrue()
        }

    @Test
    fun `a process death on the row question asks it again, without counting a skipped item twice`() =
        runBlocking<Unit> {
            val saved = SavedStateHandle()
            val repo = repository()
            val m = make(repo, saved)
            val pdf = Uri.parse("content://$CHAT/files/doc.pdf")
            chat.add(FakeMediaProvider.Row(pdf, "doc.pdf", 10, "application/pdf", bytes = ByteArray(10)))
            m.share(send(song("s.mp3"), pdf))
            m.await<ShareState.AskingRow>()

            val again = make(repository(), afterProcessDeath(saved))
            assertThat(again.await<ShareState.AskingRow>()).isEqualTo(ShareState.AskingRow(1, 0))
            again.on { chooseSoundRow(AudioRole.MUSIC) }
            again.on { begin(MediaAccessState.Full) }
            val ready = again.await<ShareState.Ready>()

            assertThat(ready.music).isEqualTo(1)
            assertThat(ready.notes).isEqualTo(ShareNotes(notMedia = 1))
        }

    @Test
    fun `Cancel on the row question drops the share and leaves nothing behind`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            m.share(send(song("s.mp3"), photo("a.jpg")))
            m.await<ShareState.AskingRow>()

            m.on { cancel() }
            m.awaitNav { it == ShareNav.Home }

            assertThat(m.vm.state.value).isEqualTo(ShareState.Idle)
            assertThat(repo.projectList()).isEmpty()
            assertThat(pendingFileGone()).isTrue()
        }

    @Test
    fun `Back or Cancel while the items go into one of My videos waits, so the video gets them whole`() =
        runBlocking<Unit> {
            val repo = repository()
            val home = ProjectId("home2")
            assertThat(repo.createDraft(ProjectFactory.blank(home).rename("Trip"), inEditor = false)).isTrue()
            assertThat(repo.close()).isTrue()
            val m = make(repo)
            m.share(send(photo("a.jpg"), photo("b.jpg")))
            val ready = m.await<ShareState.Ready>()

            m.on {
                chooseVideo(home)
                // In the same main-thread turn: the add has started and the draft is in use.
                cancel()
            }
            val added = m.await<ShareState.Added>()

            assertThat(added.added).isEqualTo(2)
            assertThat(repo.open.value!!.id).isEqualTo(home)
            assertThat(repo.open.value!!.mainClips).hasSize(2)
            assertThat(repo.projectList().map { it.id }).containsExactly(home)
            assertThat(files.projectDir(ready.draft).exists()).isFalse()
        }

    @Test
    fun `adding a draft whose items the video already has drops the draft and adds nothing twice`() =
        runBlocking<Unit> {
            val repo = repository()
            val drafts = ShareDrafts(presets, repo)
            val home = ProjectId("home3")
            assertThat(repo.createDraft(ProjectFactory.blank(home), inEditor = false)).isTrue()
            val draftId = ProjectId("draft3")
            val photoClip = PhotoClip(ClipId("shared1"), MediaRef.Store(photo("a.jpg").toString()), 3000)
            assertThat(repo.createDraft(ProjectFactory.blank(draftId).addToMain(listOf(photoClip)), inEditor = false)).isTrue()

            assertThat(drafts.addTo(draftId, home)).isInstanceOf(com.itsluminous.clearmovie.data.project.ShareAdd.Added::class.java)
            // As after a process death between writing the video and dropping the draft: the draft is back.
            assertThat(repo.createDraft(ProjectFactory.blank(draftId).addToMain(listOf(photoClip)), inEditor = false)).isTrue()
            assertThat(drafts.addTo(draftId, home)).isInstanceOf(com.itsluminous.clearmovie.data.project.ShareAdd.Added::class.java)

            assertThat(repo.read(home)!!.mainClips.map { it.id }).containsExactly(ClipId("shared1"))
            assertThat(repo.projectList().map { it.id }).containsExactly(home)
        }

    @Test
    fun `a sound shared with no type is found by its file and goes on the Music row`() =
        runBlocking<Unit> {
            val repo = repository()
            val m = make(repo)
            val untyped = Uri.parse("content://$CHAT/files/clip.bin")
            chat.add(FakeMediaProvider.Row(untyped, "clip.bin", 20, null, bytes = ByteArray(20) { 3 }))
            val soundProbe =
                MediaFactsProbe { _, _, _ -> MediaFacts(SOUND_MS, hasVideo = false, hasAudio = true, isImage = false) }
            val n =
                runBlocking(main) {
                    ShareViewModel(
                        SavedStateHandle(),
                        repo,
                        access(),
                        soundProbe,
                        times,
                        ResolverShareProbe(context.contentResolver),
                        ShareDrafts(presets, repo),
                        PendingShare(pendingFile),
                        settings,
                        Dispatchers.IO,
                    )
                }.also { made += it }
            m.on { cancel() }
            runBlocking(main) { n.receive(send(untyped)) }
            runBlocking { withTimeout(TIMEOUT_MS) { n.state.first { it is ShareState.Waiting } } }
            runBlocking(main) { n.begin(MediaAccessState.Full) }
            val ready = runBlocking { withTimeout(TIMEOUT_MS) { n.state.first { it is ShareState.Ready } } } as ShareState.Ready

            assertThat(ready.music to ready.items).isEqualTo(1 to 0)
            assertThat(
                repo.open.value!!
                    .sounds(AudioRole.MUSIC)
                    .single()
                    .durationMs,
            ).isEqualTo(SOUND_MS)
        }

    @Test
    fun `Cancel while a share is sorted changes nothing of the share waiting behind it, and a process death sorts it again`() =
        runBlocking<Unit> {
            val saved = SavedStateHandle()
            val gate = java.util.concurrent.CountDownLatch(1)
            val answered = java.util.concurrent.CountDownLatch(1)
            val resolver = ResolverShareProbe(context.contentResolver)
            val slow =
                object : ShareProbe {
                    override fun typeOf(uri: Uri): String? {
                        if (!uri.toString().endsWith(".mp3")) return resolver.typeOf(uri)
                        gate.await()
                        return resolver.typeOf(uri).also { answered.countDown() }
                    }

                    override fun durationMs(uri: Uri): Long? = resolver.durationMs(uri)
                }
            val m = make(repository(), saved, shareProbe = slow)
            m.share(send(photo("a.jpg")))
            val first = m.await<ShareState.Ready>()
            val notesBefore = saved.get<IntArray>(ShareViewModel.KEY_NOTES)!!.toList()

            val pdf = Uri.parse("content://$CHAT/files/doc.pdf")
            chat.add(FakeMediaProvider.Row(pdf, "doc.pdf", 10, "application/pdf", bytes = ByteArray(10)))
            m.on { receive(send(pdf, song("slow.mp3"))) }
            val sorting =
                runBlocking {
                    withTimeout(
                        TIMEOUT_MS,
                    ) { m.vm.state.first { it is ShareState.Preparing } }
                } as ShareState.Preparing
            assertThat(sorting.sorting).isTrue()
            // A process death now sorts the share again and asks its first question, the row question.
            val again = make(repository(), afterProcessDeath(saved))
            assertThat(again.await<ShareState.AskingRow>()).isEqualTo(ShareState.AskingRow(sounds = 1, visuals = 0))

            // Here, Cancel while it is still sorted: once the provider answers, nothing of it is kept.
            m.on { cancel() }
            gate.countDown()
            assertThat(answered.await(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)).isTrue()
            assertThat(m.vm.state.value).isEqualTo(first)
            assertThat(saved.get<IntArray>(ShareViewModel.KEY_NOTES)!!.toList()).isEqualTo(notesBefore)
            // Shares are routed one at a time: the next one asking proves the cancelled one's sorting has ended,
            // and that it kept nothing (no row question for its sound, the first share's pick as it was).
            assertThat(m.share(send(photo("c.jpg")))).isEqualTo(ShareState.Asking(1, first.draft, toWaitingShare = true))
            assertThat(m.vm.pick.value).isEqualTo(first)
            // The counts are the new share's own: no sound, one photo.
            assertThat(saved.get<IntArray>(ShareViewModel.KEY_SOUND_COUNTS)!!.toList()).containsExactly(0, 1).inOrder()
        }

    private fun makeWithFree(
        repo: ProjectRepository,
        free: Long,
    ): Made {
        val gateway = MediaStoreGateway(context)
        val tight =
            MediaAccess(
                context.contentResolver,
                MediaResolver(
                    gateway,
                    grants,
                    context.packageName,
                ),
                gateway,
                grants,
                MediaCopier(),
                files,
                db,
                {
                    free
                },
            )
        val vm =
            runBlocking(main) {
                ShareViewModel(
                    SavedStateHandle(),
                    repo,
                    tight,
                    probe,
                    times,
                    ResolverShareProbe(context.contentResolver),
                    ShareDrafts(presets, repo),
                    PendingShare(pendingFile),
                    settings,
                    Dispatchers.IO,
                )
            }
        made += vm
        val nav = CopyOnWriteArrayList<ShareNav>()
        scope().launch { vm.nav.collect { nav += it } }
        return Made(vm, nav)
    }

    private fun bindPreset() =
        runBlocking {
            presetProbe.frames =
                listOf(10, 50, 90).map { pct ->
                    val image =
                        javaClass.classLoader!!
                            .getResourceAsStream(
                                "fixtures/media/frame-original-$pct.png",
                            ).use { ImageIO.read(it) }
                    FrameSample(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width))
                }
            // A new install has no presets (cm-home-presets): keep the shipped one, as an older install does.
            check(presets.adoptShipped(PresetId("event-frame")))
            for ((slot, name) in listOf(PresetSlot.INTRO to "Intro.mp4", PresetSlot.FRAME to "Frame.mp4", PresetSlot.ENDING to "end.mp3")) {
                val uri = "content://$CHAT/preset/$name".toUri()
                chat.add(
                    FakeMediaProvider.Row(
                        uri,
                        name,
                        5000,
                        if (name.endsWith("mp3")) "audio/mpeg" else "video/mp4",
                        bytes = ByteArray(5000) { 1 },
                    ),
                )
                presets.bindSlot(PresetId("event-frame"), slot, uri)
            }
            check(presets.status(PresetId("event-frame")).isReady)
        }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val STALL_MS = 500L
        const val CHAT = "com.example.chat.files"
        const val SOUND_MS = 4_000L
    }
}
