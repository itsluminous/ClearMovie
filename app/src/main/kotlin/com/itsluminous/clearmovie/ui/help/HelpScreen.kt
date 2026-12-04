package com.itsluminous.clearmovie.ui.help

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.ui.components.AutoSizeLabel

/** Test tag of the help's page. */
const val HELP_PAGE_TAG = "help_page"

/** Test tag of the message shown when the help can't be opened. */
const val HELP_OFFLINE_TAG = "help_offline"

/** Test tag of its Try again. */
const val HELP_TRY_AGAIN_TAG = "help_try_again"

/** Test tag of the thin bar shown while a page loads. */
const val HELP_LOADING_TAG = "help_loading"

/** The address the help screen opened, on its page's node, for tests (never shown or spoken). */
val HelpStartUrl = SemanticsPropertyKey<String>("HelpStartUrl")

/**
 * The help screen (cm-tut-in-app-help), opened by Home's "?" and the editor's
 * More options > Help: the help's [page] from GitHub Pages, in the app's own
 * language ([HelpPages.startUrl]; a language picked in the help's menu then
 * lasts until the app's language changes, help/README.md). Back goes back a
 * page in the help, then leaves the screen. Without the internet the screen
 * says so, with Try again, instead of showing the web view's error page; so
 * it does when the page's renderer stops, and Try again then makes a new
 * view. The help's history survives a rotation.
 */
@Composable
fun HelpRoute(
    page: HelpPage,
    onBack: () -> Unit,
) {
    val language = HelpPages.language(LocalConfiguration.current.locales[0])
    val startUrl = remember(page, language) { HelpPages.startUrl(page, language) }
    val history = rememberSaveable(saver = HelpHistory.Saver) { HelpHistory() }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var backInHelp by remember { mutableStateOf(false) }
    // The browser the page view made; a new view (and browser) for each generation.
    var browser by remember { mutableStateOf<HelpBrowser?>(null) }
    // A browser whose renderer stopped: no longer used, destroyed when its view is released (Try again or leaving).
    var spent by remember { mutableStateOf<HelpBrowser?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    val latestOnBack by rememberUpdatedState(onBack)
    val events =
        remember {
            object : HelpBrowser.Events {
                override fun started() {
                    loading = true
                }

                override fun failed() {
                    failed = true
                }

                override fun finished(opened: Boolean) {
                    loading = false
                    failed = !opened
                }

                override fun canGoBack(canGoBack: Boolean) {
                    backInHelp = canGoBack
                }

                override fun openOutside(url: String) {
                    browser?.let { openInBrowser(it.view.context, url) }
                }

                override fun gone() {
                    // The page's renderer stopped. This browser is spent: Try again makes a new one (never by itself,
                    // so a page that keeps crashing it cannot loop).
                    browser?.let { if (history.browser === it) history.browser = null }
                    spent = browser
                    browser = null
                    loading = false
                    failed = true
                }
            }
        }

    fun back() {
        if (browser?.back() != true) latestOnBack()
    }
    BackHandler(enabled = backInHelp) { back() }
    HelpScreen(
        loading = loading,
        failed = failed,
        onBack = ::back,
        onTryAgain = {
            loading = true
            val showing = browser
            if (showing != null) showing.retry() else generation++
        },
    ) { modifier ->
        key(generation, startUrl) {
            AndroidView(
                factory = { context ->
                    // Made here, not during composition, so a browser always belongs to a view that is released.
                    HelpBrowser(context, startUrl, history.take(startUrl), events)
                        .also {
                            browser = it
                            history.browser = it
                            // A history brought back (a rotation) can already go back.
                            backInHelp = it.canGoBack()
                        }.view
                },
                update = { it.visibility = if (failed) View.INVISIBLE else View.VISIBLE },
                onRelease = { view ->
                    val released = listOfNotNull(browser, spent).firstOrNull { it.view === view }
                    if (released != null) {
                        if (history.browser === released) history.browser = null
                        if (browser === released) browser = null
                        if (spent === released) spent = null
                        released.destroy()
                    }
                },
                modifier = modifier.semantics { this[HelpStartUrl] = startUrl },
            )
        }
    }
}

/**
 * The help screen's frame, stateless: the top bar with Back and the title,
 * the [page], a thin bar while it loads, and, when it [failed], the message
 * with Try again in its place (Try again waits while a try is loading).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(
    loading: Boolean,
    failed: Boolean,
    onBack: () -> Unit,
    onTryAgain: () -> Unit,
    page: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.help_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            page(Modifier.fillMaxSize().testTag(HELP_PAGE_TAG))
            if (failed) HelpOffline(loading, onTryAgain, Modifier.align(Alignment.Center))
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter).testTag(HELP_LOADING_TAG))
        }
    }
}

/** "Can't open the help. Check the internet, then try again." with Try again. */
@Composable
private fun HelpOffline(
    loading: Boolean,
    onTryAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.widthIn(max = 480.dp).padding(horizontal = 24.dp).testTag(HELP_OFFLINE_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(R.string.help_offline),
            // Balanced lines: no word left alone on the second line.
            style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Heading),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onTryAgain, enabled = !loading, modifier = Modifier.testTag(HELP_TRY_AGAIN_TAG)) {
            AutoSizeLabel(stringResource(R.string.help_try_again))
        }
    }
}

/** Opens [url] (an https page outside the help) in the phone's browser, or says there is none. */
private fun openInBrowser(
    context: Context,
    url: String,
) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.settings_no_browser), Toast.LENGTH_LONG).show()
    }
}

/**
 * The help's history across a rotation or a process death: [Saver] asks the
 * showing [browser] for it when the screen's state is saved, with the address
 * that browser opened, and [take] hands it to the next browser once. A history
 * kept for another address (the app's language changed meanwhile) is dropped,
 * so the help opens in the app's new language (help/README.md). While the
 * screen says the page's renderer stopped there is no history to keep, and
 * Try again opens the start page.
 */
internal class HelpHistory(
    private var saved: Bundle? = null,
    private var savedFor: String? = null,
) {
    var browser: HelpBrowser? = null

    /** The saved history, once, when it was kept for [startUrl]; else null. */
    fun take(startUrl: String): Bundle? = saved.takeIf { savedFor == startUrl }.also { saved = null }

    companion object {
        const val PAGES = "pages"
        const val START_URL = "startUrl"

        val Saver: Saver<HelpHistory, Bundle> =
            Saver(
                save = { history ->
                    val showing = history.browser
                    val pages = showing?.save(Bundle()) ?: history.saved
                    val from = if (showing != null) showing.startUrl else history.savedFor
                    Bundle().apply {
                        putBundle(PAGES, pages)
                        putString(START_URL, from)
                    }
                },
                restore = { HelpHistory(it.getBundle(PAGES), it.getString(START_URL)) },
            )
    }
}
