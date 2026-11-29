package com.itsluminous.clearmovie.voice

import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.voice.AndroidPhoneTts
import com.itsluminous.clearmovie.data.voice.PhoneVoiceSource
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceOver
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.domain.voice.PhoneVoices
import com.itsluminous.clearmovie.domain.voice.Phrases
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The phone's own text-to-speech for real (cm-voice-phone-tts), by hand only (`-e cm.phonetts
 * true`), on a phone or image that has an engine (the AOSP emulator has none). It lists every voice
 * the engines report and the offline ones the app would offer (to the log), says the study's
 * sentence in the best offered voice (Hindi first), and exports it over a photo. The voice file and
 * the export go to `render-tests/` for ffprobe and a listen.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PhoneTtsRealCheck {
    private val h = ExportHarness()

    @After
    fun tearDown() = h.cleanUp()

    @Test
    fun phoneVoiceSaysTheWordsIntoAVoiceFileAndTheExport() {
        val mode = InstrumentationRegistry.getArguments().getString("cm.phonetts")
        assumeTrue("by hand only", mode == "true" || mode == "fake")
        h.setUp()
        // "fake": the same steps with the test engine, to tell this device's encoder from its engine.
        val tts = if (mode == "fake") FakePhoneTts() else AndroidPhoneTts(h.context)
        val all = requireNotNull(tts.voices()) { "the engines could not be listed" }
        all.forEach { Log.i(TAG, "voice ${it.engine} ${it.name} ${it.localeTag} network=${it.networkRequired} features=${it.features}") }
        val offered = PhoneVoices.offered(all)
        Log.i(TAG, "engines ${all.map { it.engine }.distinct()}; ${all.size} voices; offered ${offered.map { it.id }}")
        assumeTrue("no offline voice in the app's languages here", offered.isNotEmpty())
        val voice = offered.first()
        val language = voice.locale.language
        val words = if (voice.locale == PhoneLocale.HINDI) HINDI else ENGLISH
        val recordings = VoiceRecordings(h.app.appFiles, { error("no microphone") }, { false })
        val source = PhoneVoiceSource({ tts }, recordings, File(h.context.cacheDir, "phone-voice"))
        val id = ProjectId(RandomIds.next())
        val t0 = System.nanoTime()
        val spoken = source.speak(id, Phrases.fromTyped(words), voice, language, null) {}
        Log.i(TAG, "said in ${voice.id}: ${spoken.lengthMs} ms long in ${(System.nanoTime() - t0) / 1_000_000} ms")
        val probed =
            MediaExtractor().run {
                try {
                    setDataSource(
                        h.app.appFiles
                            .copiedFile(id, spoken.media)
                            .path,
                    )
                    getTrackFormat(0).getLong(MediaFormat.KEY_DURATION) / 1000
                } finally {
                    release()
                }
            }
        Log.i(TAG, "voice file is $probed ms by its container, item ${spoken.lengthMs} ms")
        val row = TrackId("voice")
        val base =
            ProjectFactory
                .blank(id, RandomIds)
                .addToMain(listOf(h.photo(spoken.lengthMs + 1_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = row)
                .rename("Phone voice real")
        val clip =
            requireNotNull(recordingClip(RandomIds.clipId(), spoken.media, 0, spoken.lengthMs, spoken.lengthMs + 1_000))
                .copy(voiceOver = VoiceOver(voice, language, WordsSource.TYPED, spoken.phrases))
        val project = base.addRecording(clip, row)
        assertThat(runBlocking { h.app.projectRepository.createDraft(project, inEditor = false) }).isTrue()
        val out = File(checkNotNull(h.context.getExternalFilesDir(null)), "render-tests").apply { mkdirs() }
        h.app.appFiles
            .copiedFile(id, spoken.media)
            .copyTo(File(out, "phone-voice-real.m4a"), overwrite = true)
        val outcome = runBlocking { h.pipeline().run(id, ExportQuality.SMALL, "Phone voice real") {} }
        val done = (outcome as ExportOutcome.Done).done
        h.exported(done.uri)
        h.keep(done.uri, "phone-voice-real-export.mp4")
        assertThat(voice).isInstanceOf(PhoneVoice::class.java)
    }

    private companion object {
        const val TAG = "PhoneTtsRealCheck"
        const val HINDI = "दिवाली की पार्टी में आपका स्वागत है। कृपया अपनी सीट पर बैठिए।"
        const val ENGLISH = "Welcome Priya and Arjun to the Diwali party. Please take your seats."
    }
}
