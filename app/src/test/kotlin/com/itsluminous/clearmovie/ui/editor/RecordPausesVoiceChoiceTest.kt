package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RecordedPiece
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.addRecordings
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.playedMedia
import com.itsluminous.clearmovie.domain.model.recordingClips
import com.itsluminous.clearmovie.domain.model.validate
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The voice chosen for a recording made of several items (Pause voice, cm-record-pauses): every item keeps it.
 * Their words are found in one job and go in as one undo step; the first item opens to check them, and once its
 * voice is made the next one opens, so each item is said in the voice that was chosen.
 */
class RecordPausesVoiceChoiceTest {
    private fun file(token: String) = MediaRef.Copied(VoiceRecordingFiles.nameFor(token))

    private val files = listOf(file("aaaa1111aaaa1111"), file("bbbb2222bbbb2222"), file("cccc3333cccc3333"))
    private val made = file("made1234made5678")

    /** Words per recording file; what each recognition was asked for. */
    private class FakeTools(
        private val words: Map<MediaRef.Copied, List<VoicePhrase>>,
        private val made: MediaRef.Copied,
    ) : VoiceTools {
        val recognized: MutableList<MediaRef.Copied> = Collections.synchronizedList(mutableListOf())

        /** Held shut, the words wait until it opens (open unless a test shuts it). */
        @Volatile
        var gate = CountDownLatch(0)
        override val manifest =
            VoicePackManifest(VoicePackManifest.NAME, 1, listOf(VoicePackFile("voices.zip", VoicePackFile.VOICES, 1, 1, 1, "a".repeat(64))))
        override val supported = true
        override var engineWorks: Boolean? = true

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ) = emptyList<VoicePackFile>()

        override fun addPackFiles(
            sources: List<() -> InputStream?>,
            progress: (Float) -> Unit,
        ) = PackAddResult(emptyList(), 0)

        override fun packBytes() = 0L

        override fun removePack() = Unit

        override fun recognize(
            projectId: ProjectId,
            media: MediaRef.Copied,
            language: SpokenLanguage,
            progress: (Float) -> Unit,
        ): List<VoicePhrase> {
            gate.await(10, TimeUnit.SECONDS)
            recognized += media
            progress(Float.NaN)
            progress(0.5f)
            return words[media].orEmpty()
        }

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ) = SpokenVoice(made, phrases, lengthMs ?: 1000, emptyList())
    }

    private var project: Project =
        ProjectFactory
            .blank(ProjectId("p"))
            .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
    private val ids: List<ClipId>
    private var edits = 0
    private val checked = mutableListOf<ClipId>()
    private val notes = mutableListOf<VoiceNote>()

    init {
        val clips = recordingClips(files.mapIndexed { i, f -> RecordedPiece(f, 1_000L + i * 5_000, 3_000) }, 20_000)
        project = project.addRecordings(clips, TrackId("voice"))
        ids = clips.map { it.id }
    }

    private fun controller(
        tools: VoiceTools,
        changeVoice: Boolean = true,
    ) = VoiceChoiceController(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        tools,
        ProjectId("p"),
        project = { project },
        edit = { change ->
            synchronized(this) {
                project = project.change()
                edits++
            }
            true
        },
        onNote = { synchronized(this) { notes += it } },
        onCheckWords = { synchronized(this) { checked += it } },
        onInserted = {},
        worker = Dispatchers.IO,
        io = Dispatchers.Unconfined,
        changeVoice = changeVoice,
    )

    private fun item(i: Int) = project.clip(ids[i]) as AudioClip

    private fun waitFor(done: () -> Boolean) =
        runBlocking { withTimeout(10_000) { while (!synchronized(this@RecordPausesVoiceChoiceTest) { done() }) Thread.sleep(10) } }

    private fun words(text: String) = listOf(VoicePhrase(200, text))

    @Test
    fun `every item of the recording keeps the chosen voice, found in one job and one undo step`() {
        val tools = FakeTools(files.zip(listOf(words("hello"), words("and welcome"), words("thank you"))).toMap(), made)
        val c = controller(tools)
        c.choose(VoiceChoice.INDIAN_MALE)
        // Held until afterRecording has returned: on a fast worker the job could otherwise end first.
        tools.gate = CountDownLatch(1)
        val finding = c.afterRecording(ids)
        tools.gate.countDown()
        waitFor { checked.isNotEmpty() }
        assertThat(finding).isTrue()
        assertThat(tools.recognized).containsExactlyElementsIn(files).inOrder()
        assertThat(edits).isEqualTo(1)
        assertThat(
            (0..2).map {
                item(it)
                    .voiceOver
                    ?.phrases
                    ?.single()
                    ?.text
            },
        ).containsExactly("hello", "and welcome", "thank you").inOrder()
        assertThat(
            ids.map { c.pendingVoice(it) },
        ).containsExactly(VoiceChoice.INDIAN_MALE, VoiceChoice.INDIAN_MALE, VoiceChoice.INDIAN_MALE)
        // Until a voice is made each item plays its recording.
        assertThat((0..2).map { item(it).playedMedia }).containsExactlyElementsIn(files).inOrder()
        assertThat(checked).containsExactly(ids[0])

        // Make voice on the first: the second opens next, then the third, then nothing more.
        c.makeVoice(ids[0], item(0).voiceOver!!.phrases, VoiceChoice.INDIAN_MALE, SpokenLanguage.ENGLISH)
        waitFor { checked.size == 2 }
        assertThat(checked).containsExactly(ids[0], ids[1]).inOrder()
        assertThat(item(0).playedMedia).isEqualTo(made)
        c.makeVoice(ids[1], item(1).voiceOver!!.phrases, VoiceChoice.INDIAN_MALE, SpokenLanguage.ENGLISH)
        waitFor { checked.size == 3 }
        c.makeVoice(ids[2], item(2).voiceOver!!.phrases, VoiceChoice.INDIAN_MALE, SpokenLanguage.ENGLISH)
        waitFor { item(2).voiceOver?.generated != null }
        assertThat(checked).containsExactly(ids[0], ids[1], ids[2]).inOrder()
        assertThat(
            (0..2).map {
                item(it).voiceOver?.voice
            },
        ).containsExactly(VoiceChoice.INDIAN_MALE, VoiceChoice.INDIAN_MALE, VoiceChoice.INDIAN_MALE)
        assertThat(project.validate()).isEmpty()
    }

    @Test
    fun `an item with no words is passed over, and a voice made on another item does not move on`() {
        val tools = FakeTools(mapOf(files[0] to words("hello"), files[2] to words("bye")), made)
        val c = controller(tools)
        c.choose(VoiceChoice.BRITISH_FEMALE)
        c.afterRecording(ids)
        waitFor { checked.isNotEmpty() }
        // Making the third's voice from the timeline, out of turn, opens nothing.
        c.makeVoice(ids[2], item(2).voiceOver!!.phrases, VoiceChoice.BRITISH_FEMALE, SpokenLanguage.ENGLISH)
        // Until the job has told its outcome, which it does once the item no longer waits for a voice: here its end
        // runs on the worker's thread (the app's runs on the main thread), so the next job could otherwise end first
        // and still see the third waiting.
        runBlocking { withTimeout(10_000) { c.outcomes.first { it == VoiceOutcome.VOICE_MADE } } }
        assertThat(item(2).voiceOver?.generated).isNotNull()
        assertThat(checked).containsExactly(ids[0])
        // The first's voice made: the second has no words and the third is done, so nothing opens.
        c.makeVoice(ids[0], item(0).voiceOver!!.phrases, VoiceChoice.BRITISH_FEMALE, SpokenLanguage.ENGLISH)
        waitFor { item(0).voiceOver?.generated != null }
        assertThat(checked).containsExactly(ids[0])
        assertThat(notes).doesNotContain(VoiceNote.NO_WORDS)
    }

    @Test
    fun `a first item with no words is passed over, and keeping one as recorded opens the next`() {
        val tools = FakeTools(mapOf(files[1] to words("hello"), files[2] to words("bye")), made)
        val c = controller(tools)
        c.choose(VoiceChoice.AMERICAN_FEMALE)
        c.afterRecording(ids)
        waitFor { checked.isNotEmpty() }
        // The first item said nothing: the first with words opens.
        assertThat(checked).containsExactly(ids[1])
        assertThat(notes).doesNotContain(VoiceNote.NO_WORDS)
        // No change keeps it as recorded, and the next one opens to check, as after a voice made.
        c.makeVoice(ids[1], item(1).voiceOver!!.phrases, VoiceChoice.NONE, SpokenLanguage.ENGLISH)
        assertThat(checked).containsExactly(ids[1], ids[2]).inOrder()
        assertThat(item(1).playedMedia).isEqualTo(files[1])
    }

    @Test
    fun `a recording where nothing was said opens its first item and says so`() {
        val tools = FakeTools(emptyMap(), made)
        val c = controller(tools)
        c.choose(VoiceChoice.BRITISH_MALE)
        c.afterRecording(ids)
        waitFor { checked.isNotEmpty() }
        assertThat(checked).containsExactly(ids[0])
        assertThat(notes).contains(VoiceNote.NO_WORDS)
    }

    @Test
    fun `with Change voice off or No change, the items are kept as recorded and no words are found`() {
        val tools = FakeTools(files.associateWith { words("hi") }, made)
        val off = controller(tools, changeVoice = false)
        assertThat(off.afterRecording(ids)).isFalse()
        val none = controller(tools)
        assertThat(none.afterRecording(ids)).isFalse()
        assertThat(tools.recognized).isEmpty()
        assertThat(edits).isEqualTo(0)
        assertThat((0..2).map { item(it).voiceOver }).containsExactly(null, null, null)
        assertThat(none.afterRecording(emptyList())).isFalse()
    }
}
