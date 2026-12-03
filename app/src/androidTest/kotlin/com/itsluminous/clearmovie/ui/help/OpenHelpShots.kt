package com.itsluminous.clearmovie.ui.help

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itsluminous.clearmovie.ClearMovieApplication
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.ui.ScreenNodes
import com.itsluminous.clearmovie.ui.editor.EDITOR_MENU_HELP_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_MORE_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.SHAPE_FIRST_CONTINUE_TAG
import com.itsluminous.clearmovie.ui.editor.SHAPE_FIRST_TAG
import com.itsluminous.clearmovie.ui.home.BLANK_TAG
import com.itsluminous.clearmovie.ui.home.HOME_HELP_TAG
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The help's pictures for "Open this help from the app" (help/sections/open-help.json, cm-tut-in-app-help):
 * Home with its "?", the help when the phone has no internet, the help open, and the editor's More options
 * with Help. The help's pages come from GitHub Pages, so the emulator must be online; the no-internet picture
 * is taken first, with airplane mode on, before any page is kept in the web view's cache.
 *
 * Runs only when asked, as UxTour does: `-e uxtour <config>` names the folder (`files/ux/<config>/` in the
 * app's external files) that `scripts/ux-screens.sh` pulls, and `-e uxonly` limits the pictures by the start
 * of their names (each starts with `oh-`). Beside each picture it saves what the screen showed as text
 * ([ScreenNodes]) for `scripts/help-annotate.py`. Test fixtures only; when it ends it turns airplane mode
 * off and removes the media and the videos it made (every video, as the device tests do: an emulator only).
 *
 * [outside] is not a help picture: it records, for the review, that a link out of the help opens in the
 * phone's browser (a link put on the page and tapped, as the reader would).
 */
@RunWith(AndroidJUnit4::class)
class OpenHelpShots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app = ApplicationProvider.getApplicationContext<ClearMovieApplication>()
    private val args = InstrumentationRegistry.getArguments()
    private val config: String? = args.getString("uxtour")
    private val only: Set<String>? = args.getString("uxonly")?.split(',')?.toSet()
    private val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val inserted = mutableListOf<Uri>()
    private val manifest = mutableListOf<String>()
    private lateinit var out: File

    @After
    fun tearDown() {
        if (config == null) return
        airplane(false)
        File(out, "manifest.txt").appendText(manifest.joinToString("\n", postfix = "\n"))
        runCatching { Intents.release() }
        runBlocking {
            runCatching {
                app.projectRepository.close()
                app.projectRepository.projectList().forEach { app.projectRepository.delete(it.id) }
            }
        }
        inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    private fun prepare(): Boolean {
        if (config == null) return false
        out = File(checkNotNull(context.getExternalFilesDir(null)), "ux/$config").apply { mkdirs() }
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        runBlocking {
            app.settingsRepository.setMediaAccessAsked()
            app.settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            app.settingsRepository.setDynamicColor(false)
            app.projectRepository.close()
            app.projectRepository.projectList().forEach { app.projectRepository.delete(it.id) }
        }
        return true
    }

    // ---- pictures ------------------------------------------------------------------------------

    private fun shot(
        name: String,
        what: String,
    ) {
        compose.waitForIdle()
        Thread.sleep(SETTLE_MS)
        val full: Bitmap = automation.takeScreenshot()
        val bitmap = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) runCatching { automation.clearCache() }
        runCatching { ScreenNodes.write(automation, File(out, "$name.nodes.json"), full.width, full.height, 0.5f) }
            .onFailure { Log.w(TAG, "no screen nodes for $name", it) }
        manifest += "$name.png\t$what"
    }

    /** One state: [reach] gets there, then a picture unless `-e uxonly` leaves it out. A failure is noted and the run goes on. */
    private fun state(
        name: String,
        what: String,
        reach: () -> Unit,
    ) {
        val pictured = only == null || only.any { name.startsWith(it) }
        runCatching {
            reach()
            if (pictured) shot(name, what)
        }.onFailure {
            Log.w(TAG, "state $name failed", it)
            manifest += "$name.png\tFAILED: ${it.javaClass.simpleName}: ${it.message?.lineSequence()?.firstOrNull()}"
        }
    }

    // ---- the phone -----------------------------------------------------------------------------

    private fun shell(command: String) {
        automation.executeShellCommand(command).close()
    }

    /** Airplane mode on or off; off waits until the phone is online again. */
    private fun airplane(on: Boolean) {
        shell("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}")
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val deadline = System.currentTimeMillis() + NETWORK_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val online =
                connectivity
                    .getNetworkCapabilities(connectivity.activeNetwork)
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            if (online != on) return
            Thread.sleep(500)
        }
        Log.w(TAG, "airplane mode $on: the network did not follow")
    }

    private fun insert(
        asset: String,
        mime: String,
    ): Uri {
        val collection =
            if (mime.startsWith("video/")) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "ux-${System.nanoTime()}-${asset.substringAfterLast('/')}")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (mime.startsWith("video/")) "Movies/ClearMovieUx" else "Pictures/ClearMovieUx",
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri = requireNotNull(context.contentResolver.insert(collection, values))
        inserted += uri
        context.contentResolver.openOutputStream(uri)!!.use { sink -> testAssets.open(asset).use { it.copyTo(sink) } }
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    /** The photo picker answers with [uris] (the test fixtures), as if the reader had chosen them. */
    private fun pickerAnswers(uris: List<Uri>) {
        val data =
            Intent().apply {
                clipData = ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        intending(not(isInternal())).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    // ---- navigation helpers --------------------------------------------------------------------

    private fun exists(matcher: SemanticsMatcher) =
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeout: Long = TIMEOUT_MS,
    ) = compose.waitUntil(timeout) { exists(matcher) }

    private fun tap(tag: String) {
        waitFor(hasTestTag(tag))
        compose.onNode(hasTestTag(tag)).performClick()
        compose.waitForIdle()
    }

    private fun back() {
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
    }

    /** Back to Home from wherever the run is, a few steps at most. */
    private fun home() {
        repeat(4) {
            if (exists(hasTestTag(HOME_LIST_TAG))) return
            back()
            Thread.sleep(500)
        }
    }

    /** Until the help's page has opened (no loading bar, no message), and a moment for it to draw. */
    private fun helpOpened() {
        waitFor(hasTestTag(HELP_PAGE_TAG))
        compose.waitUntil(PAGE_TIMEOUT_MS) { !exists(hasTestTag(HELP_LOADING_TAG)) && !exists(hasTestTag(HELP_OFFLINE_TAG)) }
        Thread.sleep(PAGE_DRAW_MS)
    }

    // ---- the run -------------------------------------------------------------------------------

    @Test
    fun tour() {
        assumeTrue("the help's pictures are taken only when asked", prepare())
        Intents.init()
        val items =
            listOf(
                insert("fixtures/clip_light.mp4", "video/mp4"),
                insert("fixtures/photo_quadrants.png", "image/png"),
            )
        ActivityScenario.launch(MainActivity::class.java).use {
            state("oh-home", "Home, with the help's ? left of Settings") {
                waitFor(hasTestTag(HOME_HELP_TAG))
                // Home's cards wait for the presets to be read.
                compose.waitUntil(TIMEOUT_MS) {
                    runCatching { compose.onNode(hasTestTag(HOME_LIST_TAG)).performScrollToNode(hasTestTag(BLANK_TAG)) }.isSuccess
                }
                Thread.sleep(1000)
            }
            // Before any page is kept: with no internet, the help says so.
            airplane(true)
            state("oh-offline", "The help with no internet: the message and Try again") {
                tap(HOME_HELP_TAG)
                waitFor(hasTestTag(HELP_OFFLINE_TAG), PAGE_TIMEOUT_MS)
                compose.waitUntil(PAGE_TIMEOUT_MS) { !exists(hasTestTag(HELP_LOADING_TAG)) }
            }
            airplane(false)
            state("oh-help", "The help open from Home: its contents, in the app's language") {
                if (exists(hasTestTag(HELP_TRY_AGAIN_TAG))) {
                    compose.waitUntil(
                        TIMEOUT_MS,
                    ) { runCatching { compose.onNode(hasTestTag(HELP_TRY_AGAIN_TAG)).assertIsEnabled() }.isSuccess }
                    tap(HELP_TRY_AGAIN_TAG)
                } else {
                    tap(HOME_HELP_TAG)
                }
                helpOpened()
            }
            home()
            pickerAnswers(items)
            state("oh-editor-menu", "The editor's More options, with Help") {
                compose.waitUntil(TIMEOUT_MS) {
                    runCatching { compose.onNode(hasTestTag(HOME_LIST_TAG)).performScrollToNode(hasTestTag(BLANK_TAG)) }.isSuccess
                }
                tap(BLANK_TAG)
                waitFor(hasTestTag(SHAPE_FIRST_TAG), PICK_TIMEOUT_MS)
                compose.waitUntil(
                    TIMEOUT_MS,
                ) { runCatching { compose.onNode(hasTestTag(SHAPE_FIRST_CONTINUE_TAG)).assertIsEnabled() }.isSuccess }
                tap(SHAPE_FIRST_CONTINUE_TAG)
                waitFor(hasTestTag(EDITOR_TIMELINE_TAG), PICK_TIMEOUT_MS)
                // The row's pictures are read off the main thread.
                Thread.sleep(THUMBS_MS)
                tap(EDITOR_MORE_TAG)
                waitFor(hasTestTag(EDITOR_MENU_HELP_TAG))
            }
            state("oh-help-editor", "The help open from the editor: its chapter on arranging photos and videos") {
                tap(EDITOR_MENU_HELP_TAG)
                helpOpened()
            }
            home()
        }
    }

    /** For the review, not the help: a link out of the help, tapped, opens in the phone's browser. */
    @Test
    fun outside() {
        assumeTrue("taken only when asked", prepare())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap(HOME_HELP_TAG)
            helpOpened()
            var web: WebView? = null
            scenario.onActivity { web = findWebView(it.window.decorView) }
            val view = checkNotNull(web)
            // A link out of the help, put on the page (the help has none yet), big enough to tap.
            val link =
                "var a=document.createElement('a');a.href='https://github.com/itsluminous/ClearMovie';" +
                    "a.textContent='github.com/itsluminous/ClearMovie';" +
                    "a.style.cssText='position:fixed;left:10%;width:80%;top:40%;height:96px;line-height:96px;text-align:center;" +
                    "background:#fff3e0;border:3px solid #d64200;font-size:22px;z-index:99';document.body.appendChild(a);"
            InstrumentationRegistry.getInstrumentation().runOnMainSync { view.evaluateJavascript(link, null) }
            Thread.sleep(1000)
            state("oh-x-link", "Review only: a link out of the help, on the page") {}
            val at = IntArray(2)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { view.getLocationOnScreen(at) }
            val x = at[0] + view.width / 2
            val y =
                at[1] + (view.height * 0.4f).toInt() + 48 *
                    view.resources.displayMetrics.density
                        .toInt()
            // A real tap, as the reader's: the web view hears it as a gesture.
            shell("input tap $x $y")
            Thread.sleep(BROWSER_MS)
            state("oh-x-browser", "Review only: the link opened in the phone's browser, outside ClearMovie") {}
            shell("input keyevent KEYCODE_BACK")
            Thread.sleep(1500)
        }
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private companion object {
        const val TAG = "OpenHelpShots"
        const val TIMEOUT_MS = 10_000L
        const val PICK_TIMEOUT_MS = 30_000L
        const val PAGE_TIMEOUT_MS = 45_000L
        const val NETWORK_TIMEOUT_MS = 30_000L
        const val PAGE_DRAW_MS = 2_500L
        const val BROWSER_MS = 8_000L
        const val SETTLE_MS = 700L
        const val THUMBS_MS = 5_000L
    }
}
