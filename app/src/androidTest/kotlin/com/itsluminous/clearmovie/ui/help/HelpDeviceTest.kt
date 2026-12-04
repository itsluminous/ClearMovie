package com.itsluminous.clearmovie.ui.help

import android.app.Activity
import android.app.Instrumentation
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intended
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.matcher.IntentMatchers.hasData
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.ui.home.HOME_HELP_TAG
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The in-app help on a real web view (cm-tut-in-app-help): Home's "?" opens
 * the help's contents in the app's own language (set as Settings > Language
 * sets it), Back leaves it, and the help screen lets
 * nothing outside the help in. Neither needs the internet: the address the
 * screen opens is read from the screen, and the refusals are made by the
 * screen's own web view client, before anything goes out. The live help itself
 * is checked only when it opens (the device is online and the published help
 * knows app=1): it leaves out its own title and link buttons, and a language
 * picked in it survives the phone turning.
 */
@RunWith(AndroidJUnit4::class)
class HelpDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun setLanguage(tag: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
        instrumentation.runOnMainSync {
            AppCompatDelegate.setApplicationLocales(
                if (tag == null) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag),
            )
        }
    }

    @Before
    fun startInPhoneLanguage() = setLanguage(null)

    @After
    fun backToPhoneLanguage() {
        runCatching { Intents.release() }
        setLanguage(null)
    }

    private fun stringsFor(tag: String): Context =
        context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) },
        )

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }

    private fun openHelpFromHome(strings: Context) {
        waitFor(hasText(strings.getString(R.string.home_new_video)))
        waitFor(hasContentDescription(strings.getString(R.string.action_help)))
        compose.onNode(hasTestTag(HOME_HELP_TAG)).performClick()
        waitFor(hasTestTag(HELP_PAGE_TAG))
    }

    private fun openedAddress(): String =
        compose
            .onNode(hasTestTag(HELP_PAGE_TAG))
            .fetchSemanticsNode()
            .config[HelpStartUrl]

    @Test
    fun homesQuestionMarkOpensTheHelpInTheAppsLanguage() {
        ActivityScenario.launch(MainActivity::class.java).use {
            for (tag in listOf("hi", "hi-Latn", "en")) {
                // As Settings > Language does: the app's screens come back in that language.
                setLanguage(tag)
                val strings = stringsFor(tag)
                openHelpFromHome(strings)
                compose.onNodeWithText(strings.getString(R.string.help_title)).assertIsDisplayed()
                assertWithMessage(
                    tag,
                ).that(openedAddress()).isEqualTo("https://itsluminous.github.io/ClearMovie/help/index.html?lang=$tag&app=1")
                // Back leaves the help (it has opened no other page), and Home is still in that language: on
                // Android 10 to 12 the first web view must not put the app back in the phone's language.
                Espresso.pressBack()
                waitFor(hasTestTag(HOME_HELP_TAG))
                waitFor(hasText(strings.getString(R.string.home_new_video)))
                compose.onNode(hasContentDescription(strings.getString(R.string.action_help))).assertIsDisplayed()
            }
        }
    }

    @Test
    fun theHelpRefusesEveryAddressOutsideIt() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHelpFromHome(stringsFor("en"))
            var web: WebView? = null
            var found: WebViewClient? = null
            scenario.onActivity {
                web = findWebView(it.window.decorView)
                found = web?.webViewClient
            }
            val view = checkNotNull(web) { "no web view on the help screen" }
            val client = checkNotNull(found)

            // On the web view itself, first: an outside address is refused before anything goes out. The site's page
            // never shows, and the screen, which showed the help until then, says the help can't be opened.
            compose.waitUntil(PAGE_TIMEOUT_MS) { compose.onAllNodes(hasTestTag(HELP_LOADING_TAG)).fetchSemanticsNodes().isEmpty() }
            val online = compose.onAllNodes(hasTestTag(HELP_OFFLINE_TAG)).fetchSemanticsNodes().isEmpty()
            instrumentation.runOnMainSync { view.loadUrl("https://example.com/") }
            compose.waitUntil(PAGE_TIMEOUT_MS) { compose.onAllNodes(hasTestTag(HELP_LOADING_TAG)).fetchSemanticsNodes().isEmpty() }
            assertThat(page(view)).doesNotContain("Example Domain")
            if (online) {
                // Only provable when the help itself had opened (the emulator is online).
                waitFor(hasTestTag(HELP_OFFLINE_TAG))
                compose.onNodeWithText(context.getString(R.string.help_offline)).assertIsDisplayed()
            }

            // Requests: only the help's own files load; everything else gets an empty 403, before it goes out.
            for (url in OUTSIDE) {
                val answer = client.shouldInterceptRequest(view, Request(url))
                assertWithMessage(url).that(answer).isNotNull()
                assertWithMessage(url).that(answer!!.statusCode).isEqualTo(403)
                assertWithMessage(url).that(answer.data.read()).isEqualTo(-1)
            }
            for (url in INSIDE) {
                assertWithMessage(url).that(client.shouldInterceptRequest(view, Request(url))).isNull()
            }

            // Links: help pages stay inside; another https page the reader taps goes to the browser; the rest is dropped.
            Intents.init()
            intending(not(isInternal())).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
            instrumentation.runOnMainSync {
                for (url in INSIDE.filter { it.endsWith(".html") }) {
                    assertWithMessage(
                        url,
                    ).that(client.shouldOverrideUrlLoading(view, Request(url, mainFrame = true, gesture = true))).isFalse()
                }
                val outside = "https://github.com/itsluminous/ClearMovie"
                assertThat(client.shouldOverrideUrlLoading(view, Request(outside, mainFrame = true, gesture = true))).isTrue()
                // Not without a tap, not by a redirect, and not for anything but https.
                assertThat(client.shouldOverrideUrlLoading(view, Request(outside, mainFrame = true, gesture = false))).isTrue()
                assertThat(
                    client.shouldOverrideUrlLoading(view, Request(outside, mainFrame = true, gesture = true, redirect = true)),
                ).isTrue()
                for (url in DROPPED) {
                    assertWithMessage(
                        url,
                    ).that(client.shouldOverrideUrlLoading(view, Request(url, mainFrame = true, gesture = true))).isTrue()
                }
            }
            intended(allOf(hasAction(Intent.ACTION_VIEW), hasData(Uri.parse("https://github.com/itsluminous/ClearMovie"))))
            // That one tapped link was the only thing sent out of the app.
            Intents.assertNoUnverifiedIntents()
        }
    }

    @Test
    fun aLanguagePickedInTheHelpSurvivesTurningThePhone() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            setLanguage("en")
            val strings = stringsFor("en")
            // A help with nothing kept from earlier runs. The help is opened once first, so the web view starts as
            // the app starts it (keeping the app's language on Android 10 to 12); then the storage is cleared and
            // the help is opened again from Home, so its first page starts from the app's address (?lang=en&app=1).
            openHelpFromHome(strings)
            Espresso.pressBack()
            waitFor(hasTestTag(HOME_HELP_TAG))
            clearHelpStorage()
            try {
                openHelpFromHome(strings)
                assumeTrue("the help opens (the device is online)", livePageOpened())
                assumeTrue("the published help knows app=1", js(scenario, "document.documentElement.hasAttribute('data-app')") == "true")
                // Inside the app the page leaves out its own title and the link buttons; the language menu stays.
                assertThat(js(scenario, "getComputedStyle(document.querySelector('.brand')).display")).isEqualTo("\"none\"")
                assertThat(js(scenario, "getComputedStyle(document.querySelector('.hlink')).display")).isEqualTo("\"none\"")
                assertThat(js(scenario, "document.querySelector('.site-h1').getBoundingClientRect().width")).isEqualTo("1")
                assertThat(js(scenario, "document.getElementById('lang-select').getBoundingClientRect().width > 0")).isEqualTo("true")
                assertThat(js(scenario, "localStorage.getItem('cmHelpManual')")).isEqualTo("null")

                // Turned before the pick: the new web view has the address but not the visit's storage.
                scenario.recreate()
                assumeTrue(livePageOpened())
                js(
                    scenario,
                    "var s = document.getElementById('lang-select'); s.value = 'hi-Latn'; s.dispatchEvent(new Event('change')); 'ok'",
                )
                assertThat(language(scenario)).isEqualTo("\"hi-Latn\"")
                scenario.recreate()
                assumeTrue(livePageOpened())
                assertWithMessage("after turning").that(language(scenario)).isEqualTo("\"hi-Latn\"")

                // Leaving the help and opening it again from Home (?lang=en): the pick made under English holds.
                Espresso.pressBack()
                openHelpFromHome(strings)
                assumeTrue(livePageOpened())
                assertWithMessage("opened again").that(language(scenario)).isEqualTo("\"hi-Latn\"")
            } finally {
                clearHelpStorage()
            }
        }
    }

    /** Clears what the help keeps in the app's web view storage (the language picked in it). */
    private fun clearHelpStorage() {
        instrumentation.runOnMainSync { WebStorage.getInstance().deleteAllData() }
        // The web view deletes the storage a moment later, with no callback: give it that moment.
        Thread.sleep(STORAGE_CLEAR_MS)
    }

    /** Waits for the page to finish loading; whether it opened (no "Can't open the help"). */
    private fun livePageOpened(): Boolean {
        waitFor(hasTestTag(HELP_PAGE_TAG))
        compose.waitUntil(PAGE_TIMEOUT_MS) { compose.onAllNodes(hasTestTag(HELP_LOADING_TAG)).fetchSemanticsNodes().isEmpty() }
        return compose.onAllNodes(hasTestTag(HELP_OFFLINE_TAG)).fetchSemanticsNodes().isEmpty()
    }

    private fun language(scenario: ActivityScenario<MainActivity>) = js(scenario, "document.documentElement.getAttribute('data-lang')")

    /** [expression] run in the help's page; its value as JSON. */
    private fun js(
        scenario: ActivityScenario<MainActivity>,
        expression: String,
    ): String {
        var web: WebView? = null
        scenario.onActivity { web = findWebView(it.window.decorView) }
        val view = checkNotNull(web) { "no web view on the help screen" }
        val answer = LinkedBlockingQueue<String>()
        instrumentation.runOnMainSync { view.evaluateJavascript(expression) { answer.put(it) } }
        return checkNotNull(answer.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS)) { "the page did not answer: $expression" }
    }

    /** "<the page's address>|<its words>", read from the page itself. */
    private fun page(view: WebView): String {
        val answer = LinkedBlockingQueue<String>()
        instrumentation.runOnMainSync {
            view.evaluateJavascript("location.href + '|' + (document.body ? document.body.innerText.trim() : '')") { answer.put(it) }
        }
        // The answer is a JSON string.
        return answer.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS)?.removeSurrounding("\"") ?: ""
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    /** A page's request for [address], as the web view hands it to its client. */
    private class Request(
        private val address: String,
        private val mainFrame: Boolean = false,
        private val gesture: Boolean = false,
        private val redirect: Boolean = false,
    ) : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(address)

        override fun isForMainFrame() = mainFrame

        override fun isRedirect() = redirect

        override fun hasGesture() = gesture

        override fun getMethod() = "GET"

        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val PAGE_TIMEOUT_MS = 45_000L
        const val STORAGE_CLEAR_MS = 1_000L
        const val ROOT = "https://itsluminous.github.io/ClearMovie/help/"
        val INSIDE =
            listOf(
                "${ROOT}index.html?lang=hi",
                "${ROOT}arrange.html#trim-video",
                "${ROOT}assets/help.js",
                "${ROOT}img/hi/save-video-done.webp",
            )
        val OUTSIDE =
            listOf(
                "https://example.com/",
                "http://itsluminous.github.io/ClearMovie/help/index.html",
                "https://itsluminous.github.io/ClearMovie/",
                "https://itsluminous.github.io/ClearMovie/help/../index.html",
                "https://itsluminous.github.io/ClearMovie/help/%2e%2e/x",
                "https://evil.itsluminous.github.io/ClearMovie/help/index.html",
                "https://itsluminous.github.io.evil.com/ClearMovie/help/index.html",
                "https://itsluminous.github.io:8443/ClearMovie/help/index.html",
                "https://fonts.googleapis.com/css",
                "file:///android_asset/x.html",
                "content://com.itsluminous.ClearMovie.files/x",
                "data:text/html,x",
            )
        val DROPPED =
            listOf(
                "http://example.com/",
                "javascript:alert(1)",
                "intent://scan/#Intent;scheme=zxing;package=com.google.zxing.client.android;end",
                "market://details?id=com.itsluminous.ClearMovie",
                "file:///sdcard/Download/x.html",
                "content://com.itsluminous.ClearMovie.files/x",
                "tel:123",
                "data:text/html,x",
            )
    }
}
