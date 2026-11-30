package com.itsluminous.clearmovie.voice

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.voice.PackVoiceTools
import com.itsluminous.clearmovie.data.voice.VoicePackStore
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PiperVoice
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceOver
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.domain.model.setVoiceOver
import com.itsluminous.clearmovie.domain.model.validate
import com.itsluminous.clearmovie.domain.voice.Phrases
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Piper's Hindi voices on a device (cm-voice-piper), through the pack's real engine: the engine zip
 * for this processor and `voices-piper-hindi.zip` go in through the app's own import (no voices
 * file), each voice says typed Hindi words, a voice item is voiced at its phrases' times over a
 * music row, and the video is exported. It needs the pack's files, never in the repo's tests: put
 * them under the app's external files in `piperpack/`. Without them, or on an app heap too small
 * for the engine and an export (CI's API 29 emulator gives 16 MB), it is skipped and says why.
 * Outputs land in `render-tests/`, the report in the log (tag PiperCheck).
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PiperVoiceDeviceTest {
    private val h = ExportHarness()
    private val external: File get() = checkNotNull(h.context.getExternalFilesDir(null))
    private val voiceRow = TrackId("voice")
    private val musicRow = TrackId("music")

    private fun asset(name: String) =
        requireNotNull(
            h.context.assets
                .open(name)
                .bufferedReader()
                .use { VoicePackManifest.parse(it.readText()) },
        )

    private val manifest by lazy {
        asset(VoicePackStore.MANIFEST_ASSET) + asset(VoicePackStore.HINDI_HD_MANIFEST_ASSET) + asset(VoicePackStore.PIPER_MANIFEST_ASSET)
    }
    private val abi by lazy {
        (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).first { manifest.supports(it) }
    }
    private val store by lazy { VoicePackStore(h.context.filesDir, manifest, abi) { Long.MAX_VALUE / 4 } }
    private val tools by lazy {
        PackVoiceTools(store, h.app.appFiles, VoiceRecordings(h.app.appFiles, { error("no microphone") }, exportBusy = { false }))
    }

    /** Whether this test replaced the phone's voice pack with its own files (a skipped run leaves it alone). */
    private var replaced = false

    @After
    fun tearDown() {
        // The pack this test put in goes, so later tests see the phone as they expect.
        if (replaced) runCatching { tools.removePack() }
        h.cleanUp()
    }

    private fun log(line: String) {
        Log.i(TAG, line)
        RenderHarness.report("piper $line")
    }

    private fun durationMs(file: File): Long =
        MediaMetadataRetriever().use {
            it.setDataSource(file.path)
            it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        }

    private fun audioFormat(file: File): MediaFormat {
        val e = MediaExtractor()
        try {
            e.setDataSource(file.path)
            return (0 until e.trackCount).map(e::getTrackFormat).first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        } finally {
            e.release()
        }
    }

    private fun keep(
        id: ProjectId,
        media: MediaRef.Copied,
        name: String,
    ): File {
        val out = File(File(external, "render-tests").apply { mkdirs() }, name)
        h.app.appFiles
            .copiedFile(id, media)
            .copyTo(out, overwrite = true)
        return out
    }

    @Test
    fun piperVoicesSpeakHindiFromTheirAddOnAndTheirItemExports() {
        val heapMb = Runtime.getRuntime().maxMemory() / MB
        assumeTrue(
            "Skipped: the app heap is $heapMb MB, under $MIN_HEAP_MB MB (CI's API 29 emulator gives 16 MB), " +
                "too small for a Piper voice and an export beside it",
            heapMb >= MIN_HEAP_MB,
        )
        // Made by the app, so files pushed into it by adb can be read here.
        val dir = File(external, "piperpack").apply { mkdirs() }
        val wanted =
            manifest.files.filter {
                (it.part == VoicePackFile.ENGINE && it.abi == abi) || it.part == VoicePackFile.VOICES_PIPER_HI
            }
        assumeTrue(
            "Skipped: needs ${wanted.joinToString { it.file }} in the app's external files under piperpack/ (by hand only)",
            wanted.all { File(dir, it.file).isFile },
        )
        h.setUp()
        replaced = true
        tools.removePack()
        val t0 = System.nanoTime()
        val added = tools.addPackFiles(wanted.map { f -> { File(dir, f.file).inputStream() } }) {}
        log(
            "heapMB=$heapMb abi=$abi added=${added.added.map {
                it.file
            }} rejected=${added.rejected} ms=${(System.nanoTime() - t0) / 1_000_000}",
        )
        assertThat(added.added.map { it.file }).containsExactlyElementsIn(wanted.map { it.file })
        // Piper needs the engine and its own file only: the pack's voices file is not here, and not asked for.
        assertThat(store.missing(null, PiperVoice.HINDI_MALE)).isEmpty()
        assertThat(store.voicesAdded()).isFalse()
        assertThat(store.piperBytes()).isEqualTo(manifest.piper().single().unpackedBytes)
        assertThat(tools.checkEngine()).isTrue()

        // 1. Typed Hindi words in each voice, at the voice's own pace.
        val typed = mutableMapOf<PiperVoice, Pair<File, List<VoicePhrase>>>()
        for (voice in PiperVoice.entries) {
            val id = ProjectId(RandomIds.next())
            val t = System.nanoTime()
            val made = tools.speak(id, Phrases.fromTyped(TYPED), voice, SpokenLanguage.HINDI, null) {}
            val file = keep(id, made.media, "piper-typed-${voice.id}.m4a")
            val ms = durationMs(file)
            val f = audioFormat(file)
            log(
                "typed voice=${voice.id} ms=${(System.nanoTime() - t) / 1_000_000} lengthMs=${made.lengthMs} fileMs=$ms " +
                    "rate=${f.getInteger(MediaFormat.KEY_SAMPLE_RATE)} starts=${made.phrases.map { it.startMs }} file=${file.name}",
            )
            assertThat(made.lengthMs).isIn(2_000L..20_000L)
            // The file ends with four silent AAC frames not counted as sound (about 190 ms at 22.05 kHz).
            assertThat(ms - made.lengthMs).isIn(0L..PADDING_MS)
            assertThat(f.getString(MediaFormat.KEY_MIME)).isEqualTo(MediaFormat.MIMETYPE_AUDIO_AAC)
            typed[voice] = file to made.phrases
        }

        // 2. A voice item voiced at its phrases' times (the female typed file as its recording, its phrases where that
        // voice said them), in the male voice, over music, and exported.
        val (recorded, said) = typed.getValue(PiperVoice.HINDI_FEMALE)
        val id = ProjectId(RandomIds.next())
        val ref =
            MediaRef.Copied(
                VoiceRecordingFiles.nameFor(
                    "piperrec" +
                        RandomIds
                            .next()
                            .filter { it.isLetterOrDigit() }
                            .lowercase()
                            .take(8),
                ),
            )
        val recording = h.app.appFiles.copiedFile(id, ref)
        recording.parentFile?.mkdirs()
        recorded.copyTo(recording, overwrite = true)
        val recordedMs = durationMs(recording)
        val clip = requireNotNull(recordingClip(ClipId("rec"), ref, startMs = 1_000, recordedMs = recordedMs, videoEndMs = 12_000))
        val phrases = said
        val t = System.nanoTime()
        val made = tools.speak(id, phrases, PiperVoice.HINDI_MALE, SpokenLanguage.HINDI, recordedMs) {}
        val voiced = keep(id, made.media, "piper-item.m4a")
        log(
            "item voice=${PiperVoice.HINDI_MALE.id} ms=${(System.nanoTime() - t) / 1_000_000} recordedMs=$recordedMs " +
                "fileMs=${durationMs(voiced)} starts=${made.phrases.map { it.startMs }} cut=${made.cut} file=${voiced.name}",
        )
        // As long as the recording, so trims and splits stay right; each phrase at its own time.
        assertThat(made.lengthMs).isEqualTo(recordedMs)
        assertThat(durationMs(voiced) - recordedMs).isIn(-50L..PADDING_MS)
        assertThat(made.phrases.map { it.startMs }).isEqualTo(phrases.map { it.startMs })
        assertThat(made.cut).isEmpty()
        val music = MediaRef.Store(h.insert("fixtures/speech.m4a", "audio/mp4").toString())
        var project =
            ProjectFactory
                .blank(id)
                .addToMain(listOf(h.photo(12_000)))
                .addRow(TrackType.AUDIO, AudioRole.MUSIC, id = musicRow)
                .addToTrack(musicRow, AudioClip(ClipId("music"), music, 0, 3_000, 3_000), 0)
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .addRecording(clip, voiceRow)
                .rename("piper-export")
        project =
            project.setVoiceOver(
                clip.id,
                VoiceOver(PiperVoice.HINDI_MALE, SpokenLanguage.HINDI, WordsSource.SPOKEN, made.phrases, made.media),
            )
        assertThat(project.validate()).isEmpty()
        assertThat((project.clip(clip.id) as AudioClip).voiceOver?.voice).isEqualTo(PiperVoice.HINDI_MALE)
        assertThat(runBlocking { h.app.projectRepository.createDraft(project, inEditor = false) }).isTrue()
        val done = (runBlocking { h.pipeline().run(project.id, ExportQuality.SMALL, "piper-export") {} } as ExportOutcome.Done).done
        h.exported(done.uri)
        val probe = h.probe(done.uri)
        val out = h.keep(done.uri, "piper-export.mp4")
        log("export file=${out.name} bytes=${out.length()} videoUs=${probe.videoDurationUs} audio=${probe.audioMime}")
        assertThat(probe.audioMime).isEqualTo(MediaFormat.MIMETYPE_AUDIO_AAC)
        assertThat(probe.videoDurationUs).isAtLeast(11_000_000L)

        // 3. Intelligible, with its affricates: the pack's own Hindi recognizer hears each typed file, when it is here too.
        val recognizer = manifest.files.firstOrNull { it.part == VoicePackFile.SPEECH_HI }
        if (recognizer != null && File(dir, recognizer.file).isFile) {
            assertThat(tools.addPackFiles(listOf { File(dir, recognizer.file).inputStream() }) {}.added).hasSize(1)
            val checks = PiperVoice.entries.map { it to TYPED } + PiperVoice.entries.map { it to AFFRICATES }
            var heardWords = 0
            var allWords = 0
            for ((voice, text) in checks) {
                val sid = ProjectId(RandomIds.next())
                val made2 = tools.speak(sid, Phrases.fromTyped(text), voice, SpokenLanguage.HINDI, null) {}
                val heard = tools.recognize(sid, made2.media, SpokenLanguage.HINDI).joinToString(" ") { it.text }
                val words = text.replace(Regex("[।.,]"), " ").split(' ').filter { it.isNotBlank() }
                val got = words.count { it in heard.split(' ') }
                heardWords += got
                allWords += words.size
                log("heard voice=${voice.id} words=$got/${words.size} text=$text heard=$heard")
            }
            // Speech recognition mishears some words; most must come through.
            assertThat(heardWords * 100 / allWords).isAtLeast(60)
        } else {
            log("heard: skipped, no ${recognizer?.file} under piperpack/")
        }

        // 4. English words in Hindi text: without the pack's voices file (its dictionary) they are read by rule.
        val mixedId = ProjectId(RandomIds.next())
        val mixed = tools.speak(mixedId, Phrases.fromTyped(MIXED), PiperVoice.HINDI_MALE, SpokenLanguage.HINDI, null) {}
        val mixedFile = keep(mixedId, mixed.media, "piper-mixed-english.m4a")
        log("mixed byRule=${mixed.byRule} lengthMs=${mixed.lengthMs} file=${mixedFile.name}")
        assertThat(mixed.byRule).containsAtLeast("Diwali", "party")
        assertThat(mixed.lengthMs).isAtLeast(1_000L)
    }

    private companion object {
        const val TAG = "PiperCheck"
        const val MB = 1024L * 1024
        const val MIN_HEAP_MB = 32L

        /** The most a voice file may run past its counted length: its silent end frames, and rounding. */
        const val PADDING_MS = 350L
        const val TYPED = "दिवाली की पार्टी में आपका स्वागत है। कृपया अपनी सीट पर बैठिए।"
        const val MIXED = "आज की Diwali party में आपका welcome है।"

        /** च, छ, ज and झ, which Piper reads only as espeak's two-letter affricates. */
        const val AFFRICATES = "आज जयपुर में चाय पीने चलेंगे। छत पर झूला है।"
    }
}
