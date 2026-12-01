package com.itsluminous.clearmovie.voice

import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.domain.voice.HindiModel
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
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.ui.settings.SETTINGS_HINDI_HD_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * The Hindi speech choice and Settings > Storage (cm-hindi-hd-choice), by
 * hand only (`-e hdchoiceshots <prefix>`), without the pack's files. The
 * phone's memory tier is set through the debug build's voice tools seam
 * (`RecordModule.testVoiceTools`): real [PackVoiceTools] over a store made
 * for `-e hdmodel light|full|small` (default full), whatever the emulator's
 * own memory. It uses only what the builds before and after the change both
 * have, and the tags of the new controls written out, so the same steps
 * photograph both. Settings is photographed with nothing added, with the
 * pack and standard Hindi marked added, and with Hindi HD marked added too
 * (markers and sparse files of each part's size, never real models). Theme
 * and network are set on the device beforehand; `-e hdlocale hi` shows the
 * app in Hindi. Pictures land in `screens/`. It removes the voice pack on the
 * phone (`filesDir/voice-pack/v1`) at its start and end, so run it only on a
 * test device or emulator.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class HindiChoiceScreenshots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val args get() = InstrumentationRegistry.getArguments()
    private val external: File get() = checkNotNull(h.context.getExternalFilesDir(null))
    private val voiceRow = TrackId("voice")
    private var store: VoicePackStore? = null

    private fun asset(name: String) =
        requireNotNull(
            h.context.assets.open(name).bufferedReader().use {
                VoicePackManifest.parse(it.readText())
            },
        )

    @After
    fun tearDown() {
        RecordModule.testVoiceTools = null
        // Skipped (not asked for): nothing was set up, so nothing on the device is cleaned away.
        if (args.getString("hdchoiceshots") == null) return
        store?.remove()
        if (args.getString("hdlocale") != null) shell("cmd locale set-app-locales ${h.context.packageName} --locales \"\"")
        h.cleanUp()
    }

    private fun shell(command: String) {
        automation.executeShellCommand(command).close()
        Thread.sleep(500)
    }

    private fun shot(name: String) {
        Thread.sleep(900)
        compose.waitForIdle()
        val dir = File(external, "screens").apply { mkdirs() }
        FileOutputStream(
            File(dir, "$name.png"),
        ).use { checkNotNull(automation.takeScreenshot()).compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i(ExportHarness.TAG, "hindi-choice shot $name")
    }

    private fun present(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(
        matcher: SemanticsMatcher,
        ms: Long = 15_000,
    ) = compose.waitUntil(ms) { present(matcher) }

    private fun project() {
        val id = ProjectId(RandomIds.next())
        val ref =
            MediaRef.Copied(
                VoiceRecordingFiles.nameFor(
                    RandomIds
                        .next()
                        .filter { it.isLetterOrDigit() }
                        .lowercase()
                        .take(16)
                        .padEnd(8, 'a'),
                ),
            )
        val file = h.app.appFiles.copiedFile(id, ref)
        file.parentFile?.mkdirs()
        InstrumentationRegistry.getInstrumentation().context.assets.open("fixtures/speech.m4a").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val ms =
            MediaMetadataRetriever().use {
                it.setDataSource(file.path)
                it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            }
        val clip = requireNotNull(recordingClip(ClipId("rec"), ref, startMs = 1_000, recordedMs = ms, videoEndMs = 20_000))
        val project =
            ProjectFactory
                .blank(id)
                .addToMain(listOf(h.photo(20_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .addRecording(clip, voiceRow)
                .rename("Shaadi")
        assertThat(runBlocking { h.app.projectRepository.createDraft(project, inEditor = true) }).isTrue()
    }

    /** Marks [parts] added as the store reads them: a marker with the listed SHA-256, and a sparse file of the part's unpacked size. */
    private fun markAdded(
        s: VoicePackStore,
        vararg parts: String,
    ) {
        for (f in s.manifest.files.filter { it.part in parts && s.fits(it) }) {
            val folder = if (f.part == VoicePackFile.ENGINE) "lib/${s.abi}" else VoicePackFile.foldersOf(f.part).first()
            val dummy = File(s.root, "$folder/screenshot-only.bin").apply { parentFile?.mkdirs() }
            RandomAccessFile(dummy, "rw").use { it.setLength(f.unpackedBytes) }
            File(s.root, ".added-${f.file}").writeText(f.sha256)
        }
    }

    private fun openSettings() {
        val settings = h.context.getString(R.string.action_settings)
        compose.waitUntil(30_000) { present(hasContentDescription(settings)) }
        compose.onNodeWithContentDescription(settings).performClick()
        waitFor(hasTestTag(SETTINGS_HINDI_HD_TAG))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_TAG).performScrollTo()
    }

    /** Back to the Hindi HD row, after [scrollToEnd]. */
    private fun openSettingsRowAgain() {
        compose.onNodeWithTag(SETTINGS_HINDI_HD_TAG).performScrollTo()
    }

    /** Scrolls Settings to the row after Storage (About's version), so the rows under Hindi HD show. */
    private fun scrollToEnd() {
        compose.onNodeWithTag(com.itsluminous.clearmovie.ui.settings.SETTINGS_VERSION_TAG).performScrollTo()
    }

    @Test
    fun screens() {
        val prefix = args.getString("hdchoiceshots")
        assumeTrue("screenshots run only when asked", prefix != null)
        h.setUp()
        args.getString("hdlocale")?.let { shell("cmd locale set-app-locales ${h.context.packageName} --locales $it") }
        val manifest = asset(VoicePackStore.MANIFEST_ASSET) + asset(VoicePackStore.HINDI_HD_MANIFEST_ASSET)
        val abi = (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).first { manifest.supports(it) }
        val model =
            when (args.getString("hdmodel")) {
                "light" -> HindiModel.LIGHT
                "small" -> HindiModel.SMALL
                else -> HindiModel.FULL
            }
        androidx.work.WorkManager
            .getInstance(h.context)
            .cancelUniqueWork(com.itsluminous.clearmovie.work.VoicePackDownloadWorker.UNIQUE_NAME)
            .result
            .get()
        val s = VoicePackStore(h.context.filesDir, manifest, abi, model) { 64L * 1000 * 1000 * 1000 }.also { store = it }
        s.remove()
        RecordModule.testVoiceTools =
            PackVoiceTools(s, h.app.appFiles, VoiceRecordings(h.app.appFiles, { error("no microphone") }, exportBusy = { false }))
        project()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(hasTestTag(PREVIEW_TAG), 30_000)
            Thread.sleep(1_500)
            if (present(hasTestTag(TIMELINE_ROWS_TOGGLE_TAG))) compose.onNodeWithTag(TIMELINE_ROWS_TOGGLE_TAG).performClick()
            val note = h.context.getString(R.string.editor_brought_back)
            compose.waitUntil(30_000) { !present(hasText(note)) }
            waitFor(hasTestTag(rowEndPlusTag(voiceRow.value)))
            compose.onNodeWithTag(rowEndPlusTag(voiceRow.value)).performClick()
            // Record voice opens the voice sheet, language then voice (cm-voice-pick-sheet).
            waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
            compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
            waitFor(hasTestTag(VOICE_CHOICE_TAG))
            // A voice first (the dialog for English words: Not now), then spoken in Hindi and the voice again:
            // the pack dialog asks for Hindi speech recognition too.
            compose.onNodeWithTag(VOICE_CHOICE_TAG).performClick()
            waitFor(hasTestTag("${VOICE_CHOICE_TAG}_indian_male"))
            compose.onNodeWithTag("${VOICE_CHOICE_TAG}_indian_male").performClick()
            waitFor(hasTestTag(VOICE_PACK_DIALOG_TAG))
            compose.onNodeWithText(h.context.getString(R.string.media_access_not_now)).performClick()
            compose.onNodeWithTag(VOICE_LANGUAGE_TAG).performClick()
            waitFor(hasTestTag("${VOICE_LANGUAGE_TAG}_hindi"))
            compose.onNodeWithTag("${VOICE_LANGUAGE_TAG}_hindi").performClick()
            compose.onNodeWithTag(VOICE_CHOICE_TAG).performClick()
            waitFor(hasTestTag("${VOICE_CHOICE_TAG}_indian_male"))
            compose.onNodeWithTag("${VOICE_CHOICE_TAG}_indian_male").performClick()
            waitFor(hasTestTag(VOICE_PACK_DIALOG_TAG))
            shot("$prefix-1-pack-hindi")
            // The build with the choice: Standard Hindi picked instead.
            if (present(hasTestTag(STANDARD_OPTION_TAG))) {
                compose.onNodeWithTag(STANDARD_OPTION_TAG).performScrollTo().performClick()
                shot("$prefix-2-pack-standard")
            }
            compose.onNodeWithText(h.context.getString(R.string.media_access_not_now)).performClick()
        }
        h.cleanUp()
        // Settings > Storage: nothing added yet.
        ActivityScenario.launch(MainActivity::class.java).use {
            openSettings()
            shot("$prefix-3-settings-none")
            scrollToEnd()
            shot("$prefix-3b-settings-none-end")
            openSettingsRowAgain()
            // The build with the confirmation: Download asks first, with the mobile data notice.
            if (present(hasTestTag(DOWNLOAD_TAG))) {
                compose.onNodeWithTag(DOWNLOAD_TAG).performScrollTo().performClick()
                if (present(hasTestTag(CONFIRM_TAG))) {
                    shot("$prefix-4-settings-confirm")
                    compose.onNodeWithText(h.context.getString(R.string.media_access_not_now)).performClick()
                } else {
                    // The build before: Download starts at once. Stopped, so nothing is fetched.
                    shot("$prefix-4-settings-started")
                    androidx.work.WorkManager
                        .getInstance(h.context)
                        .cancelUniqueWork(com.itsluminous.clearmovie.work.VoicePackDownloadWorker.UNIQUE_NAME)
                        .result
                        .get()
                }
            }
        }
        // The voice pack and standard Hindi added.
        markAdded(s, VoicePackFile.VOICES, VoicePackFile.ENGINE, VoicePackFile.SPEECH_EN, VoicePackFile.SPEECH_HI)
        ActivityScenario.launch(MainActivity::class.java).use {
            openSettings()
            shot("$prefix-5-settings-standard")
            scrollToEnd()
            shot("$prefix-5b-settings-standard-end")
        }
        // Hindi HD added too: both can be removed one at a time.
        if (model != HindiModel.SMALL) {
            markAdded(s, *VoicePackFile.HINDI_HD_PARTS.toTypedArray())
            ActivityScenario.launch(MainActivity::class.java).use {
                openSettings()
                shot("$prefix-6-settings-hd")
                scrollToEnd()
                shot("$prefix-6b-settings-hd-end")
                if (present(hasTestTag(REMOVE_HD_TAG))) {
                    compose.onNodeWithTag(REMOVE_HD_TAG).performScrollTo().performClick()
                    waitFor(hasText(h.context.getString(R.string.settings_hindi_hd_remove_title)))
                    Thread.sleep(600)
                    shot("$prefix-7-settings-remove-hd")
                    compose.onNodeWithText(h.context.getString(R.string.action_cancel)).performClick()
                }
            }
            // Hindi HD alone: standard Hindi can be downloaded to switch back to it.
            s.manifest.files
                .filter { it.part == VoicePackFile.SPEECH_HI }
                .forEach { File(s.root, ".added-${it.file}").delete() }
            ActivityScenario.launch(MainActivity::class.java).use {
                openSettings()
                scrollToEnd()
                shot("$prefix-8-settings-hd-only")
                if (present(hasTestTag(STANDARD_DOWNLOAD_TAG))) {
                    compose.onNodeWithTag(STANDARD_DOWNLOAD_TAG).performScrollTo().performClick()
                    shot("$prefix-9-settings-standard-confirm")
                    compose.onNodeWithText(h.context.getString(R.string.media_access_not_now)).performClick()
                }
            }
        }
    }

    private companion object {
        /** The new controls' tags, written out: the build before the change has no such constants. */
        const val STANDARD_OPTION_TAG = "voice_pack_hindi_small"
        const val DOWNLOAD_TAG = "settings_hindi_hd_download"
        const val CONFIRM_TAG = "settings_hindi_hd_confirm"
        const val REMOVE_HD_TAG = "settings_hindi_hd_remove"
        const val STANDARD_DOWNLOAD_TAG = "settings_standard_hindi_download"
    }
}
