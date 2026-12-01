package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.data.voice.PackDownloads
import com.itsluminous.clearmovie.data.voice.PackProgress
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceSource
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoiceOver
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoicePick
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.playedMedia
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.model.setVoiceOver
import com.itsluminous.clearmovie.domain.model.setVolume
import com.itsluminous.clearmovie.domain.model.validate
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The voice jobs of the editor (cm-voice-choice): a result goes in only onto the item as it was. */
class VoiceChoiceControllerTest {
    private val recording = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))
    private val made = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))
    private val words = listOf(VoicePhrase(100, "welcome everyone"))

    private class FakeTools(
        private val words: List<VoicePhrase>,
        private val made: MediaRef.Copied,
    ) : VoiceTools {
        val release = CountDownLatch(1)
        var missing: List<VoicePackFile> = emptyList()
        var speakFails: Exception? = null
        override val manifest =
            VoicePackManifest(VoicePackManifest.NAME, 1, listOf(VoicePackFile("voices.zip", VoicePackFile.VOICES, 1, 1, 1, "a".repeat(64))))
        override val supported = true
        override var engineWorks: Boolean? = true

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ) = missing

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
            release.await(10, TimeUnit.SECONDS)
            return words
        }

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice {
            release.await(10, TimeUnit.SECONDS)
            speakFails?.let { throw it }
            return SpokenVoice(made, phrases, lengthMs ?: 1000, emptyList())
        }
    }

    private var project: Project =
        ProjectFactory
            .blank(ProjectId("p"))
            .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
            .addRecording(requireNotNull(recordingClip(ClipId("rec"), recording, 1_000, 8_000, 20_000)), TrackId("voice"))
    private val notes = mutableListOf<VoiceNote>()
    private val checked = mutableListOf<ClipId>()

    /** The app's voice pack download, as a test drives it (cm-voice-toggle). */
    private class FakeDownloads : PackDownloads {
        override val state = MutableStateFlow<PackDownloadState>(PackDownloadState.Idle)
        val id = "w1"

        override fun start(files: List<VoicePackFile>) = Unit

        override fun cancel() = Unit

        override suspend fun cancelAndWait() = Unit
    }

    /** A phone voice source whose list waits for [release] (cm-voice-pick-sheet). */
    private class SlowSource : VoiceSource {
        val voice = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local")
        val release = java.util.concurrent.CountDownLatch(1)
        override val kind = VoiceChoice.Source.PHONE

        override fun voices(): List<VoiceChoice> {
            release.await()
            return listOf(voice)
        }

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice = error("not in this test")
    }

    private fun controllerWith(
        tools: VoiceTools,
        source: VoiceSource,
    ) = VoiceChoiceController(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        tools,
        ProjectId("p"),
        project = { project },
        edit = { change ->
            synchronized(this) { project = project.change() }
            true
        },
        onNote = {},
        onCheckWords = {},
        onInserted = {},
        worker = Dispatchers.IO,
        io = Dispatchers.IO,
        others = listOf(source),
    )

    /** What the controller gave the editor to keep with the video (cm-voice-pick-sheet). */
    private val picks = mutableListOf<VoicePick>()

    private fun controller(
        tools: VoiceTools,
        changeVoice: Boolean? = true,
        downloads: PackDownloads = PackDownloads.NONE,
    ) = VoiceChoiceController(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        tools,
        ProjectId("p"),
        project = { project },
        edit = { change ->
            synchronized(this) { project = project.change() }
            true
        },
        onNote = { synchronized(this) { notes += it } },
        onCheckWords = { synchronized(this) { checked += it } },
        onInserted = {},
        downloads = downloads,
        worker = Dispatchers.IO,
        io = Dispatchers.Unconfined,
        changeVoice = changeVoice,
        onPicked = { synchronized(this) { picks += it } },
    )

    @Test
    fun `each language and voice the user picks is given to the video to keep, and nothing it starts with is`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.preselect(VoiceChoice.BRITISH_FEMALE)
        c.restore(VoiceChoice.AMERICAN_MALE, SpokenLanguage.ENGLISH)
        assertThat(picks).isEmpty()
        c.choose(VoiceChoice.BRITISH_MALE)
        assertThat(picks.last()).isEqualTo(VoicePick(VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH))
        // Hindi: a British voice gives way to the Indian one of the same gender, and the pair is kept.
        c.speakIn(SpokenLanguage.HINDI)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_MALE)
        assertThat(picks.last()).isEqualTo(VoicePick(VoiceChoice.INDIAN_MALE, SpokenLanguage.HINDI))
        c.choose(VoiceChoice.NONE)
        assertThat(picks.last()).isEqualTo(VoicePick(VoiceChoice.NONE, SpokenLanguage.HINDI))
    }

    @Test
    fun `with Change voice off nothing is given to keep`() {
        val tools = FakeTools(words, made)
        val c = controller(tools, changeVoice = false)
        c.choose(VoiceChoice.BRITISH_MALE)
        c.speakIn(SpokenLanguage.HINDI)
        assertThat(picks).isEmpty()
    }

    @Test
    fun `the video's own pick starts the sheet, language and voice, and the pack being declined keeps it`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val c = controller(tools)
        c.keepPresetVoice(VoiceChoice.BRITISH_FEMALE)
        c.restorePick(VoicePick(VoiceChoice.INDIAN_FEMALE, SpokenLanguage.HINDI))
        assertThat(c.language.value).isEqualTo(SpokenLanguage.HINDI)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        // Started at, not picked now: no pack dialog, and nothing given back to keep.
        assertThat(c.packAsk.value).isNull()
        assertThat(picks).isEmpty()
        c.askForPack(null)
        c.dismissPack()
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_FEMALE)
    }

    @Test
    fun `No change kept by the video starts the sheet in its language, over the preset's voice`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.keepPresetVoice(VoiceChoice.BRITISH_FEMALE)
        c.restorePick(VoicePick(VoiceChoice.NONE, SpokenLanguage.HINDI))
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(c.language.value).isEqualTo(SpokenLanguage.HINDI)
        // Off and on again: still the video's own pick, not the preset's voice.
        c.setChangeVoice(false)
        c.setChangeVoice(true)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(c.language.value).isEqualTo(SpokenLanguage.HINDI)
    }

    @Test
    fun `a preset's language starts the sheet with its voice, and without one the voice starts as before`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.preselect(VoiceChoice.INDIAN_MALE, SpokenLanguage.HINDI)
        assertThat(c.language.value).isEqualTo(SpokenLanguage.HINDI)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_MALE)
        val old = controller(tools)
        old.preselect(VoiceChoice.INDIAN_MALE)
        assertThat(old.language.value).isEqualTo(SpokenLanguage.ENGLISH)
        assertThat(old.choice.value).isEqualTo(VoiceChoice.INDIAN_MALE)
    }

    @Test
    fun `the video's pick kept beside a choice saved with the screen comes back when Change voice is turned on`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.keepPresetVoice(VoiceChoice.BRITISH_FEMALE)
        c.keepProjectPick(VoicePick(VoiceChoice.AMERICAN_MALE, SpokenLanguage.ENGLISH))
        // The system closed the app: the screen kept No change, which wins now.
        c.restore(VoiceChoice.NONE, SpokenLanguage.ENGLISH)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.setChangeVoice(false)
        c.setChangeVoice(true)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.AMERICAN_MALE)
    }

    @Test
    fun `Continue takes the voice the sheet shows, and a saved voice still being listed no longer takes over`() {
        val tools = FakeTools(words, made)
        val phone = SlowSource()
        val c = controllerWith(tools, phone)
        c.restorePick(VoicePick(phone.voice, SpokenLanguage.HINDI))
        assertThat(c.restoring.value).isEqualTo(phone.voice)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.keepShown()
        phone.release.countDown()
        waitFor {
            c.menu.value.others
                .isNotEmpty()
        }
        Thread.sleep(100)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(c.restoring.value).isNull()
    }

    @Test
    fun `the voice sheet keeps its pick only on Continue, and Cancel puts back what it found`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.preselect(VoiceChoice.BRITISH_FEMALE)
        val found = c.snapshot()
        c.speakIn(SpokenLanguage.HINDI, keep = false)
        c.choose(VoiceChoice.INDIAN_MALE, keep = false)
        assertThat(picks).isEmpty()
        c.revert(found)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.BRITISH_FEMALE)
        assertThat(c.language.value).isEqualTo(SpokenLanguage.ENGLISH)
        assertThat(picks).isEmpty()
        // Still the preset's: declining its pack sets it back to No change, as before.
        c.dismissPack()
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        // Continue keeps it.
        c.speakIn(SpokenLanguage.HINDI, keep = false)
        c.choose(VoiceChoice.INDIAN_MALE, keep = false)
        c.keepShown()
        assertThat(picks).containsExactly(VoicePick(VoiceChoice.INDIAN_MALE, SpokenLanguage.HINDI))
        // Type the words keeps the voice it shows, also one it fell back to.
        c.keepShown(VoiceChoice.INDIAN_FEMALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        assertThat(picks.last()).isEqualTo(VoicePick(VoiceChoice.INDIAN_FEMALE, SpokenLanguage.HINDI))
    }

    @Test
    fun `with Change voice off the video's pick is only kept, and comes back when it is turned on`() {
        val tools = FakeTools(words, made)
        val c = controller(tools, changeVoice = false)
        c.restorePick(VoicePick(VoiceChoice.AMERICAN_FEMALE, SpokenLanguage.ENGLISH))
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.setChangeVoice(true)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.AMERICAN_FEMALE)
    }

    private fun rec() = project.clip(ClipId("rec")) as AudioClip

    /** Waits until [done] holds (the job's result lands after its work state clears). */
    private fun waitFor(done: () -> Boolean) =
        runBlocking { withTimeout(10_000) { while (!synchronized(this@VoiceChoiceControllerTest) { done() }) Thread.sleep(10) } }

    @Test
    fun `a voice made while the item changed is not put in`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        assertThat(c.work.value).isInstanceOf(VoiceWork.Voicing::class.java)
        // An edit (or an undo) meanwhile.
        project = project.setVoiceOver(ClipId("rec"), VoiceOver(VoiceChoice.NONE, SpokenLanguage.ENGLISH, WordsSource.SPOKEN, emptyList()))
        tools.release.countDown()
        waitFor { VoiceNote.CHANGED_MEANWHILE in notes }
        assertThat(rec().voiceOver?.generated).isNull()
    }

    @Test
    fun `a voice made onto the unchanged item plays, and No change plays the recording again`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        // A volume change meanwhile does not matter: the voice depends on the file and the words.
        c.makeVoice(ClipId("rec"), words, VoiceChoice.INDIAN_FEMALE, SpokenLanguage.ENGLISH)
        synchronized(this) { project = project.setVolume(ClipId("rec"), -6.0) }
        // The voice is made only now, so the volume change is really made while it is being made.
        tools.release.countDown()
        waitFor { rec().voiceOver?.generated != null }
        assertThat(rec().playedMedia).isEqualTo(made)
        assertThat(rec().volumeDb).isEqualTo(-6.0)
        assertThat(rec().media).isEqualTo(recording)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.NONE, SpokenLanguage.ENGLISH)
        assertThat(rec().playedMedia).isEqualTo(recording)
        assertThat(rec().voiceOver?.phrases).isEqualTo(words)
    }

    @Test
    fun `found words keep the item playing what it played until a voice is made, and open to check`() {
        val tools = FakeTools(words, made)
        tools.release.countDown()
        val c = controller(tools)
        c.choose(VoiceChoice.BRITISH_FEMALE)
        c.afterRecording(ClipId("rec"))
        waitFor { checked.isNotEmpty() }
        assertThat(rec().voiceOver?.phrases).isEqualTo(words)
        assertThat(c.pendingVoice(ClipId("rec"))).isEqualTo(VoiceChoice.BRITISH_FEMALE)
        assertThat(rec().voiceOver?.voice).isEqualTo(VoiceChoice.NONE)
        assertThat(rec().playedMedia).isEqualTo(recording)
        assertThat(checked).containsExactly(ClipId("rec"))
        assertThat(project.validate()).isEmpty()
    }

    @Test
    fun `without the pack the dialog asks for it, and nothing runs`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val c = controller(tools)
        c.choose(VoiceChoice.BRITISH_MALE)
        assertThat(c.packAsk.value?.files).isEqualTo(tools.manifest.files)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        assertThat(c.work.value).isNull()
        c.dismissPack()
        assertThat(c.packAsk.value).isNull()
    }

    @Test
    fun `Hindi keeps the voice's gender in an Indian voice, and an engine that does not load turns the choice off`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.choose(VoiceChoice.BRITISH_MALE)
        c.speakIn(SpokenLanguage.HINDI)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_MALE)
        assertThat(c.available).isTrue()
    }

    @Test
    fun `an engine that does not load turns the choice off and says so`() {
        val tools = FakeTools(words, made)
        tools.speakFails =
            com.itsluminous.clearmovie.data.voice
                .VoiceFailure(com.itsluminous.clearmovie.data.voice.VoiceFailure.Reason.NO_ENGINE)
        tools.release.countDown()
        val c = controller(tools)
        c.choose(VoiceChoice.BRITISH_MALE)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        waitFor { VoiceNote.NOT_ON_THIS_PHONE in notes }
        assertThat(c.available).isFalse()
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(c.askForPack(null)).isFalse()
        c.choose(VoiceChoice.BRITISH_MALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `the preset's default voice is preselected without asking for the pack, and asked for once the recording's words are wanted`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val c = controller(tools)
        c.preselect(VoiceChoice.BRITISH_FEMALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.BRITISH_FEMALE)
        // Preselecting never shows the pack dialog: recording is not blocked.
        assertThat(c.packAsk.value).isNull()
        val before = rec()
        c.afterRecording(ClipId("rec"))
        // The recording stays as it was made, and the dialog asks for what finding its words needs.
        assertThat(rec()).isEqualTo(before)
        assertThat(rec().playedMedia).isEqualTo(recording)
        assertThat(c.packAsk.value?.speech).isEqualTo(SpokenLanguage.ENGLISH)
        assertThat(c.work.value).isNull()
        // Its panel offers the default voice once the pack is there.
        assertThat(c.pendingVoice(ClipId("rec"))).isEqualTo(VoiceChoice.BRITISH_FEMALE)
        assertThat(notes).isEmpty()
        // Closed without the pack: the next recording plays as recorded, and is not asked about again.
        c.dismissPack()
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.afterRecording(ClipId("rec"))
        assertThat(c.packAsk.value).isNull()
        assertThat(rec()).isEqualTo(before)
    }

    @Test
    fun `a voice the user picked stays after the pack dialog is closed, as before`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val c = controller(tools)
        c.preselect(VoiceChoice.BRITISH_FEMALE)
        c.choose(VoiceChoice.INDIAN_MALE)
        assertThat(c.packAsk.value).isNotNull()
        c.dismissPack()
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_MALE)
    }

    @Test
    fun `with the pack a preselected voice finds the recording's words, as a chosen one does`() {
        val tools = FakeTools(words, made)
        tools.release.countDown()
        val c = controller(tools)
        c.preselect(VoiceChoice.AMERICAN_MALE)
        c.afterRecording(ClipId("rec"))
        waitFor { checked.isNotEmpty() }
        assertThat(rec().voiceOver?.phrases).isEqualTo(words)
        assertThat(c.pendingVoice(ClipId("rec"))).isEqualTo(VoiceChoice.AMERICAN_MALE)
        // The user can still change the voice for the next recording.
        c.choose(VoiceChoice.NONE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `no default, No change, or a phone where the voices cannot run leaves the choice at No change`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.preselect(null)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.preselect(VoiceChoice.NONE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        tools.engineWorks = false
        val off = controller(tools)
        off.preselect(VoiceChoice.INDIAN_MALE)
        assertThat(off.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(off.packAsk.value).isNull()
        val none = controller(VoiceTools.NONE)
        none.preselect(VoiceChoice.INDIAN_MALE)
        assertThat(none.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `a default voice is said in the language chosen, so an English-only voice becomes the Indian one for Hindi`() {
        val c = controller(FakeTools(words, made))
        c.speakIn(SpokenLanguage.HINDI)
        c.preselect(VoiceChoice.BRITISH_FEMALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_FEMALE)
    }

    @Test
    fun `with Change voice off no voice can be picked or preselected, and a recording is kept as recorded`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val c = controller(tools, changeVoice = false)
        c.preselect(VoiceChoice.BRITISH_FEMALE)
        c.restore(VoiceChoice.INDIAN_MALE, SpokenLanguage.HINDI)
        c.choose(VoiceChoice.AMERICAN_MALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        val before = rec()
        assertThat(c.afterRecording(ClipId("rec"))).isFalse()
        assertThat(rec()).isEqualTo(before)
        // Nothing that needs the pack offers it, and nothing runs.
        assertThat(c.askForPack(SpokenLanguage.ENGLISH)).isFalse()
        c.recognize(ClipId("rec"), SpokenLanguage.ENGLISH)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        assertThat(c.makeTyped(TrackId("voice"), 0, "hello", VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)).isFalse()
        c.restorePackAsk(steps = false, speech = null)
        assertThat(c.packAsk.value).isNull()
        assertThat(c.work.value).isNull()
        assertThat(notes).isEmpty()
        assertThat(rec()).isEqualTo(before)
    }

    @Test
    fun `turning Change voice off sets the choice back to No change and closes the pack dialog`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val c = controller(tools)
        c.choose(VoiceChoice.BRITISH_MALE)
        assertThat(c.packAsk.value).isNotNull()
        c.setChangeVoice(false)
        assertThat(c.changeVoice.value).isFalse()
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(c.packAsk.value).isNull()
        // On again: the sheet starts at the voice the user picked, which the video keeps (cm-voice-pick-sheet).
        c.setChangeVoice(true)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.BRITISH_MALE)
        c.choose(VoiceChoice.AMERICAN_MALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.AMERICAN_MALE)
    }

    @Test
    fun `turning Change voice off stops a voice being made, which puts nothing in`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        val before = rec()
        c.makeVoice(ClipId("rec"), words, VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        assertThat(c.work.value).isInstanceOf(VoiceWork.Voicing::class.java)
        c.setChangeVoice(false)
        tools.release.countDown()
        waitFor { c.work.value == null }
        assertThat(rec()).isEqualTo(before)
    }

    @Test
    fun `turning Change voice off takes away a failed voice's Try again`() {
        val tools = FakeTools(words, made)
        tools.speakFails = IllegalStateException("engine hiccup")
        tools.release.countDown()
        val c = controller(tools)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        waitFor { c.trouble.value != null }
        c.setChangeVoice(false)
        assertThat(c.trouble.value).isNull()
    }

    @Test
    fun `a voice item already made keeps playing its voice with Change voice off, and Use my recording still works`() {
        val tools = FakeTools(words, made)
        project =
            project.setVoiceOver(
                ClipId("rec"),
                VoiceOver(VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH, WordsSource.SPOKEN, words, made),
            )
        val c = controller(tools, changeVoice = false)
        assertThat(rec().playedMedia).isEqualTo(made)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.NONE, SpokenLanguage.ENGLISH)
        assertThat(rec().playedMedia).isEqualTo(recording)
    }

    @Test
    fun `turned on over the open editor, the sheet starts at the preset's voice, as a new visit would`() {
        val tools = FakeTools(words, made)
        val c = controller(tools, changeVoice = false)
        c.preselect(VoiceChoice.BRITISH_FEMALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.setChangeVoice(true)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.BRITISH_FEMALE)
        assertThat(c.packAsk.value).isNull()
        // A voice the user then picks is the video's own (cm-voice-pick-sheet): it comes back over the preset's.
        c.choose(VoiceChoice.AMERICAN_MALE)
        c.setChangeVoice(false)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.setChangeVoice(true)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.AMERICAN_MALE)
    }

    @Test
    fun `a pack download that ends after Change voice is turned off says nothing in the editor`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val downloads = FakeDownloads()
        val c = controller(tools, downloads = downloads)
        c.choose(VoiceChoice.BRITISH_MALE)
        c.downloadPack()
        downloads.state.value = PackDownloadState.Running(downloads.id, PackProgress(1, 10))
        c.setChangeVoice(false)
        // The worker goes on reporting its progress, then ends.
        downloads.state.value = PackDownloadState.Running(downloads.id, PackProgress(9, 10))
        tools.missing = emptyList()
        downloads.state.value = PackDownloadState.Done(downloads.id)
        assertThat(notes).isEmpty()
        assertThat(c.packAsk.value).isNull()
    }

    @Test
    fun `while Change voice is not read yet nothing that needs the pack runs or is offered`() {
        val tools = FakeTools(words, made)
        tools.missing = tools.manifest.files
        val c = controller(tools, changeVoice = null)
        c.choose(VoiceChoice.BRITISH_MALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.restore(VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        assertThat(c.askForPack(null)).isFalse()
        assertThat(c.afterRecording(ClipId("rec"))).isFalse()
        c.restorePackAsk(steps = false, speech = null)
        assertThat(c.packAsk.value).isNull()
        assertThat(c.work.value).isNull()
    }

    @Test
    fun `a voice stopped by turning Change voice off is not told as the user's own Stop`() {
        val tools = FakeTools(words, made)
        val c = controller(tools)
        c.makeVoice(ClipId("rec"), words, VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        c.setChangeVoice(false)
        tools.release.countDown()
        waitFor { c.work.value == null }
        assertThat(runBlocking { kotlinx.coroutines.withTimeoutOrNull(300) { c.outcomes.first() } }).isNull()
    }

    @Test
    fun `before Change voice is read the choice saved with the screen is kept, then dropped if it is off`() {
        val tools = FakeTools(words, made)
        val c = controller(tools, changeVoice = null)
        c.restore(VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.BRITISH_MALE)
        c.setChangeVoice(false)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
    }
}
