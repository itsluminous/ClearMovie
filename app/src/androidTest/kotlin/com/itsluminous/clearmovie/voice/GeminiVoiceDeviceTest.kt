package com.itsluminous.clearmovie.voice

import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.voice.GeminiSpeech
import com.itsluminous.clearmovie.data.voice.VoiceFailure
import com.itsluminous.clearmovie.di.RecordModule
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.MediaRef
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
import com.itsluminous.clearmovie.ui.components.MORE_BELOW_TAG
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.TYPE_WORDS_OPTION
import com.itsluminous.clearmovie.ui.editor.VOICE_CHOICE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_LANGUAGE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_MAKE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_STATUS_BAR_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_STATUS_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_STOP_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_TRY_AGAIN_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_TYPED_TAG
import com.itsluminous.clearmovie.ui.editor.VoiceTrouble
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.text
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.rowAddTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_AGREE_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_KEY_FIELD_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_KEY_SAVE_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_KEY_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_NOTICE_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_GEMINI_TAG
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.net.UnknownHostException
import java.util.Locale

/**
 * Gemini voices in the app (cm-voice-gemini), with [FakeGeminiServer] in place of Google (tests never
 * reach it, and no key is real): Settings turns them on only through the notice, takes the key and
 * shows back its end; the Record voice sheet then offers them under their own header; typed words go
 * to the fake server one phrase at a time, with the key in the header, and come back as an AAC voice
 * item that the export carries; a refused key, no connection and a used-up limit each say so, with
 * Try again. `-e geminishots <prefix>` saves screenshots into `screens/` (`-e geminilocale hi` shows
 * the app in Hindi); every run keeps the voice file and the export in `render-tests/`.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class GeminiVoiceDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val args get() = InstrumentationRegistry.getArguments()
    private val shots: String? get() = args.getString("geminishots")
    private val voiceRow = TrackId("voice")

    /** A made-up key: the fake server accepts it, Google never sees it. */
    private val key = "test-not-a-real-key-for-device-tests-WXYZ"

    private var answers: List<FakeGeminiServer.Answer> = emptyList()
    private var server = FakeGeminiServer(emptyList())

    @Before
    fun setUp() {
        h.setUp()
        args.getString("geminilocale")?.let { shell("cmd locale set-app-locales ${h.context.packageName} --locales $it") }
        RecordModule.testGeminiSpeech = GeminiSpeech { server.open(it) }
        runBlocking {
            h.app.gemini.turnOff()
            h.app.gemini.removeKey()
        }
    }

    @After
    fun tearDown() {
        RecordModule.testGeminiSpeech = null
        runBlocking {
            h.app.gemini.turnOff()
            h.app.gemini.removeKey()
        }
        if (args.getString("geminilocale") != null) shell("cmd locale set-app-locales ${h.context.packageName} --locales \"\"")
        h.cleanUp()
        runBlocking { h.app.voiceChange.set(true) }
    }

    private fun shell(command: String) {
        automation.executeShellCommand(command).close()
        Thread.sleep(500)
    }

    private fun serve(vararg a: FakeGeminiServer.Answer) {
        answers = a.toList()
        server = FakeGeminiServer(answers)
    }

    /** A server that says each request as a voice would, its phrases apart (cm-gemini-rate-limit). */
    private fun serveSpeech() {
        server = FakeGeminiServer(emptyList()) { FakeGeminiServer.speech(it, hz = TONE_HZ) }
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
        compose.waitForIdle()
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

    private fun turnOnWithKey() =
        runBlocking {
            h.app.gemini.agree()
            assertThat(h.app.gemini.saveKey(key)).isTrue()
            h.app.gemini.state
                .filterNotNull()
                .first { it.ready }
        }

    private fun openSheet() {
        waitFor(hasTestTag(PREVIEW_TAG))
        Thread.sleep(1_500)
        if (shown(TIMELINE_ROWS_TOGGLE_TAG) && !shown(rowAddTag(voiceRow.value))) {
            compose.onNodeWithTag(TIMELINE_ROWS_TOGGLE_TAG).performClick()
        }
        val note = h.context.getString(R.string.editor_brought_back)
        compose.waitUntil(30_000) { compose.onAllNodes(hasText(note)).fetchSemanticsNodes().isEmpty() }
        val plus = hasTestTag(rowAddTag(voiceRow.value)) or hasTestTag(rowEndPlusTag(voiceRow.value))
        waitFor(plus)
        compose.onNode(plus).performSemanticsAction(SemanticsActions.OnClick)
        waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
    }

    private fun openMenu(field: String) {
        compose.onNodeWithTag(field).performScrollTo().performClick()
    }

    private fun pick(item: String) {
        compose.onNodeWithTag(item).performScrollTo().performClick()
        compose.waitUntil(10_000) { !shown(item) }
        compose.waitForIdle()
    }

    private fun voiceItem(project: Project): AudioClip? =
        runBlocking { h.app.projectRepository.read(project.id) }?.track(voiceRow)?.clips?.singleOrNull() as? AudioClip

    private fun tag(voice: GeminiVoice) = "${VOICE_CHOICE_TAG}_${voice.id}"

    /** Opens Type the words in [voice] and types [words], up to Make voice. */
    private fun typeIn(
        voice: GeminiVoice,
        words: String,
        hindi: Boolean = false,
    ) {
        openSheet()
        // Typed words pick their voice in their own panel, under the language (cm-voice-pick-sheet).
        compose.onNodeWithTag(insertOptionTag(TYPE_WORDS_OPTION)).performScrollTo().performClick()
        waitFor(hasTestTag(VOICE_TYPED_TAG))
        waitFor(hasTestTag(VOICE_CHOICE_TAG))
        if (hindi) {
            openMenu(VOICE_LANGUAGE_TAG)
            waitFor(hasTestTag("${VOICE_LANGUAGE_TAG}_hindi"))
            pick("${VOICE_LANGUAGE_TAG}_hindi")
        }
        openMenu(VOICE_CHOICE_TAG)
        waitFor(hasTestTag(tag(voice)))
        compose.onNodeWithTag(tag(voice)).performScrollTo()
        shot("3-voice-list")
        pick(tag(voice))
        // Gemini's voices need nothing from the voice pack: no pack dialog.
        assertThat(shown(VOICE_PACK_DIALOG_TAG)).isFalse()
        waitFor(hasText(h.context.getString(R.string.voice_gemini_note)))
        shot("4-voice-chosen")
        compose.onNodeWithTag(VOICE_TYPED_TAG).performScrollTo().performTextInput(words)
    }

    private fun makeVoice() {
        // Its semantics action, not a touch: on a small screen the keyboard covers the button.
        compose.onNodeWithTag(VOICE_MAKE_TAG).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun typedWordsInAGeminiVoiceComeFromTheServerAsAVoiceItemThatExports() {
        serveSpeech()
        turnOnWithKey()
        val project = video()
        ActivityScenario.launch(MainActivity::class.java).use {
            typeIn(GeminiVoice.FEMALE, WORDS, hindi = true)
            makeVoice()
            compose.waitUntil(60_000) { voiceItem(project) != null }
        }
        val item = requireNotNull(voiceItem(project))
        val over = requireNotNull(item.voiceOver)
        assertThat(over.voice).isEqualTo(GeminiVoice.FEMALE)
        assertThat(over.source).isEqualTo(WordsSource.TYPED)
        assertThat(over.language).isEqualTo(SpokenLanguage.HINDI)
        // One request for the item's two sentences (cm-gemini-rate-limit), with the key in its header and never in the address.
        assertThat(server.requests.map { it.url.toString() }.toSet()).containsExactly(GeminiSpeech.ENDPOINT)
        assertThat(server.requests.map { it.headers["x-goog-api-key"] }.toSet()).containsExactly(key)
        assertThat(server.requests).hasSize(1)
        assertThat(server.requests[0].body).contains("दिवाली की पार्टी में आपका स्वागत है। <long pause> कृपया अपनी सीट पर बैठिए।")
        assertThat(server.requests[0].body).contains("\"voice\":\"Kore\"")
        assertThat(server.requests[0].body).contains("\"language\":\"hi-IN\"")
        // The item's own file: AAC in M4A, mono at Gemini's 24 kHz, as long as the item.
        val file = h.app.appFiles.copiedFile(project.id, item.media as MediaRef.Copied)
        val format = audioFormat(file)
        assertThat(format.getString(MediaFormat.KEY_MIME)).isEqualTo("audio/mp4a-latm")
        assertThat(format.getInteger(MediaFormat.KEY_SAMPLE_RATE)).isEqualTo(GeminiSpeech.RATE)
        assertThat(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).isEqualTo(1)
        // Two phrases of 1.2 s, one after another.
        assertThat(item.sourceDurationMs).isAtLeast(2_400)
        val fileMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
        assertThat(fileMs).isAtLeast(item.sourceDurationMs - 34)
        assertThat(fileMs).isAtMost(item.sourceDurationMs + 250)
        val kept = File(checkNotNull(h.context.getExternalFilesDir(null)), "render-tests").apply { mkdirs() }
        file.copyTo(File(kept, "gemini-voice-item.m4a"), overwrite = true)
        // The export carries it: the server's tone while the item plays, and silence after.
        val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.SMALL, "Gemini voice") {} }
        val done = (outcome as ExportOutcome.Done).done
        h.exported(done.uri)
        val pcm = RenderHarness.decodeAudio(h.keep(done.uri, "gemini-voice-export.mp4"))
        val start = item.startMs / 1000.0
        val during = RenderHarness.toneDb(pcm, TONE_HZ, start + 0.3, start + 1.0)
        val after = RenderHarness.toneDb(pcm, TONE_HZ, start + item.durationMs / 1000.0 + 0.5, 7.5)
        RenderHarness.report("gemini-voice export: tone %.1f dBFS while it speaks, %.1f dBFS after".format(Locale.ROOT, during, after))
        assertThat(during).isGreaterThan(-30.0)
        assertThat(after).isLessThan(-60.0)
    }

    @Test
    fun aRefusedKeyNoConnectionAUsedUpLimitAndABusyServerEachSaySoWithTryAgain() {
        turnOnWithKey()
        val project = video()
        // Each answer, the message it shows, its picture, and how many tries it takes. A busy server asking for
        // more than the longest wait ends at once (cm-gemini-rate-limit); a used-up day says when it resets.
        val cases =
            listOf(
                Case(FakeGeminiServer.error(401, "authentication"), R.string.voice_gemini_bad_key, "5-error-bad-key", 1),
                Case(
                    FakeGeminiServer.Answer(fail = UnknownHostException(GeminiSpeech.HOST)),
                    R.string.voice_gemini_offline,
                    "6-error-offline",
                    1,
                ),
                Case(FakeGeminiServer.error(429, "quota_exceeded"), R.string.voice_gemini_quota_today, "7-error-quota", 1),
                Case(FakeGeminiServer.error(402, "payment_required"), R.string.voice_gemini_credit, "7b-error-credit", 1),
                Case(
                    FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "3600")),
                    R.string.voice_gemini_busy,
                    "8-error-busy",
                    1,
                ),
            )
        ActivityScenario.launch(MainActivity::class.java).use {
            serve(cases.first().answer)
            typeIn(GeminiVoice.MALE, "Welcome to the party.")
            for (c in cases) {
                serve(c.answer)
                makeVoice()
                waitFor(hasText(expected(c.text)), 30_000)
                assertThat(shown(VOICE_STATUS_TAG)).isTrue()
                assertThat(server.opens).isEqualTo(c.tries)
                // Scrolled to the panel's end, so the picture shows the message and the button under it in full
                // (with more below, the panel's fade sits over its foot).
                Espresso.closeSoftKeyboard()
                compose.onNodeWithTag(VOICE_MAKE_TAG).performScrollTo()
                compose.onNode(hasScrollAction() and hasAnyDescendant(hasTestTag(VOICE_MAKE_TAG))).performTouchInput { swipeUp() }
                compose.waitUntil(5_000) { !shown(MORE_BELOW_TAG) }
                shot(c.shot)
                // Nothing went in.
                assertThat(voiceItem(project)).isNull()
            }
            // With the panel closed, the failure stays above the editor's bar, with Try again and Close.
            // Its semantics action: the panel's title, with Cancel, is scrolled up out of sight by now.
            compose.onNodeWithText(h.context.getString(R.string.action_cancel)).performSemanticsAction(SemanticsActions.OnClick)
            waitFor(hasTestTag(VOICE_STATUS_BAR_TAG))
            waitFor(hasTestTag(VOICE_TRY_AGAIN_TAG))
            shot("9-error-bar")
            // Fixed (here: the server answers again): Try again puts it in.
            serve(FakeGeminiServer.answer(FakeGeminiServer.l16(FakeGeminiServer.tone(600, hz = TONE_HZ))))
            compose.onNodeWithTag(VOICE_TRY_AGAIN_TAG).performClick()
            compose.waitUntil(60_000) { voiceItem(project) != null }
        }
        assertThat(voiceItem(project)?.voiceOver?.voice).isEqualTo(GeminiVoice.MALE)
    }

    /** The message of [text]; a used-up day's names when it resets, today or tomorrow, at the phone's time. */
    private fun expected(text: Int): String {
        if (text != R.string.voice_gemini_quota_today) return h.context.getString(text)
        val now = System.currentTimeMillis()
        return VoiceTrouble(null, false, VoiceFailure.Reason.GEMINI_QUOTA, GeminiSpeech.dailyResetMs(now)).text(h.context, now)
    }

    /** The status while Google's limit is waited out, whatever the seconds left. */
    private fun waitingText(): SemanticsMatcher {
        val sample = h.context.getString(R.string.voice_gemini_waiting, 12_345)
        val pattern = Regex(Regex.escape(sample).replace("12345", "\\E\\d+\\Q"))
        return SemanticsMatcher("shows the seconds left") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { pattern.matches(it.text) } == true
        }
    }

    @Test
    fun aPerMinuteLimitIsWaitedOutWithTheSecondsLeftAndStopEndsTheWait() {
        turnOnWithKey()
        val project = video()
        // Google asks for 40 s; meanwhile the status counts down, and Stop ends the wait with nothing more sent.
        serve(FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "40")))
        ActivityScenario.launch(MainActivity::class.java).use {
            typeIn(GeminiVoice.MALE, "Welcome to the party. Please take your seats.")
            makeVoice()
            val waiting = waitingText()
            waitFor(waiting, 30_000)
            Espresso.closeSoftKeyboard()
            compose.onNodeWithTag(VOICE_MAKE_TAG).performScrollTo()
            compose.onNode(hasScrollAction() and hasAnyDescendant(hasTestTag(VOICE_MAKE_TAG))).performTouchInput { swipeUp() }
            shot("10-waiting")
            compose.onNodeWithTag(VOICE_STOP_TAG).performClick()
            compose.waitUntil(10_000) { !shown(VOICE_STATUS_TAG) }
            assertThat(server.opens).isEqualTo(1)
            assertThat(voiceItem(project)).isNull()
            // Waited out: the item is made from the answer after the wait.
            val busyOnce = FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "2"))
            var asked = 0
            server = FakeGeminiServer(emptyList()) { body -> if (asked++ == 0) busyOnce else FakeGeminiServer.speech(body) }
            makeVoice()
            waitFor(waiting, 30_000)
            compose.waitUntil(60_000) { voiceItem(project) != null }
            assertThat(server.requests).hasSize(2)
        }
    }

    private class Case(
        val answer: FakeGeminiServer.Answer,
        val text: Int,
        val shot: String,
        val tries: Int,
    )

    @Test
    fun settingsTurnsThemOnOnlyThroughTheNoticeAndShowsTheKeyByItsEnd() {
        serve(FakeGeminiServer.answer(FakeGeminiServer.l16(FakeGeminiServer.tone(300))))
        ActivityScenario.launch(MainActivity::class.java).use {
            val settings = h.context.getString(R.string.action_settings)
            waitFor(hasContentDescription(settings))
            compose.onNodeWithContentDescription(settings).performClick()
            waitFor(hasTestTag(SETTINGS_GEMINI_TAG))
            compose.onNodeWithTag(SETTINGS_GEMINI_TAG).performScrollTo().performClick()
            waitFor(hasTestTag(SETTINGS_GEMINI_NOTICE_TAG))
            shot("1-notice")
            // Not on until Agree.
            assertThat(
                h.app.gemini.state.value
                    ?.on,
            ).isFalse()
            compose.onNodeWithTag(SETTINGS_GEMINI_AGREE_TAG).performClick()
            compose.waitUntil(10_000) {
                h.app.gemini.state.value
                    ?.on == true
            }
            waitFor(hasTestTag(SETTINGS_GEMINI_KEY_FIELD_TAG))
            compose.onNodeWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).performScrollTo().performTextInput(key)
            // The keyboard down, so the picture shows Get a key and Save key under the field.
            Espresso.closeSoftKeyboard()
            compose.onNodeWithTag(SETTINGS_GEMINI_KEY_SAVE_TAG).performScrollTo()
            shot("2-key-entry")
            compose.onNodeWithTag(SETTINGS_GEMINI_KEY_SAVE_TAG).performScrollTo().performClick()
            waitFor(hasTestTag(SETTINGS_GEMINI_KEY_TAG))
            compose.onNodeWithTag(SETTINGS_GEMINI_KEY_TAG).performScrollTo()
            compose.onNodeWithText(h.context.getString(R.string.settings_gemini_key_end, "WXYZ")).assertExists()
            shot("2b-key-saved")
        }
        // Sealed on the phone: the file holds no part of the key.
        val sealed = File(h.context.noBackupFilesDir, "gemini/key")
        assertThat(sealed.isFile).isTrue()
        assertThat(String(sealed.readBytes(), Charsets.ISO_8859_1)).doesNotContain(key.substring(4, 20))
        assertThat(h.app.gemini.key()).isEqualTo(key)
        // Settings asked Google nothing.
        assertThat(server.opens).isEqualTo(0)
    }

    private fun audioFormat(file: File): MediaFormat {
        val e = MediaExtractor()
        try {
            e.setDataSource(file.path)
            return (0 until e.trackCount)
                .map { e.getTrackFormat(it) }
                .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } finally {
            e.release()
        }
    }

    private companion object {
        const val TONE_HZ = 440.0
        const val WORDS = "दिवाली की पार्टी में आपका स्वागत है। कृपया अपनी सीट पर बैठिए।"
    }
}
