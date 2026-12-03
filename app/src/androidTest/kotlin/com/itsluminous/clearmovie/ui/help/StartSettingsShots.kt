package com.itsluminous.clearmovie.ui.help

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.ClearMovieApplication
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.editor.EDITOR_TIMELINE_TAG
import com.itsluminous.clearmovie.ui.home.BLANK_TAG
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import com.itsluminous.clearmovie.ui.home.NEW_PRESET_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_CRASH_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_LIST_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_REMOVE_PACK_TAG
import com.itsluminous.clearmovie.ui.settings.SETTINGS_VERSION_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The help's pictures for Getting started and Settings that UxTour does not
 * take: Home as a new install opens it, with no presets and no videos yet
 * (help/sections/first-open.json), Home with a preset ready
 * (help/sections/home-screen.json, app-language.json), and Settings scrolled
 * to Storage and About (help/sections/storage.json, about.json).
 *
 * Runs only when asked, as UxTour does: `-e uxtour <config>`, the folder the
 * pictures go to (`files/ux/<config>/`). Run `scripts/help-shots.sh` with
 * `UX_TESTS="help.StartSettingsShots#tour UxTour#tour UxTour#stateless help.StartSettingsShots#settings"`:
 * [tour] first, right after `scripts/ux-screens.sh` has cleared the app's data,
 * so the app is as a new install leaves it, and [settings] last, when UxTour
 * has left a preset and a video, so Storage lists its preset's files. It adds
 * and deletes no video, preset or media (it only sets Colours from wallpaper
 * as `-e uxdyn` asks): when the app already has a preset or a video, the new
 * install picture is not taken and the manifest says why.
 */
@RunWith(AndroidJUnit4::class)
class StartSettingsShots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app = ApplicationProvider.getApplicationContext<ClearMovieApplication>()
    private val args = InstrumentationRegistry.getArguments()
    private val config: String? = args.getString("uxtour")
    private val dynamic = args.getString("uxdyn") == "true"
    private val only: Set<String>? = args.getString("uxonly")?.split(',')?.toSet()
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val manifest = mutableListOf<String>()
    private lateinit var out: File

    private fun prepare(): Boolean {
        if (config == null) return false
        out = File(checkNotNull(context.getExternalFilesDir(null)), "ux/$config").apply { mkdirs() }
        // The pictures use the app's own colours unless asked (-e uxdyn true), as UxTour's do.
        runBlocking { app.settingsRepository.setDynamicColor(dynamic) }
        return true
    }

    @After
    fun tearDown() {
        if (config == null || manifest.isEmpty()) return
        File(out, "manifest.txt").appendText(manifest.joinToString("\n", postfix = "\n"))
    }

    /** As UxTour's shot(): a half-size picture, with what the screen showed as text beside it. */
    private fun shot(
        name: String,
        what: String,
    ) {
        compose.waitForIdle()
        Thread.sleep(SETTLE_MS)
        // The screenshot can come back empty while the window settles: try again a little later.
        var taken: Bitmap? = null
        repeat(SHOT_TRIES) {
            if (taken != null) return@repeat
            taken = automation.takeScreenshot() ?: run {
                Thread.sleep(SETTLE_MS)
                null
            }
        }
        val full: Bitmap = checkNotNull(taken) { "no screenshot" }
        val bitmap = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        runCatching { ScreenNodes.write(automation, File(out, "$name.nodes.json"), full.width, full.height, 0.5f) }
            .onFailure { Log.w(TAG, "no screen nodes for $name", it) }
        manifest += "$name.png\t$what"
    }

    private fun state(
        name: String,
        what: String,
        reach: () -> Unit,
    ) {
        if (only != null && only.none { name.startsWith(it) }) return
        runCatching {
            reach()
            shot(name, what)
        }.onFailure {
            Log.w(TAG, "state $name failed", it)
            manifest += "$name.png\tFAILED: ${it.javaClass.simpleName}: ${it.message?.lineSequence()?.firstOrNull()}"
        }
    }

    @Test
    fun tour() {
        assumeTrue("the help's pictures are taken only when asked", prepare())
        val fresh =
            runBlocking {
                app.presetStore.definitions().isEmpty() && app.projectRepository.projectList().isEmpty()
            }
        ActivityScenario.launch(MainActivity::class.java).use {
            state("start-home-new", "Home on a new install: no presets, no videos") {
                check(fresh) { "the app already has a preset or a video: run it right after its data is cleared" }
                compose.waitUntil(TIMEOUT_MS) {
                    // The cards show only once the presets are read: until then a moving bar.
                    exists(hasTestTag(HOME_LIST_TAG)) && exists(hasText(context.getString(R.string.home_empty_title))) &&
                        exists(hasTestTag(NEW_PRESET_TAG)) && exists(hasTestTag(BLANK_TAG))
                }
            }
        }
    }

    @Test
    fun settings() {
        assumeTrue("the help's pictures are taken only when asked", prepare())
        val settingsButton = hasContentDescription(context.getString(R.string.action_settings))
        val names = listOf("start-home", "start-settings-about").filter { name -> only == null || only.any { name.startsWith(it) } }
        if (names.isEmpty()) return
        // On a busy host a launch can lose its window focus for a while: start again from a new launch, a few times.
        val taken = mutableSetOf<String>()
        var failure: Throwable? = null
        for (attempt in 1..SETTINGS_TRIES) {
            val reached =
                runCatching {
                    ActivityScenario.launch(MainActivity::class.java).use {
                        goHome(settingsButton)
                        if ("start-home" in names && "start-home" !in taken) {
                            shot("start-home", "Home with a preset ready and a video, at the top")
                            taken += "start-home"
                        }
                        if ("start-settings-about" in names) {
                            openSettingsAtAbout(settingsButton)
                            shot("start-settings-about", "Settings scrolled to Storage and About")
                            taken += "start-settings-about"
                        }
                    }
                }
            failure = reached.exceptionOrNull() ?: return
            Log.w(TAG, "try $attempt of the Home and Settings pictures failed", failure)
        }
        val why = "${failure?.javaClass?.simpleName}: ${failure?.message?.lineSequence()?.firstOrNull()}"
        (names - taken).forEach { manifest += "$it.png\tFAILED: $why" }
    }

    /** From a launch to Home, its cards shown. */
    private fun goHome(settingsButton: SemanticsMatcher) {
        // The editor may reopen at launch (the last video was open), even after Home showed: go back to Home.
        repeat(LAUNCH_TRIES) {
            compose.waitUntil(LONG_TIMEOUT_MS) { exists(settingsButton) || exists(hasTestTag(EDITOR_TIMELINE_TAG)) }
            if (exists(hasTestTag(EDITOR_TIMELINE_TAG))) {
                Espresso.pressBackUnconditionally()
                compose.waitForIdle()
            }
        }
        compose.waitUntil(LONG_TIMEOUT_MS) {
            exists(settingsButton) && exists(hasTestTag(HOME_LIST_TAG)) && exists(hasTestTag(BLANK_TAG)) &&
                exists(hasText(context.getString(R.string.preset_event_frame_name))) &&
                exists(hasText(context.getString(R.string.home_preset_ready)))
        }
    }

    /** From Home to Settings scrolled to its end: Storage and About. */
    private fun openSettingsAtAbout(settingsButton: SemanticsMatcher) {
        compose.onNode(settingsButton).performClick()
        compose.waitUntil(TIMEOUT_MS) { exists(hasTestTag(SETTINGS_LIST_TAG)) }
        // Storage waits for its sizes: the version row, at the very end, comes after them.
        compose.waitUntil(TIMEOUT_MS) { exists(hasText(context.getString(R.string.settings_storage_presets))) }
        compose.onNodeWithTag(SETTINGS_VERSION_TAG).performScrollTo()
        // The pictures' crops expect About with the version first and Storage without the voice pack's rows.
        check(!exists(hasTestTag(SETTINGS_CRASH_TAG))) { "a crash is kept: About shows its row above the version" }
        check(!exists(hasTestTag(SETTINGS_REMOVE_PACK_TAG))) { "the voice pack is on the phone: Storage has more rows" }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val TAG = "StartSettingsShots"
        const val TIMEOUT_MS = 8_000L
        const val LONG_TIMEOUT_MS = 20_000L
        const val LAUNCH_TRIES = 2
        const val SHOT_TRIES = 5
        const val SETTINGS_TRIES = 3
        const val SETTLE_MS = 700L
    }
}
