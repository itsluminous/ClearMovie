package com.itsluminous.clearmovie.ui.settings

import android.content.Context
import android.text.format.Formatter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.files.StorageReport
import com.itsluminous.clearmovie.data.voice.HindiOnPhone
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.data.voice.PackProgress
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Settings > Storage (cm-hindi-hd-choice): each value apart from its label, Hindi HD's
 * Download asking first, and switching between Hindi HD and standard Hindi by removing one.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsStorageTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int) = context.getString(id)

    private fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes).replace(' ', '\u00A0')

    private val hd = VoicePackFile("speech-hindi-hd.zip", VoicePackFile.SPEECH_HI_HD, 350_000_000, 890_000_000, 1, "a".repeat(64))

    private val downloads = mutableListOf<HindiModel>()

    /** Whether the phone has the room when Download is tapped in the question. */
    private var hasRoom = true
    private val removed = mutableListOf<HindiModel>()
    private val standardFile =
        VoicePackFile("speech-hindi.zip", VoicePackFile.SPEECH_HI, 44_000_000, 82_000_000, 1, "b".repeat(64))
    private val names = mapOf("hd" to setOf(hd.file), "standard" to setOf(standardFile.file))

    private fun offer(
        model: HindiModel,
        files: List<VoicePackFile> = listOf(hd),
        onPhone: HindiOnPhone = HindiOnPhone(),
        standardFiles: List<VoicePackFile> = if (onPhone.standard) emptyList() else listOf(standardFile),
        room: Long = 0,
        download: PackDownloadState = PackDownloadState.Idle,
    ) = HindiHdOffer(
        model,
        files,
        download,
        onPhone,
        room,
        if (model == HindiModel.SMALL) emptyList() else standardFiles,
        hdNames = names.getValue("hd"),
        standardNames = names.getValue("standard"),
    )

    private fun show(offer: HindiHdOffer?) {
        var current by mutableStateOf(offer)
        compose.setContent {
            ClearMovieTheme(dynamicColor = false) {
                SettingsScreen(
                    settings = AppSettings(),
                    dynamicColorSupported = true,
                    languages = emptyList(),
                    selectedLanguageTag = null,
                    versionName = "0.1.0",
                    onBack = {},
                    onThemeModeSelected = {},
                    onDynamicColorChanged = {},
                    onLanguageSelected = {},
                    storage = StorageReport(emptyList(), presetBytes = 12_000_000, cacheBytes = 3_000_000),
                    voicePackBytes = 290_000_000,
                    hindiHd = current,
                    onDownloadHindi = { model ->
                        downloads += model
                        val o = current
                        current =
                            when {
                                o == null -> {
                                    null
                                }

                                !hasRoom && model == HindiModel.SMALL -> {
                                    o.copy(standardRoom = 120_000_000)
                                }

                                !hasRoom -> {
                                    o.copy(room = 120_000_000)
                                }

                                else -> {
                                    o.copy(
                                        download =
                                            PackDownloadState.Running(
                                                "w",
                                                PackProgress(0, 10),
                                                if (model ==
                                                    HindiModel.SMALL
                                                ) {
                                                    names.getValue("standard")
                                                } else {
                                                    names.getValue("hd")
                                                },
                                            ),
                                    )
                                }
                            }
                    },
                    onRemoveHindi = { removed += it },
                )
            }
        }
    }

    @Test
    fun `each value is its own text, apart from its label`() {
        show(offer(HindiModel.LIGHT))
        compose.onNodeWithTag(SETTINGS_STORAGE_PRESETS_TAG).performScrollTo()
        compose.onNodeWithText(string(R.string.settings_storage_presets)).assertIsDisplayed()
        compose.onNodeWithTag(storageValueTag(SETTINGS_STORAGE_PRESETS_TAG), useUnmergedTree = true).assertTextEquals(size(12_000_000))
        compose.onNodeWithText(string(R.string.settings_storage_cache_note)).performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_HINDI_HD_TAG), useUnmergedTree = true)
            .performScrollTo()
            .assertTextEquals(string(R.string.settings_value_not_added))
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_STANDARD_HINDI_TAG), useUnmergedTree = true)
            .performScrollTo()
            .assertTextEquals(string(R.string.settings_value_not_added))
    }

    @Test
    fun `Download asks first, and starts only from the question`() {
        show(offer(HindiModel.FULL))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_DOWNLOAD_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_CONFIRM_TAG).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.pack_privacy)).assertIsDisplayed()
        assertThat(downloads).isEmpty()
        // Not now: nothing starts.
        compose.onNodeWithText(string(R.string.media_access_not_now)).performClick()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_CONFIRM_TAG).assertDoesNotExist()
        assertThat(downloads).isEmpty()
        // Without the room it stays open and says how much to free; with it, it starts and closes.
        compose.onNodeWithTag(SETTINGS_HINDI_HD_DOWNLOAD_TAG).performScrollTo().performClick()
        hasRoom = false
        compose.onNodeWithTag(SETTINGS_HINDI_HD_CONFIRM_DOWNLOAD_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_CONFIRM_TAG).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.pack_error_space, size(120_000_000))).assertIsDisplayed()
        hasRoom = true
        compose.onNodeWithTag(SETTINGS_HINDI_HD_CONFIRM_DOWNLOAD_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_CONFIRM_TAG).assertDoesNotExist()
        assertThat(downloads).containsExactly(HindiModel.FULL, HindiModel.FULL)
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_HINDI_HD_TAG), useUnmergedTree = true)
            .assertTextEquals(string(R.string.settings_value_downloading))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).assertDoesNotExist()
        // The standard Hindi row is not the one downloading: it says another download runs, and offers nothing.
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_STANDARD_HINDI_TAG), useUnmergedTree = true)
            .performScrollTo()
            .assertTextEquals(string(R.string.settings_value_not_added))
        compose.onNodeWithText(string(R.string.settings_hindi_other_download)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_DOWNLOAD_TAG).assertDoesNotExist()
    }

    @Test
    fun `a download of standard Hindi started in the editor shows on its own row, not on Hindi HD's`() {
        show(offer(HindiModel.LIGHT, download = PackDownloadState.Running("e", PackProgress(1, 4), setOf("voices.zip", standardFile.file))))
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_HINDI_HD_TAG), useUnmergedTree = true)
            .performScrollTo()
            .assertTextEquals(string(R.string.settings_value_not_added))
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_STANDARD_HINDI_TAG), useUnmergedTree = true)
            .performScrollTo()
            .assertTextEquals(string(R.string.settings_value_downloading))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_DOWNLOAD_TAG).assertDoesNotExist()
    }

    @Test
    fun `the room the phone must free shows in the question`() {
        show(offer(HindiModel.LIGHT, room = 120_000_000))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_DOWNLOAD_TAG).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.pack_error_space, size(120_000_000))).assertIsDisplayed()
    }

    @Test
    fun `with Hindi HD and standard Hindi both here, either can be removed`() {
        show(offer(HindiModel.FULL, emptyList(), HindiOnPhone(hdBytes = 3_000_000_000, standardBytes = 82_000_000)))
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_HINDI_HD_TAG), useUnmergedTree = true)
            .performScrollTo()
            .assertTextEquals(size(3_000_000_000))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_DOWNLOAD_TAG).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.settings_standard_hindi_unused)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_DOWNLOAD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_REMOVE_TAG).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.settings_standard_hindi_remove_body, size(82_000_000))).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.action_cancel)).performClick()
        assertThat(removed).isEmpty()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_REMOVE_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(SETTINGS_REMOVE_CONFIRM_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.settings_hindi_hd_remove_body, size(3_000_000_000))).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_REMOVE_CONFIRM_TAG).performClick()
        assertThat(removed).containsExactly(HindiModel.SMALL, HindiModel.FULL).inOrder()
    }

    @Test
    fun `with Hindi HD alone, standard Hindi can be downloaded to switch back`() {
        show(offer(HindiModel.LIGHT, emptyList(), HindiOnPhone(hdBytes = 890_000_000)))
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_DOWNLOAD_TAG).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.settings_standard_hindi_download_title)).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_CONFIRM_DOWNLOAD_TAG).performClick()
        assertThat(downloads).containsExactly(HindiModel.SMALL)
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_STANDARD_HINDI_TAG), useUnmergedTree = true)
            .performScrollTo()
            .assertTextEquals(string(R.string.settings_value_downloading))
    }

    @Test
    fun `removing Hindi HD with no standard Hindi says the next Hindi words ask again`() {
        show(offer(HindiModel.LIGHT, emptyList(), HindiOnPhone(hdBytes = 890_000_000)))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.settings_hindi_hd_remove_body_none, size(890_000_000))).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_REMOVE_CONFIRM_TAG).performClick()
        assertThat(removed).containsExactly(HindiModel.LIGHT)
    }

    @Test
    fun `standard Hindi in use shows with Hindi HD to download, and has no Remove`() {
        show(offer(HindiModel.LIGHT, onPhone = HindiOnPhone(standardBytes = 82_000_000)))
        compose.onNodeWithText(string(R.string.settings_standard_hindi_in_use)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_REMOVE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_DOWNLOAD_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `while a removal waits, the Hindi rows say so and offer nothing to tap`() {
        show(
            offer(
                HindiModel.FULL,
                emptyList(),
                HindiOnPhone(hdBytes = 3_000_000_000, standardBytes = 82_000_000),
            ).copy(removing = HindiModel.FULL),
        )
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_REMOVE_TAG).assertDoesNotExist()
        // Only the row being removed says so.
        compose.onAllNodesWithText(string(R.string.settings_hindi_removing)).assertCountEquals(1)
        compose.onNodeWithTag(SETTINGS_HINDI_HD_TAG).performScrollTo()
        compose.onNodeWithText(string(R.string.settings_hindi_removing)).assertIsDisplayed()
    }

    @Test
    fun `a download that stopped shows its error only while that row still has files to fetch`() {
        val failed =
            PackDownloadState.Failed(
                "w",
                com.itsluminous.clearmovie.data.voice.PackDownloadError.NETWORK,
                files = setOf(standardFile.file),
            )
        show(offer(HindiModel.LIGHT, onPhone = HindiOnPhone(standardBytes = 82_000_000), download = failed))
        compose.onNodeWithText(string(R.string.pack_error_network)).assertDoesNotExist()
    }

    @Test
    fun `standard Hindi says when its download brings the voice pack too`() {
        val voices = VoicePackFile("voices.zip", VoicePackFile.VOICES, 90_000_000, 150_000_000, 1, "c".repeat(64))
        show(offer(HindiModel.FULL, standardFiles = listOf(voices, standardFile)))
        compose
            .onNodeWithText(context.getString(R.string.settings_standard_hindi_offer_with_pack, size(134_000_000), size(232_000_000)))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `a phone without the memory for Hindi HD is offered nothing to download, remove or choose`() {
        show(offer(HindiModel.SMALL, emptyList(), HindiOnPhone(standardBytes = 82_000_000)))
        compose.onNodeWithText(string(R.string.settings_hindi_hd_low_memory)).performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithTag(storageValueTag(SETTINGS_HINDI_HD_TAG), useUnmergedTree = true)
            .assertTextEquals(string(R.string.settings_value_unavailable))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_DOWNLOAD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_TAG).assertDoesNotExist()
    }
}
