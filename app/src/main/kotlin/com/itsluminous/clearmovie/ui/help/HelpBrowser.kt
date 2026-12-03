package com.itsluminous.clearmovie.ui.help

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

/**
 * The help's web view (cm-tut-in-app-help): the help's pages from GitHub
 * Pages ([HelpPages.ROOT]), and nothing else. Beside the voice pack downloader
 * and the Gemini client, this is the only code that goes online
 * (NetworkUseConventionTest, scripts/verify-release-apks.sh), and only to the
 * help's own address, because a web view does not obey the network security
 * config's trust anchors:
 *
 * - JavaScript on, for the help's search and language menu; no JavaScript
 *   bridge (addJavascriptInterface is never called), so a page reaches nothing
 *   of the app. DOM storage on, so the language the reader picks is kept.
 * - No file or content access, no geolocation, never mixed content; no
 *   WebChromeClient, so a page's permission, file or window requests are
 *   refused, and downloads are ignored (no download listener).
 * - Nothing goes to Google either: Safe Browsing is off (the view opens only
 *   the help's own pages, so it has nothing to check) and the manifest opts
 *   out of the web view's metrics.
 * - [Client.shouldOverrideUrlLoading] keeps only the help's own pages inside;
 *   another https link the reader taps opens in the browser ([Events.openOutside]),
 *   and anything else is dropped.
 * - [Client.shouldInterceptRequest] refuses every request outside the help's
 *   folder with an empty 403, and so does the service worker client, for a
 *   service worker's own requests. A subresource redirect is not shown to
 *   either, nor are WebSockets or connection hints; the pages' own
 *   Content-Security-Policy (default-src 'none', their own files only) covers those.
 * - When a page can't be opened (no internet, a server or certificate error,
 *   or a redirect away from the help), [Events.failed] says so and the screen
 *   shows its own message instead of the web view's error page.
 *
 * [saved] is the history [save] kept (a rotation or a process death); without
 * it the view opens [startUrl]. Every call is on the main thread.
 */
class HelpBrowser(
    context: Context,
    /** The address this browser opens when it has no history: the one its history belongs to. */
    val startUrl: String,
    saved: Bundle?,
    private val events: Events,
) {
    /** What the help screen hears from its pages. */
    interface Events {
        /** A page started loading. */
        fun started()

        /** The page being opened could not be: show the message with Try again (and keep it until a page opens). */
        fun failed()

        /** The page finished loading: [opened] when it opened, false when it failed. */
        fun finished(opened: Boolean)

        /** Whether Back goes back a page in the help (else it leaves the screen). */
        fun canGoBack(canGoBack: Boolean)

        /** The reader tapped a link to another https page: open it in the browser. */
        fun openOutside(url: String)

        /** The page's renderer stopped: this browser is spent; the screen makes a new one. */
        fun gone()
    }

    /** The view the screen shows. */
    val view: View get() = web

    private val web: WebView = keepingLanguage(context) { WebView(context) }

    /**
     * Whether the page loading now has failed: then its end is not shown. Set by an error, which for an
     * HTTP error comes before the page starts, and cleared once that page has finished.
     */
    private var failing = false

    init {
        configure(web, context)
        web.webViewClient = Client()
        if (saved == null || saved.isEmpty || web.restoreState(saved) == null) open()
    }

    /** Whether Back goes back a page in the help. */
    fun canGoBack(): Boolean = web.canGoBack()

    /** Back in the help's history: true when there was a page to go back to. */
    fun back(): Boolean {
        if (!web.canGoBack()) return false
        web.goBack()
        return true
    }

    /** Try again: the page that failed, or the start page when none had opened. */
    fun retry() {
        if (web.url.isNullOrEmpty()) open() else web.reload()
    }

    /** Keeps the help's history in [out] (rotation, process death). */
    fun save(out: Bundle): Bundle {
        web.saveState(out)
        return out
    }

    /** Ends the view: call once, when the screen goes. */
    fun destroy() {
        web.stopLoading()
        web.destroy()
    }

    /**
     * The one place the app gives the view an address (Back, Try again and a restored history only
     * go back to, reload or bring back the help's own pages).
     */
    private fun open() {
        web.loadUrl(startUrl)
    }

    // JavaScript is on for the help's search and language menu, with no bridge to the app (see the class doc).
    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(
        web: WebView,
        context: Context,
    ) {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            safeBrowsingEnabled = false
            // The phone's font size, as the app's own text follows it.
            textZoom = (context.resources.configuration.fontScale * 100).roundToInt()
        }
        // The screen's own colour shows until the page draws (no white flash in the dark theme).
        web.setBackgroundColor(Color.TRANSPARENT)
        // A service worker's own requests go to this client, not the view's: the same rule, no files.
        ServiceWorkerController.getInstance().apply {
            serviceWorkerWebSettings.allowFileAccess = false
            serviceWorkerWebSettings.allowContentAccess = false
            setServiceWorkerClient(
                object : ServiceWorkerClient() {
                    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
                        if (HelpPages.allowsRequest(request.url.toString())) null else refused()
                },
            )
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val url = request.url.toString()
            return when (HelpPages.link(url)) {
                // A help page stays inside, as the main page only (the help has no frames).
                HelpLink.INSIDE -> {
                    !request.isForMainFrame
                }

                HelpLink.BROWSER -> {
                    // Only a link the reader tapped, never a page or a redirect sending the reader away by itself.
                    if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) events.openOutside(url)
                    awayFrom(request)
                    true
                }

                HelpLink.DROP -> {
                    awayFrom(request)
                    true
                }
            }
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            if (HelpPages.allowsRequest(request.url.toString())) return null
            // A refused page: say so here, as older web views (Android 10) report no HTTP error for an
            // answer the app gave, and would leave the screen blank. This runs off the main thread.
            if (request.isForMainFrame) view.post { fail() }
            return refused()
        }

        override fun onPageStarted(
            view: WebView,
            url: String?,
            favicon: Bitmap?,
        ) {
            events.started()
        }

        override fun onPageFinished(
            view: WebView,
            url: String?,
        ) {
            events.finished(opened = !failing)
            failing = false
        }

        override fun doUpdateVisitedHistory(
            view: WebView,
            url: String?,
            isReload: Boolean,
        ) {
            events.canGoBack(view.canGoBack())
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (request.isForMainFrame) fail()
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            if (request.isForMainFrame && errorResponse.statusCode >= HTTP_ERROR) fail()
        }

        override fun onReceivedSslError(
            view: WebView,
            handler: SslErrorHandler,
            error: SslError,
        ) {
            // Never proceed past a certificate error.
            handler.cancel()
            fail()
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            // Handled, so the app goes on: the screen replaces this browser with a new one.
            events.gone()
            return true
        }

        /** A redirect of the page being opened, away from the help: that page can't be opened. */
        private fun awayFrom(request: WebResourceRequest) {
            if (!request.isForMainFrame || !request.isRedirect) return
            fail()
            // The cancelled navigation may never finish: end the page here, so the bar stops and Try again works.
            events.finished(opened = false)
            failing = false
        }

        private fun fail() {
            failing = true
            events.failed()
        }
    }

    private companion object {
        const val HTTP_ERROR = 400

        /**
         * Makes [view] without changing the screen's language. On Android 10 to 12 the first web view of a
         * process puts the activity's resources back in the phone's language, so a language chosen in
         * Settings (AppCompat) would be lost from the app's screens; the language is put back.
         */
        @Suppress("DEPRECATION")
        fun <T> keepingLanguage(
            context: Context,
            view: () -> T,
        ): T {
            val before = Configuration(context.resources.configuration)
            val made = view()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && context.resources.configuration.locales != before.locales) {
                context.resources.updateConfiguration(before, context.resources.displayMetrics)
            }
            return made
        }

        /** The answer to a request outside the help: an empty 403. */
        fun refused() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }
}
