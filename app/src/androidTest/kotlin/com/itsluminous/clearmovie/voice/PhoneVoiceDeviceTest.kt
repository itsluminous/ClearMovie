package com.itsluminous.clearmovie.voice

import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.di.RecordModule
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.TYPE_WORDS_OPTION
import com.itsluminous.clearmovie.ui.editor.VOICE_CHOICE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_LANGUAGE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_MAKE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_TYPED_TAG
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.rowAddTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * The phone's own voices in the app (cm-voice-phone-tts), with [FakePhoneTts] in place of the
 * engine (the emulator has none): the Record voice sheet offers the offline ones beside the pack's,
 * named by language with a number; typed Hindi words are made in one without the voice pack; the
 * item is AAC like a pack voice's, and the export carries it. With Change voice off none shows and
 * the engine is not even asked. `-e phonevoiceshots <prefix>` saves screenshots into `screens/`;
 * every run keeps the voice file and the export in `render-tests/`.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PhoneVoiceDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val tts = FakePhoneTts()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val shots: String? get() = InstrumentationRegistry.getArguments().getString("phonevoiceshots")
    private val voiceRow = TrackId("voice")
    private val packDir: File get() = File(h.context.filesDir, "voice-pack/v1")

    @Before
    fun setUp() {
        h.setUp()
        RecordModule.testPhoneTts = tts
    }

    @After
    fun tearDown() {
        RecordModule.testPhoneTts = null
        h.cleanUp()
        runBlocking { h.app.voiceChange.set(true) }
    }

    private fun present(matcher: SemanticsMatcher): Boolean =
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: ComposeNotIdleException) {
            false
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeoutMs: Long = 30_000,
    ) = compose.waitUntil(timeoutMs) { present(matcher) }

    private fun shown(tag: String) = present(hasTestTag(tag))

    private fun shot(name: String) {
        val prefix = shots ?: return
        Thread.sleep(900)
        val dir = File(checkNotNull(h.context.getExternalFilesDir(null)), "screens").apply { mkdirs() }
        val bitmap = checkNotNull(automation.takeScreenshot())
        FileOutputStream(File(dir, "$prefix-$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun video(): Project {
        val project =
            ProjectFactory
                .blank(ProjectId(RandomIds.next()), RandomIds)
                .addToMain(listOf(h.photo(8_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .rename("Diwali party")
        assertThat(runBlocking { h.app.projectRepository.createDraft(project, inEditor = true) }).isTrue()
        return project
    }

    private fun openSheet() {
        waitFor(hasTestTag(PREVIEW_TAG))
        Thread.sleep(1_500)
        if (shown(TIMELINE_ROWS_TOGGLE_TAG) &&
            !shown(rowAddTag(voiceRow.value))
        ) {
            compose.onNodeWithTag(TIMELINE_ROWS_TOGGLE_TAG).performClick()
        }
        val note = h.context.getString(R.string.editor_brought_back)
        compose.waitUntil(30_000) { compose.onAllNodes(hasText(note)).fetchSemanticsNodes().isEmpty() }
        val plus = hasTestTag(rowAddTag(voiceRow.value)) or hasTestTag(rowEndPlusTag(voiceRow.value))
        waitFor(plus)
        compose.onNode(plus).performSemanticsAction(SemanticsActions.OnClick)
        waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
    }

    /** Opens dropdown [field], scrolled into view first (the sheet scrolls on a small screen). */
    private fun openMenu(field: String) {
        compose.onNodeWithTag(field).performScrollTo().performClick()
    }

    /** Picks menu item [item] (scrolled into view: the menu scrolls on a small screen) and waits until its menu has closed. */
    private fun pick(item: String) {
        compose.onNodeWithTag(item).performScrollTo().performClick()
        compose.waitUntil(10_000) { !shown(item) }
        compose.waitForIdle()
    }

    private fun voiceItem(project: Project): AudioClip? =
        runBlocking { h.app.projectRepository.read(project.id) }?.track(voiceRow)?.clips?.singleOrNull() as? AudioClip

    private fun tag(name: String) = "${VOICE_CHOICE_TAG}_phone_" + name.lowercase().replace(Regex("[^a-z0-9]"), "_")

    private fun packFiles(): List<File> = packDir.walkTopDown().filter { it.isFile }.toList()

    @Test
    fun typedHindiWordsInAPhoneVoiceAreMadeWithoutThePackAndExported() {
        val packBefore = packFiles()
        val project = video()
        val hindi = h.context.getString(R.string.voice_phone_hindi)
        ActivityScenario.launch(MainActivity::class.java).use {
            openSheet()
            // Typed words pick their voice in their own panel, under the language (cm-voice-pick-sheet).
            compose.onNodeWithTag(insertOptionTag(TYPE_WORDS_OPTION)).performScrollTo().performClick()
            waitFor(hasTestTag(VOICE_TYPED_TAG))
            waitFor(hasTestTag(VOICE_CHOICE_TAG))
            openMenu(VOICE_CHOICE_TAG)
            // English first: the Indian English phone voice, alone in its group, so with no number.
            waitFor(hasTestTag(tag(FakePhoneTts.INDIAN_ENGLISH)))
            compose
                .onNodeWithTag(
                    tag(FakePhoneTts.INDIAN_ENGLISH),
                ).assertTextContains(h.context.getString(R.string.voice_phone_indian_english))
            // The network voice and the one not installed are never offered, in either language.
            assertThat(shown(tag("hi-in-x-hia-network"))).isFalse()
            shot("phone-voices-english")
            pick(tag(FakePhoneTts.INDIAN_ENGLISH))
            // A phone voice needs nothing from the pack for typed words: no pack dialog.
            assertThat(shown(VOICE_PACK_DIALOG_TAG)).isFalse()
            openMenu(VOICE_LANGUAGE_TAG)
            waitFor(hasTestTag("${VOICE_LANGUAGE_TAG}_hindi"))
            pick("${VOICE_LANGUAGE_TAG}_hindi")
            // Hindi picks the phone's first Hindi voice, numbered as there are two.
            compose.onNodeWithTag(VOICE_CHOICE_TAG).assertTextContains(String.format(Locale.getDefault(), "%s %d", hindi, 1))
            openMenu(VOICE_CHOICE_TAG)
            waitFor(hasTestTag(tag(FakePhoneTts.HINDI_2)))
            assertThat(shown(tag("hi-in-x-hia-network"))).isFalse()
            assertThat(shown(tag("hi-in-x-hie-local"))).isFalse()
            assertThat(shown(tag("hi-IN-language"))).isFalse()
            assertThat(shown(tag(FakePhoneTts.INDIAN_ENGLISH))).isFalse()
            shot("phone-voices-hindi")
            pick(tag(FakePhoneTts.HINDI_2))
            compose.onNodeWithTag(VOICE_CHOICE_TAG).assertTextContains(String.format(Locale.getDefault(), "%s %d", hindi, 2))
            assertThat(shown(VOICE_PACK_DIALOG_TAG)).isFalse()
            shot("phone-voice-chosen")
            compose.onNodeWithTag(VOICE_TYPED_TAG).performScrollTo().performTextInput(WORDS)
            shot("phone-voice-typed")
            // Its semantics action, not a touch: on a small screen the keyboard covers the button.
            compose.onNodeWithTag(VOICE_MAKE_TAG).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(30_000) { voiceItem(project) != null }
            Thread.sleep(1_000)
            assertThat(shown(VOICE_PACK_DIALOG_TAG)).isFalse()
        }
        val item = requireNotNull(voiceItem(project))
        val over = requireNotNull(item.voiceOver)
        assertThat(over.voice).isEqualTo(PhoneVoice(PhoneLocale.HINDI, FakePhoneTts.ENGINE, FakePhoneTts.HINDI_2))
        assertThat(over.source).isEqualTo(WordsSource.TYPED)
        assertThat(over.language).isEqualTo(SpokenLanguage.HINDI)
        // One phrase per sentence, with its danda for the engine, each said once at the voice's own pace (typed words are not fitted).
        assertThat(tts.said.map { it.first }.toSet()).containsExactly(FakePhoneTts.HINDI_2)
        assertThat(tts.said.map { it.second }).containsExactly("दिवाली की पार्टी में आपका स्वागत है।", "कृपया अपनी सीट पर बैठिए।").inOrder()
        assertThat(tts.said.map { it.third }.toSet()).containsExactly(1f)
        // Nothing of the voice pack was needed, or added.
        assertThat(packFiles()).isEqualTo(packBefore)
        // The item's own file: AAC in M4A, mono at the engine's rate, as long as the item.
        val file = h.app.appFiles.copiedFile(project.id, item.media as MediaRef.Copied)
        val format = audioFormat(file)
        assertThat(format.getString(MediaFormat.KEY_MIME)).isEqualTo("audio/mp4a-latm")
        assertThat(format.getInteger(MediaFormat.KEY_SAMPLE_RATE)).isEqualTo(FakePhoneTts.RATE)
        assertThat(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).isEqualTo(1)
        val sayMs = tts.said.sumOf { it.second.codePointCount(0, it.second.length) * FakePhoneTts.MS_PER_LETTER.toLong() }
        assertThat(item.sourceDurationMs).isAtLeast(sayMs)
        // Never shorter than the item (an export would refuse it); longer only by the encoder's padded tail of silence.
        val fileMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
        assertThat(fileMs).isAtLeast(item.sourceDurationMs - 34)
        assertThat(fileMs).isAtMost(item.sourceDurationMs + 250)
        val kept = File(checkNotNull(h.context.getExternalFilesDir(null)), "render-tests").apply { mkdirs() }
        file.copyTo(File(kept, "phone-voice-item.m4a"), overwrite = true)
        // The export carries it: the fake's tone while the item plays, and silence after (the video has no other sound).
        val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.SMALL, "Phone voice") {} }
        val done = (outcome as ExportOutcome.Done).done
        h.exported(done.uri)
        val pcm = RenderHarness.decodeAudio(h.keep(done.uri, "phone-voice-export.mp4"))
        val start = item.startMs / 1000.0
        val during = RenderHarness.toneDb(pcm, FakePhoneTts.TONE_HZ, start + 0.3, start + 1.5)
        val after = RenderHarness.toneDb(pcm, FakePhoneTts.TONE_HZ, start + item.durationMs / 1000.0 + 0.5, 7.5)
        RenderHarness.report("phone-voice export: tone %.1f dBFS while it speaks, %.1f dBFS after".format(Locale.ROOT, during, after))
        assertThat(during).isGreaterThan(-30.0)
        assertThat(after).isLessThan(-60.0)
    }

    @Test
    fun withChangeVoiceOffNoPhoneVoiceShowsAndTheEngineIsNotAsked() {
        runBlocking { h.app.voiceChange.set(false) }
        video()
        ActivityScenario.launch(MainActivity::class.java).use {
            openSheet()
            Thread.sleep(1_000)
            assertThat(shown(VOICE_CHOICE_TAG)).isFalse()
            assertThat(shown(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
        }
        assertThat(tts.listed).isEqualTo(0)
    }

    private fun audioFormat(file: File): MediaFormat {
        val e = MediaExtractor()
        try {
            e.setDataSource(file.path)
            return (0 until e.trackCount)
                .map(
                    e::getTrackFormat,
                ).single { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
        } finally {
            e.release()
        }
    }

    private companion object {
        const val WORDS = "दिवाली की पार्टी में आपका स्वागत है। कृपया अपनी सीट पर बैठिए।"
    }
}
