package com.itsluminous.clearmovie.ui

import android.app.Activity
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.ClearMovieApplication
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import com.itsluminous.clearmovie.ui.home.NEW_PRESET_TAG
import com.itsluminous.clearmovie.ui.layout.WindowClass
import com.itsluminous.clearmovie.ui.preset.PRESET_CAPTION_CHANGE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CREATE_NAME_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_CREATE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_EDIT_LIST_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_NAME_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_SAVE_TAG
import com.itsluminous.clearmovie.ui.preset.PRESET_WORDS_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A preset's own caption words typed on a phone (cm-preset-caption-keyboard): Home > New preset >
 * Create > Change caption style, the words field, Done and Save, and the preset keeps the words.
 *
 * The screen is set to a smaller phone's, 393 x 760 dp (1080 x 2090 at 440 dpi), upright or held
 * sideways: upright, with the on-screen keyboard up, the space left is under 480 dp, the height
 * that used to turn Edit preset into its sideways layout, which took the field being typed in away
 * with its focus and closed the keyboard as soon as it opened. Held sideways the keyboard leaves
 * about a line under the top bar, which must show the words.
 *
 * It changes the device's screen size and density (`wm size`, `wm density`), and on a device with
 * a hardware keyboard sets `show_ime_with_hard_keyboard`; it puts each back after every test (the
 * values it found are logged under [TAG]). A run stopped midway leaves them changed: `adb shell wm
 * size reset` and `adb shell wm density reset` put the screen back.
 */
@RunWith(AndroidJUnit4::class)
class PresetCaptionKeyboardDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<ClearMovieApplication>()
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val density get() = app.resources.displayMetrics.density
    private var before: Set<PresetId> = emptySet()
    private var oldSize: String? = null
    private var oldDensity: String? = null
    private var imeWithHardKeyboard: String? = null

    @Before
    fun setUp() {
        before = presetIds()
        oldSize = override(shell("wm size"), "Override size:")
        oldDensity = override(shell("wm density"), "Override density:")
        // An emulator with a hardware keyboard shows no on-screen one unless asked.
        if (app.resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS) {
            imeWithHardKeyboard = shell("settings get secure show_ime_with_hard_keyboard").trim()
            shell("settings put secure show_ime_with_hard_keyboard 1")
        }
        Log.i(TAG, "found size $oldSize, density $oldDensity, show_ime_with_hard_keyboard $imeWithHardKeyboard")
    }

    @After
    fun tearDown() {
        shell(oldSize?.let { "wm size $it" } ?: "wm size reset")
        shell(oldDensity?.let { "wm density $it" } ?: "wm density reset")
        imeWithHardKeyboard?.let { old ->
            shell(
                if (old.isEmpty() || old == "null") {
                    "settings delete secure show_ime_with_hard_keyboard"
                } else {
                    "settings put secure show_ime_with_hard_keyboard $old"
                },
            )
        }
        runBlocking { (presetIds() - before).forEach { app.presetStore.delete(it) } }
        // Every app redraws for the screen put back: let a launcher that stopped responding meanwhile go, so the
        // next test's window gets the focus.
        Thread.sleep(SETTLE_MS)
        shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
    }

    /** Typed through the test's own text input (no keyboard needed), so it runs on any device. */
    @Test
    fun customCaptionTypedInANewPresetIsSaved() {
        phone(upright = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openNewPreset(scenario)
            openWords(scenario)
            compose.onNodeWithTag(PRESET_WORDS_TAG).performClick()
            compose.onNodeWithTag(PRESET_WORDS_TAG).performTextInput(WORDS)
            closeAndSave()
            assertThat(savedWords()).isEqualTo(WORDS)
        }
    }

    /**
     * Upright: the keyboard stays up for New preset's and Edit preset's names and for the words, all of each field
     * shows above it, and words typed on the keyboard are saved.
     */
    @Test
    fun keyboardStaysUpOverTheNamesAndTheWords() {
        assumeKeyboard()
        phone(upright = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openNewPreset(scenario, onName = { keyboardOnNewPresetName(scenario, whole = true) })
            typeWithKeyboard(scenario, PRESET_NAME_TAG)
            assumeOldLayoutSwap(scenario)
            openWords(scenario)
            keyboardGoesDown(scenario)
            typeWithKeyboard(scenario, PRESET_WORDS_TAG)
            typeOnKeyboard()
            closeAndSave()
            assertThat(savedWords()).isEqualTo(WORDS)
        }
    }

    /** Held sideways the keyboard leaves about a line: the words' first line is brought into it. */
    @Test
    fun wordsShowOverTheKeyboardHeldSideways() {
        assumeKeyboard()
        phone(upright = false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openNewPreset(
                scenario,
                onName = { keyboardOnNewPresetName(scenario, whole = false) },
            )
            openWords(scenario)
            typeWithKeyboard(scenario, PRESET_WORDS_TAG, whole = false)
            val field = compose.onNodeWithTag(PRESET_WORDS_TAG).fetchSemanticsNode()
            // The first line, in the window: 24 dp to 48 dp from the field's top (see FIRST_LINE in PresetEditScreen).
            val lineTop = field.positionInWindow.y + LINE_TOP_DP * density
            val lineBottom = field.positionInWindow.y + LINE_BOTTOM_DP * density
            Log.i(TAG, "first line $lineTop..$lineBottom in ${field.boundsInWindow}")
            assertWithMessage("first line's top in sight").that(lineTop).isAtLeast(field.boundsInWindow.top)
            assertWithMessage("first line's bottom in sight").that(lineBottom).isAtMost(field.boundsInWindow.bottom + 1f)
            typeOnKeyboard()
            closeAndSave()
            assertThat(savedWords()).isEqualTo(WORDS)
        }
    }

    /**
     * A smaller phone's screen in dp, 393 x 760 upright or 760 x 393 sideways (1080 x 2090 at 440 dpi), set before
     * the app starts so its screen is not recreated in the middle of the test. It is made at 120 dpi, 295 x 570,
     * because an emulator cuts a forced size down: Android 10 to twice its screen's width and height, Android 16
     * to three times its longer side, and CI's emulators have a 320 x 640 screen.
     */
    private fun phone(upright: Boolean) {
        val (size, dpi) = screen(upright)
        shell("wm size ${size.first}x${size.second}")
        shell("wm density $dpi")
        awaitPhone(upright)
    }

    private fun screen(upright: Boolean) = (if (upright) PHONE_SHORT to PHONE_LONG else PHONE_LONG to PHONE_SHORT) to PHONE_DPI

    /** Waits until the screen is [phone]'s, and fails, saying what it got, if the device would not take it. */
    private fun awaitPhone(upright: Boolean) {
        val (size, dpi) = screen(upright)
        val (width, height) = size
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

        // The display's whole size, as the window manager lays it out now.
        @Suppress("DEPRECATION")
        fun metrics() = DisplayMetrics().also { display.getRealMetrics(it) }

        fun ready() = metrics().let { it.densityDpi == dpi && it.widthPixels == width && it.heightPixels == height }
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (!ready() && System.currentTimeMillis() < end) Thread.sleep(100)
        val metrics = metrics()
        check(ready()) { "screen is ${metrics.widthPixels}x${metrics.heightPixels} at ${metrics.densityDpi} dpi, not ${width}x$height" }
        Log.i(TAG, "screen ${metrics.widthPixels}x${metrics.heightPixels} at ${metrics.densityDpi} dpi")
        Thread.sleep(SETTLE_MS)
    }

    /** Only where the phone has an on-screen keyboard to show: then it must come up, and stay up. */
    private fun assumeKeyboard() {
        val imm = app.getSystemService(InputMethodManager::class.java)
        assumeTrue("this device has no on-screen keyboard", imm.enabledInputMethodList.isNotEmpty())
    }

    /**
     * Only where the keyboard leaves Edit preset under 480 dp of height, the height under which it used to swap to
     * its sideways layout: on a phone whose keyboard leaves more, the test would pass without the fix too.
     */
    private fun <A : Activity> assumeOldLayoutSwap(scenario: ActivityScenario<A>) {
        // The list's top is 16 dp below the top of Edit preset's content.
        val contentTop =
            compose
                .onNodeWithTag(PRESET_EDIT_LIST_TAG)
                .fetchSemanticsNode()
                .positionInWindow.y - 16 * density
        val leftDp = (keyboardTop(scenario) - contentTop) / density
        Log.i(TAG, "the keyboard leaves Edit preset $leftDp dp")
        assumeTrue("the keyboard leaves Edit preset $leftDp dp, not under 480", leftDp < WindowClass.MEDIUM_HEIGHT.value)
    }

    /**
     * New preset's name, where the keyboard has always stayed up: only where one comes up and takes room there does
     * the rest of the test run (CI's Android 16 emulator, with its hardware keyboard, shows none with any height).
     */
    private fun <A : Activity> keyboardOnNewPresetName(
        scenario: ActivityScenario<A>,
        whole: Boolean,
    ) {
        tap(scenario, PRESET_CREATE_NAME_TAG)
        assumeTrue("no on-screen keyboard with any height comes up here", waitForKeyboard(scenario, FIRST_KEYBOARD_TIMEOUT_MS))
        typeWithKeyboard(scenario, PRESET_CREATE_NAME_TAG, whole = whole)
    }

    /** The keyboard goes down by itself once the field it was up for has gone (Change caption style replaces it). */
    private fun <A : Activity> keyboardGoesDown(scenario: ActivityScenario<A>) {
        val end = System.currentTimeMillis() + KEYBOARD_TIMEOUT_MS
        while (keyboardUp(scenario) && System.currentTimeMillis() < end) Thread.sleep(100)
        assertWithMessage("keyboard down once its field has gone").that(keyboardUp(scenario)).isFalse()
        // Its closing has finished too, as it has by the time a user's finger reaches the next field.
        Thread.sleep(SETTLE_MS)
        compose.waitForIdle()
    }

    /** [WORDS] typed on the on-screen keyboard (as its keys send them), into the focused field. */
    private fun typeOnKeyboard() {
        shell("input text ${WORDS.replace(" ", "%s")}")
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag(PRESET_WORDS_TAG) and hasText(WORDS)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * A finger's tap on [tag], then the keyboard must come up and stay up with the field focused, and the field must
     * show above it: all of it ([whole]), or some of it. Before the fix the keyboard came up and closed again within
     * a second, and the field lost its focus.
     */
    private fun <A : Activity> typeWithKeyboard(
        scenario: ActivityScenario<A>,
        tag: String,
        timeoutMs: Long = KEYBOARD_TIMEOUT_MS,
        whole: Boolean = true,
    ) {
        tap(scenario, tag)
        assertWithMessage("keyboard up for $tag").that(waitForKeyboard(scenario, timeoutMs)).isTrue()
        Thread.sleep(SETTLE_MS)
        compose.waitForIdle()
        assertWithMessage("keyboard still up for $tag").that(keyboardUp(scenario)).isTrue()
        compose.onNodeWithTag(tag).assertIsFocused()
        compose.onNodeWithTag(tag).assertIsDisplayed()
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val top = keyboardTop(scenario)
        Log.i(TAG, "$tag shows ${node.boundsInWindow} of ${node.size} at ${node.positionInWindow}, keyboard top $top")
        // The shown part is cut off at the keyboard's top, so it is compared with the whole field.
        if (whole) {
            assertWithMessage("all of $tag shows").that(node.boundsInWindow.height).isAtLeast(node.size.height - 1f)
            assertWithMessage("$tag above the keyboard").that(node.positionInWindow.y + node.size.height).isAtMost(top + 1f)
        }
    }

    /**
     * Waits until the app's window has the focus a tap and the keyboard need. A new screen size makes every app
     * redraw, and on a slow emulator the launcher can stop responding meanwhile: its "isn't responding" dialog
     * takes the focus until it is closed.
     */
    private fun <A : Activity> focusApp(scenario: ActivityScenario<A>) {
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < end) {
            var focused = false
            scenario.onActivity { focused = it.hasWindowFocus() }
            if (focused) return
            shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
            Thread.sleep(500)
        }
        error("the app never had the window focus")
    }

    /** Home > New preset, a name and Create, which opens Edit preset. [onName] focuses the name (a click by default). */
    private fun <A : Activity> openNewPreset(
        scenario: ActivityScenario<A>,
        onName: () -> Unit = { compose.onNodeWithTag(PRESET_CREATE_NAME_TAG).performClick() },
    ) {
        // Home is a lazy grid: on a short screen New preset is composed only once it is scrolled to.
        waitFor(hasTestTag(HOME_LIST_TAG))
        focusApp(scenario)
        // The presets are read after the list first shows: until they are, there is no New preset to scroll to.
        compose.waitUntil(TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(hasTestTag(NEW_PRESET_TAG)) }.isSuccess
        }
        compose.onNodeWithTag(NEW_PRESET_TAG).performClick()
        waitFor(hasTestTag(PRESET_CREATE_NAME_TAG))
        onName()
        compose.onNodeWithTag(PRESET_CREATE_NAME_TAG).performTextInput(NAME)
        compose.onNodeWithTag(PRESET_CREATE_TAG).performScrollTo().performClick()
        waitFor(hasTestTag(PRESET_CAPTION_CHANGE_TAG))
        focusApp(scenario)
    }

    /** Change caption style, on its Words tab. */
    private fun <A : Activity> openWords(scenario: ActivityScenario<A>) {
        compose.onNodeWithTag(PRESET_CAPTION_CHANGE_TAG).performScrollTo().performClick()
        waitFor(hasTestTag(PRESET_WORDS_TAG))
        focusApp(scenario)
    }

    private fun closeAndSave() {
        val label = app.getString(R.string.action_done)
        // While the keyboard is up the title scrolls with the words (held sideways it is out of sight); with the
        // keyboard down it is in no scrolling list, and there is nothing to scroll.
        if (compose.onAllNodes(hasText(label) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText(label).performScrollTo()
        }
        compose.onNodeWithText(label).performClick()
        waitFor(hasTestTag(PRESET_SAVE_TAG))
        compose.onNodeWithTag(PRESET_SAVE_TAG).performScrollTo().performClick()
        // Save goes back Home once the preset is written.
        waitFor(hasTestTag(HOME_LIST_TAG))
    }

    /** The words the preset made by this test keeps for a new caption. */
    private fun savedWords(): String? =
        runBlocking {
            val made = presetIds() - before
            assertThat(made).hasSize(1)
            app.presetStore
                .definition(made.single())
                ?.preset
                ?.defaultText
                ?.en
        }

    private fun presetIds(): Set<PresetId> =
        runBlocking {
            app.presetStore
                .definitions()
                .map { it.preset.id }
                .toSet()
        }

    private fun <A : Activity> keyboardUp(scenario: ActivityScenario<A>): Boolean {
        var up = false
        // Up and taking room: an emulator with a hardware keyboard can report a keyboard with no height.
        scenario.onActivity {
            val insets = ViewCompat.getRootWindowInsets(it.window.decorView)
            up = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true && insets.getInsets(WindowInsetsCompat.Type.ime()).bottom > 0
        }
        return up
    }

    /** The keyboard's top edge in the window, the window's height while it is down. */
    private fun <A : Activity> keyboardTop(scenario: ActivityScenario<A>): Int {
        var top = 0
        scenario.onActivity {
            val view = it.window.decorView
            top = view.height - (ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0)
        }
        return top
    }

    private fun <A : Activity> waitForKeyboard(
        scenario: ActivityScenario<A>,
        timeoutMs: Long,
    ): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (keyboardUp(scenario)) return true
            Thread.sleep(100)
        }
        return false
    }

    /**
     * A real tap on the middle of [tag], from the shell, as a finger makes one: a Compose test click focuses the
     * field but the keyboard does not come up for it.
     */
    private fun <A : Activity> tap(
        scenario: ActivityScenario<A>,
        tag: String,
    ) {
        focusApp(scenario)
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val origin = node.positionOnScreen - node.positionInWindow
        val x = origin.x + node.boundsInWindow.center.x
        val y = origin.y + node.boundsInWindow.center.y
        Log.i(TAG, "tap $tag at $x,$y")
        shell("input tap ${x.toInt()} ${y.toInt()}")
        compose.waitForIdle()
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(TIMEOUT_MS) {
            try {
                compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
            } catch (e: ComposeNotIdleException) {
                false
            } catch (e: IllegalStateException) {
                if (e.message?.startsWith("No compose hierarchies found") != true) throw e
                false
            }
        }

    private fun shell(command: String): String =
        automation.executeShellCommand(command).use { pfd ->
            java.io
                .FileInputStream(pfd.fileDescriptor)
                .bufferedReader()
                .readText()
        }

    /** The value after [label] in `wm size` or `wm density` output, null when nothing overrides it. */
    private fun override(
        output: String,
        label: String,
    ): String? =
        output
            .lineSequence()
            .firstOrNull { it.trim().startsWith(label) }
            ?.substringAfter(label)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private companion object {
        const val TAG = "PresetCaptionKeyboard"
        const val NAME = "Keyboard test"
        const val WORDS = "Shaadi Mubarak"
        const val TIMEOUT_MS = 20_000L
        const val KEYBOARD_TIMEOUT_MS = 5_000L

        // The first keyboard of a cold emulator takes longer to come up.
        const val FIRST_KEYBOARD_TIMEOUT_MS = 15_000L

        // The words' first line, from the field's top: the label's 8 dp above the outline, 16 dp inside it, 24 dp.
        const val LINE_TOP_DP = 24f
        const val LINE_BOTTOM_DP = 48f
        const val SETTLE_MS = 1_500L
        const val PHONE_DPI = 120
        const val PHONE_SHORT = 295
        const val PHONE_LONG = 570
    }
}
