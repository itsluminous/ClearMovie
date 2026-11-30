package com.itsluminous.clearmovie.voice

import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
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
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.voice.PackVoiceTools
import com.itsluminous.clearmovie.data.voice.VoicePackStore
import com.itsluminous.clearmovie.di.RecordModule
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.PiperVoice
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.VOICE_CHOICE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_LANGUAGE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.rowAddTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.ui.settings.SETTINGS_PIPER_CONFIRM_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_PIPER_DOWNLOAD_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_PIPER_LICENCE_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_PIPER_LICENCE_TEXT_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_PIPER_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Piper's screens (cm-voice-piper), by hand only (`-e pipershots <prefix>`), in the app's language
 * as set: the voice list for Hindi (the pack's voices and Piper's under "Voice pack", the phone's
 * own, from the test engine, under "On this phone"), the pack dialog for a Piper voice with its
 * licence line, and Settings > Storage's Piper row before it is added and the question its
 * Download asks. With the engine zip and `voices-piper-hindi.zip` under `piperpack/` in the app's
 * external files, also the row once they are added. Pictures land in `screens/`.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PiperScreenshots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val args get() = InstrumentationRegistry.getArguments()
    private val external: File get() = checkNotNull(h.context.getExternalFilesDir(null))
    private val voiceRow = TrackId("voice")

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

    @After
    fun tearDown() {
        RecordModule.testPhoneTts = null
        h.cleanUp()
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
        ms: Long = 30_000,
    ) = compose.waitUntil(ms) { present(matcher) }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(900)
        val dir = File(external, "screens").apply { mkdirs() }
        FileOutputStream(
            File(dir, "$name.png"),
        ).use { checkNotNull(automation.takeScreenshot()).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun pick(item: String) {
        compose.onNodeWithTag(item).performScrollTo().performClick()
        compose.waitUntil(10_000) { !present(hasTestTag(item)) }
        compose.waitForIdle()
    }

    private fun openSettings() {
        val settings = h.context.getString(R.string.action_settings)
        waitFor(hasContentDescription(settings))
        compose.onNodeWithContentDescription(settings).performClick()
        waitFor(hasTestTag(SETTINGS_PIPER_TAG))
        compose.onNodeWithTag(SETTINGS_PIPER_TAG).performScrollTo()
    }

    @Test
    fun screens() {
        val prefix = args.getString("pipershots")
        assumeTrue("screenshots run only when asked", prefix != null)
        h.setUp()
        RecordModule.testPhoneTts = FakePhoneTts()
        runBlocking { h.app.voiceChange.set(true) }
        val store = VoicePackStore(h.context.filesDir, manifest, abi) { Long.MAX_VALUE / 4 }
        store.remove()
        val project =
            ProjectFactory
                .blank(ProjectId(RandomIds.next()), RandomIds)
                .addToMain(listOf(h.photo(8_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .rename("Diwali party")
        assertThat(runBlocking { h.app.projectRepository.createDraft(project, inEditor = true) }).isTrue()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(hasTestTag(PREVIEW_TAG))
            Thread.sleep(1_500)
            if (present(hasTestTag(TIMELINE_ROWS_TOGGLE_TAG)) && !present(hasTestTag(rowAddTag(voiceRow.value)))) {
                compose.onNodeWithTag(TIMELINE_ROWS_TOGGLE_TAG).performClick()
            }
            val note = h.context.getString(R.string.editor_brought_back)
            compose.waitUntil(30_000) { compose.onAllNodes(hasText(note)).fetchSemanticsNodes().isEmpty() }
            val plus = hasTestTag(rowAddTag(voiceRow.value)) or hasTestTag(rowEndPlusTag(voiceRow.value))
            waitFor(plus)
            compose.onNode(plus).performSemanticsAction(SemanticsActions.OnClick)
            waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
            waitFor(hasTestTag(VOICE_CHOICE_TAG))
            compose.onNodeWithTag(VOICE_LANGUAGE_TAG).performScrollTo().performClick()
            waitFor(hasTestTag("${VOICE_LANGUAGE_TAG}_hindi"))
            pick("${VOICE_LANGUAGE_TAG}_hindi")
            // 1. The voice list for Hindi: Piper's two voices under the voice pack's header.
            compose.onNodeWithTag(VOICE_CHOICE_TAG).performScrollTo().performClick()
            val female = "${VOICE_CHOICE_TAG}_${PiperVoice.HINDI_FEMALE.id}"
            waitFor(hasTestTag(female))
            compose.onNodeWithTag(female).performScrollTo()
            shot("$prefix-1-voice-list")
            // 2. Choosing one asks for its add-on, with its licence said.
            pick(female)
            waitFor(hasTestTag(VOICE_PACK_DIALOG_TAG))
            compose.onNodeWithText(h.context.getString(R.string.pack_piper_licence)).assertExists()
            shot("$prefix-2-pack-dialog")
            compose.onNodeWithText(h.context.getString(R.string.media_access_not_now)).performClick()
            // 3. The voice chosen: its licence under the field.
            waitFor(hasText(h.context.getString(R.string.voice_piper_licence_note)))
            compose.onNodeWithTag(VOICE_CHOICE_TAG).performScrollTo()
            shot("$prefix-2b-voice-chosen")
        }
        h.cleanUp()
        // 3. Settings > Storage > Piper Hindi voices, not added, and the question Download asks.
        ActivityScenario.launch(MainActivity::class.java).use {
            openSettings()
            shot("$prefix-3-storage")
            // The licence and attribution, from the row's Licence.
            compose.onNodeWithTag(SETTINGS_PIPER_LICENCE_TAG).performScrollTo().performClick()
            waitFor(hasTestTag(SETTINGS_PIPER_LICENCE_TEXT_TAG))
            shot("$prefix-3b-licence")
            compose.onNodeWithText(h.context.getString(R.string.action_close)).performClick()
            compose.waitUntil(10_000) { !present(hasTestTag(SETTINGS_PIPER_LICENCE_TEXT_TAG)) }
            compose.onNodeWithTag(SETTINGS_PIPER_DOWNLOAD_TAG).performScrollTo().performClick()
            waitFor(hasTestTag(SETTINGS_PIPER_CONFIRM_TAG))
            shot("$prefix-4-storage-confirm")
            compose.onNodeWithText(h.context.getString(R.string.media_access_not_now)).performClick()
        }
        // 4. Once added (when the files are here to add).
        val dir = File(external, "piperpack").apply { mkdirs() }
        val wanted =
            manifest.files.filter {
                (it.part == VoicePackFile.ENGINE && it.abi == abi) || it.part == VoicePackFile.VOICES_PIPER_HI
            }
        if (wanted.all { File(dir, it.file).isFile }) {
            val tools =
                PackVoiceTools(store, h.app.appFiles, VoiceRecordings(h.app.appFiles, { error("no microphone") }, exportBusy = { false }))
            assertThat(tools.addPackFiles(wanted.map { f -> { File(dir, f.file).inputStream() } }) {}.added).hasSize(wanted.size)
            ActivityScenario.launch(MainActivity::class.java).use {
                openSettings()
                waitFor(hasText(h.context.getString(R.string.settings_piper_added), substring = true))
                compose.onNodeWithTag(SETTINGS_PIPER_TAG).performScrollTo()
                shot("$prefix-5-storage-added")
            }
            store.remove()
        }
    }
}
