package com.itsluminous.clearmovie.voice

import android.Manifest
import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import com.itsluminous.clearmovie.data.preset.PresetParts
import com.itsluminous.clearmovie.data.preset.PresetSaveResult
import com.itsluminous.clearmovie.data.preset.SlotBindResult
import com.itsluminous.clearmovie.data.record.MicSources
import com.itsluminous.clearmovie.data.voice.VoicePackStore
import com.itsluminous.clearmovie.di.RecordModule
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.record.FakeMic
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.editor.RECORDING_STOP_TAG
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.TYPE_WORDS_OPTION
import com.itsluminous.clearmovie.ui.editor.VOICE_CHOICE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_MAKE_TAG
import com.itsluminous.clearmovie.ui.editor.VOICE_PACK_DIALOG_TAG
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_ROWS_TOGGLE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.rowAddTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowEndPlusTag
import com.itsluminous.clearmovie.ui.home.presetEditTag
import com.itsluminous.clearmovie.ui.preset.PRESET_FILES_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_VOICE_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_HINDI_HD_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_REMOVE_PACK_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_STANDARD_HINDI_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_STORAGE_PRESETS_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_VERSION_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_VOICE_CHANGE_TAG
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Settings' Change voice in the app (cm-voice-toggle). Off: the Record voice sheet has no
 * voice and no typed words, even in a video whose preset has a default voice, and a recording
 * stays as recorded with no voice pack offer; Storage leaves out the voice pack, Hindi HD and
 * standard Hindi unless the pack is on the phone; Edit preset has no Default voice. On: all of
 * them show, as before. `-e voicetoggleshots <prefix>` also saves screenshots into `screens/`.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class VoiceChangeDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val shots: String? get() = InstrumentationRegistry.getArguments().getString("voicetoggleshots")
    private val voiceRow = TrackId("voice")
    private val made = mutableListOf<PresetId>()

    /** A stand-in for the voice pack's files, so the pack counts as on the phone. */
    private val packFile: File get() = File(h.context.filesDir, "voice-pack/v1/voice-change-test.bin")

    @Before
    fun setUp() {
        h.setUp()
        packFile.delete()
        // These checks need a phone without the real voice pack (an emulator); a phone that has it is left alone.
        val pack = packFile.parentFile!!
        org.junit.Assume.assumeTrue("needs a phone without the voice pack", pack.walkTopDown().none { it.isFile })
    }

    @After
    fun tearDown() {
        RecordModule.testMics = null
        packFile.delete()
        h.cleanUp()
        runBlocking {
            made.forEach { h.app.presetStore.delete(it) }
            // Back to on, as the other device tests expect (ExportHarness sets it again too).
            h.app.voiceChange.set(true)
        }
    }

    private fun voiceChange(on: Boolean) = runBlocking { h.app.voiceChange.set(on) }

    /** Whether the voice pack has an engine for this phone's processor, as Settings decides it. */
    private fun packRunsHere(): Boolean {
        val manifest =
            h.context.assets
                .open(VoicePackStore.MANIFEST_ASSET)
                .bufferedReader()
                .use { VoicePackManifest.parse(it.readText()) } ?: return false
        val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        return abis.any { manifest.supports(it) }
    }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeoutMs: Long = 30_000,
    ) = compose.waitUntil(timeoutMs) {
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: ComposeNotIdleException) {
            false
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }
    }

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun shot(name: String) {
        val prefix = shots ?: return
        Thread.sleep(900)
        val dir = File(checkNotNull(h.context.getExternalFilesDir(null)), "screens").apply { mkdirs() }
        val bitmap = checkNotNull(automation.takeScreenshot())
        FileOutputStream(File(dir, "$prefix-$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** A video open in the editor with a photo and an empty voice row, whose preset's default voice is Indian female. */
    private fun video(): Project {
        val project =
            ProjectFactory
                .blank(ProjectId(RandomIds.next()), RandomIds)
                .addToMain(listOf(h.photo(8_000)))
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .copy(defaultVoice = VoiceChoice.INDIAN_FEMALE)
                .rename("Annual day")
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
        // Its semantics action, not a touch: the "+" may sit under the floating preview on a small screen.
        compose.onNode(plus).performSemanticsAction(SemanticsActions.OnClick)
        waitFor(hasTestTag(insertOptionTag(RECORD_OPTION)))
    }

    private fun openSettings() {
        val settings = h.context.getString(R.string.action_settings)
        waitFor(hasContentDescription(settings))
        compose.onNodeWithContentDescription(settings).performClick()
        waitFor(hasTestTag(SETTINGS_STORAGE_PRESETS_TAG))
    }

    private fun recorded(project: Project): AudioClip? =
        runBlocking { h.app.projectRepository.read(project.id) }?.track(voiceRow)?.clips?.singleOrNull() as? AudioClip

    @Test
    fun offTheRecordSheetHasNoVoiceAndARecordingStaysAsRecordedWithoutAskingForThePack() {
        voiceChange(false)
        automation.grantRuntimePermission(h.context.packageName, Manifest.permission.RECORD_AUDIO)
        RecordModule.testMics = MicSources { FakeMic() }
        val project = video()
        ActivityScenario.launch(MainActivity::class.java).use {
            openSheet()
            assertThat(shown(VOICE_CHOICE_TAG)).isFalse()
            assertThat(shown(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
            shot("record-sheet-off")
            compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
            waitFor(hasTestTag(RECORDING_STOP_TAG), 20_000)
            Thread.sleep(1_500)
            compose.onNodeWithTag(RECORDING_STOP_TAG).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(20_000) { recorded(project) != null }
            Thread.sleep(2_000)
            // No voice pack offer, and no words to check: it is the user's own voice.
            assertThat(shown(VOICE_PACK_DIALOG_TAG)).isFalse()
            assertThat(shown(VOICE_MAKE_TAG)).isFalse()
        }
        val clip = requireNotNull(recorded(project))
        assertThat(clip.voiceOver).isNull()
    }

    @Test
    fun onTheRecordSheetOffersThePresetsVoiceAsBefore() {
        voiceChange(true)
        video()
        ActivityScenario.launch(MainActivity::class.java).use {
            openSheet()
            // The row's sheet has no voice to pick (cm-voice-pick-sheet), and offers typed words.
            assertThat(shown(VOICE_CHOICE_TAG)).isFalse()
            compose.onNodeWithTag(insertOptionTag(TYPE_WORDS_OPTION)).performScrollTo()
            shot("record-sheet-on")
            // Record voice asks the language and voice first, starting at the preset's.
            compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
            waitFor(hasTestTag(VOICE_CHOICE_TAG))
            compose.onNodeWithTag(VOICE_CHOICE_TAG).assertTextContains(h.context.getString(R.string.voice_indian_female))
            shot("record-sheet-on-voice-sheet")
        }
    }

    @Test
    fun offWithoutThePackStorageHasNoVoicePackOrHindiRowsAndTurningItOnShowsThem() {
        voiceChange(false)
        ActivityScenario.launch(MainActivity::class.java).use {
            openSettings()
            compose.onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG).performScrollTo().assertIsOff()
            shot("settings-off")
            // The end of the list: all of Storage, then About.
            compose.onNodeWithTag(SETTINGS_VERSION_TAG).performScrollTo()
            assertThat(shown(SETTINGS_REMOVE_PACK_TAG)).isFalse()
            assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
            assertThat(shown(SETTINGS_STANDARD_HINDI_TAG)).isFalse()
            shot("storage-off-no-pack")
            compose.onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG).performScrollTo().performClick()
            compose.onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG).assertIsOn()
            // Hindi HD's row, where the pack runs on this phone's processor (it does on the emulators CI uses).
            if (packRunsHere()) waitFor(hasTestTag(SETTINGS_HINDI_HD_TAG))
            compose.onNodeWithTag(SETTINGS_VERSION_TAG).performScrollTo()
            shot("storage-on-no-pack")
        }
        assertThat(
            runBlocking {
                h.app.voiceChange.on
                    .first()
            },
        ).isTrue()
    }

    @Test
    fun offWithThePackOnThePhoneItsRowStaysSoItCanBeRemoved() {
        voiceChange(false)
        packFile.parentFile!!.mkdirs()
        packFile.writeBytes(ByteArray(1_000_000))
        ActivityScenario.launch(MainActivity::class.java).use {
            openSettings()
            waitFor(hasTestTag(SETTINGS_REMOVE_PACK_TAG))
            compose.onNodeWithTag(SETTINGS_VERSION_TAG).performScrollTo()
            // No Hindi recognizer is on this phone: nothing of Hindi to remove, and nothing to download while off.
            assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
            assertThat(shown(SETTINGS_STANDARD_HINDI_TAG)).isFalse()
            shot("storage-off-with-pack")
        }
    }

    @Test
    fun editPresetHasADefaultVoiceOnlyWhileTheSwitchIsOn() {
        val id =
            runBlocking {
                val id = requireNotNull(h.app.presetStore.create("Annual day", PresetParts(intro = false, frame = true, ending = null)))
                made += id
                val frame = h.insert("fixtures/frame.mp4", "video/mp4")
                assertThat(h.app.presetStore.bindSlot(id, PresetSlot.FRAME, frame)).isInstanceOf(SlotBindResult.Bound::class.java)
                val stored = requireNotNull(h.app.presetStore.definition(id)).preset
                assertThat(
                    h.app.presetStore.save(stored.copy(voice = VoiceChoice.BRITISH_FEMALE)),
                ).isInstanceOf(PresetSaveResult.Saved::class.java)
                id
            }
        for (on in listOf(false, true)) {
            voiceChange(on)
            ActivityScenario.launch(MainActivity::class.java).use {
                waitFor(hasTestTag(presetEditTag(id)))
                compose.onNodeWithTag(presetEditTag(id)).performClick()
                waitFor(hasTestTag(PRESET_FILES_TAG))
                if (on) waitFor(hasTestTag(PRESET_VOICE_TAG))
                compose.onNodeWithTag(PRESET_FILES_TAG).performScrollTo()
                assertThat(shown(PRESET_VOICE_TAG)).isEqualTo(on)
                shot(if (on) "preset-edit-on" else "preset-edit-off")
            }
        }
    }
}
