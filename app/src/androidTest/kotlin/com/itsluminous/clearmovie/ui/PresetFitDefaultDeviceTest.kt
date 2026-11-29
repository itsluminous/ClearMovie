package com.itsluminous.clearmovie.ui

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.components.fitOptionTag
import com.itsluminous.clearmovie.ui.editor.EMPTY_ADD_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.fitPanelTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import com.itsluminous.clearmovie.ui.home.NEW_PRESET_TAG
import com.itsluminous.clearmovie.ui.preset.EndingChoice
import com.itsluminous.clearmovie.ui.preset.PRESET_CAPTION_CHANGE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CREATE_NAME_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CREATE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_FIT_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_SAVE_TAG
import com.itsluminous.clearmovie.ui.preset.endingChoiceTag
import com.itsluminous.clearmovie.ui.preset.presetPartTag
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A preset's default fit on a device (cm-fit-type): New preset offers Fill,
 * Fit with a blurred background, or Fit with black bars, and Create keeps the
 * one chosen; Edit preset shows it and Save keeps a new one; photos and
 * videos then added to a video made from the preset, through the editor's
 * own Add photos (the Photo Picker stubbed with Espresso-Intents, as
 * FlowDeviceTest does), start with it; and Fill or fit, second on an item's
 * bar, changes it for that item only.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PresetFitDefaultDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private var before: Set<PresetId> = emptySet()

    private fun s(id: Int) = h.context.getString(id)

    @Before
    fun setUp() {
        h.setUp()
        // Home first: no video left open in the editor by an earlier run.
        runBlocking {
            h.app.projectRepository.close()
            h.app.projectRepository
                .projectList()
                .forEach { h.app.projectRepository.delete(it.id) }
        }
        before = presetIds()
        Intents.init()
    }

    @After
    fun tearDown() {
        Intents.release()
        h.cleanUp()
        runBlocking { (presetIds() - before).forEach { h.app.presetStore.delete(it) } }
    }

    private fun presetIds(): Set<PresetId> =
        runBlocking {
            h.app.presetStore
                .definitions()
                .map { it.preset.id }
                .toSet()
        }

    private fun stored(id: PresetId): Fit = runBlocking { requireNotNull(h.app.presetStore.definition(id)).preset.defaultFit }

    private fun stored(project: Project): Project? = runBlocking { h.app.projectRepository.read(project.id) }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeoutMs: Long = TIMEOUT_MS,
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

    /** The picker answers with [uris], as the system Photo Picker does (one ClipData item each). */
    private fun pickerAnswers(uris: List<Uri>) {
        val data =
            Intent().apply {
                clipData = ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        intending(not(isInternal())).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    /** Home > New preset: a preset with no intro, frame or ending, named [name], with [fit] chosen; Create opens Edit preset. */
    private fun newPreset(
        name: String,
        fit: Fit,
    ): PresetId {
        waitFor(hasTestTag(HOME_LIST_TAG))
        compose.waitUntil(TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(hasTestTag(NEW_PRESET_TAG)) }.isSuccess
        }
        compose.onNodeWithTag(NEW_PRESET_TAG).performClick()
        waitFor(hasTestTag(PRESET_CREATE_NAME_TAG))
        compose.onNodeWithTag(PRESET_CREATE_NAME_TAG).performTextInput(name)
        compose.onNodeWithTag(presetPartTag("intro")).performScrollTo().performClick()
        compose.onNodeWithTag(presetPartTag("frame")).performScrollTo().performClick()
        compose.onNodeWithTag(endingChoiceTag(EndingChoice.NONE)).performScrollTo().performClick()
        // The card starts at Fill, as every preset did before it.
        compose.onNodeWithTag(PRESET_FIT_TAG).performScrollTo()
        compose.onNodeWithTag(fitOptionTag(Fit.FILL_CROP)).performScrollTo().assertIsSelected()
        compose.onNodeWithTag(fitOptionTag(fit)).performScrollTo().performClick()
        compose.onNodeWithTag(fitOptionTag(fit)).assertIsSelected()
        compose.onNodeWithTag(fitOptionTag(Fit.FILL_CROP)).assertIsNotSelected()
        compose.onNodeWithTag(PRESET_CREATE_TAG).performScrollTo().performClick()
        waitFor(hasTestTag(PRESET_CAPTION_CHANGE_TAG))
        return (presetIds() - before).single()
    }

    @Test
    fun aPresetsDefaultFitIsChosenOnItsScreensAndNewPhotosAndVideosTakeIt() {
        val id =
            ActivityScenario.launch(MainActivity::class.java).use {
                val id = newPreset("Fit test", Fit.FIT_BLUR)
                assertThat(stored(id)).isEqualTo(Fit.FIT_BLUR)
                // Edit preset (Create opened it): the card shows the preset's fit, and Save keeps a new one.
                compose.onNodeWithTag(PRESET_FIT_TAG).performScrollTo()
                compose.onNodeWithTag(fitOptionTag(Fit.FIT_BLUR)).performScrollTo().assertIsSelected()
                compose.onNodeWithTag(fitOptionTag(Fit.FIT_BARS)).performScrollTo().performClick()
                compose.onNodeWithTag(fitOptionTag(Fit.FIT_BARS)).assertIsSelected()
                // Only a draft until Save.
                assertThat(stored(id)).isEqualTo(Fit.FIT_BLUR)
                compose.onNodeWithTag(PRESET_SAVE_TAG).performScrollTo().performClick()
                waitFor(hasTestTag(HOME_LIST_TAG))
                assertThat(stored(id)).isEqualTo(Fit.FIT_BARS)
                id
            }
        // A video made from it, as Home makes one, open in the editor and empty.
        val project =
            runBlocking {
                val preset = requireNotNull(h.app.presetStore.definition(id)).preset
                val made =
                    ProjectFactory
                        .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(id))
                        .rename("Fit test")
                assertThat(made.defaultFit).isEqualTo(Fit.FIT_BARS)
                assertThat(h.app.projectRepository.createDraft(made, inEditor = true)).isTrue()
                made
            }
        pickerAnswers(listOf(h.insert("fixtures/photo_quadrants.png", "image/png"), h.insert("fixtures/clip_light.mp4", "video/mp4")))
        ActivityScenario.launch(MainActivity::class.java).use {
            // An empty video offers its one Add button (the bar's Add photos does the same).
            waitFor(hasTestTag(EMPTY_ADD_TAG))
            compose.onNodeWithTag(EMPTY_ADD_TAG).performClick()
            compose.waitUntil(TIMEOUT_MS) { stored(project)?.mainClips?.size == 2 }
            val added = requireNotNull(stored(project)).mainClips.filterIsInstance<MediaClip>()
            Log.i(TAG, "added ${added.map { "${it::class.simpleName}=${it.fit}" }}")
            assertThat(added.map { it::class }).containsExactly(PhotoClip::class, VideoClip::class)
            assertThat(added.map { it.fit }).containsExactly(Fit.FIT_BARS, Fit.FIT_BARS)

            // The photo's own fit: Fill or fit, second on its bar, shows the preset's and changes only this item.
            val photo = hasContentDescription(s(R.string.editor_item_photo) + ",", substring = true)
            waitFor(photo)
            compose.onAllNodes(photo).onFirst().performClick()
            waitFor(hasTestTag(barActionTag(EditAction.FIT)))
            compose.onNodeWithTag(barActionTag(EditAction.FIT)).performClick()
            waitFor(hasTestTag(fitPanelTag(Fit.FIT_BARS)))
            compose.onNodeWithTag(fitPanelTag(Fit.FIT_BARS)).assertIsSelected()
            compose.onNodeWithTag(fitPanelTag(Fit.FIT_BLUR)).performClick()
            compose.onNodeWithTag(fitPanelTag(Fit.FIT_BLUR)).assertIsSelected()
            compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
            compose.waitUntil(TIMEOUT_MS) {
                stored(project)
                    ?.mainClips
                    ?.filterIsInstance<PhotoClip>()
                    ?.singleOrNull()
                    ?.fit == Fit.FIT_BLUR
            }
            assertThat(
                requireNotNull(stored(project))
                    .mainClips
                    .filterIsInstance<VideoClip>()
                    .single()
                    .fit,
            ).isEqualTo(Fit.FIT_BARS)
            // The preset keeps its own default.
            assertThat(stored(id)).isEqualTo(Fit.FIT_BARS)
        }
    }

    private companion object {
        const val TAG = "PresetFitDefault"
        const val TIMEOUT_MS = 30_000L
    }
}
