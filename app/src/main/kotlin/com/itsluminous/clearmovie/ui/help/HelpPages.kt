package com.itsluminous.clearmovie.ui.help

import com.itsluminous.clearmovie.ui.settings.matchSupportedTag
import java.net.URI
import java.util.Locale

/** The help page a screen opens (cm-tut-in-app-help). */
enum class HelpPage(
    val file: String,
) {
    /** The contents page, from Home's "?". */
    CONTENTS("index.html"),

    /** "Arrange your photos and videos", the editor's own chapter, from the editor's More options. */
    EDITOR("arrange.html"),
    ;

    companion object {
        /** The page named [name] (a route argument); the contents page for anything else. */
        fun named(name: String?): HelpPage = entries.firstOrNull { it.name == name } ?: CONTENTS
    }
}

/** What the help screen does with an address a page asks for. */
enum class HelpLink {
    /** One of the help's own pages: it opens inside the help screen. */
    INSIDE,

    /** Another https web page: it opens in the phone's browser, when the reader tapped it. */
    BROWSER,

    /** Anything else (http, intent:, javascript:, file:, content:, data: and the rest): nothing happens. */
    DROP,
}

/**
 * Where the in-app help lives and which addresses belong to it. The help is
 * the website's (help/README.md), on GitHub Pages under [ROOT], and this is
 * the one place in the app that names that address. [HelpBrowser] opens
 * [startUrl] and lets the help reach nothing outside [isHelp], because a web
 * page does not obey the network security config's trust anchors.
 *
 * Pure Kotlin, so the rules are unit tested (HelpPagesTest).
 */
object HelpPages {
    /** The help's host, also trusted on its own in the network security config. */
    const val HOST = "itsluminous.github.io"

    /** The folder the help's pages and their files are in. */
    const val PATH = "/ClearMovie/help/"

    /** The help's one web address. */
    const val ROOT = "https://$HOST$PATH"

    /** The languages the help is written in, the same tags as the app's (supported_language_tags). */
    val LANGUAGES = listOf("en", "hi", "hi-Latn")

    /** The help's language for a language it is not written in, as the app's strings fall back to English. */
    const val DEFAULT_LANGUAGE = "en"

    /** One path segment: letters, digits, '_', '-' and '.', never starting with '.' (so no '.', '..' or hidden file), no '%'. */
    private val helpPath = Regex("""^${Regex.escape(PATH)}([A-Za-z0-9_-][A-Za-z0-9._-]*/)*([A-Za-z0-9_-][A-Za-z0-9._-]*)?$""")

    /** The help's language for the app's [locale] (the language its screens show): one of [LANGUAGES]. */
    fun language(locale: Locale?): String = matchSupportedTag(locale, LANGUAGES) ?: DEFAULT_LANGUAGE

    /**
     * The address the help screen opens: [page] in [language], which the help then shows, with app=1 so the page
     * leaves out what the screen's own top bar already shows (help/site/lang.js).
     */
    fun startUrl(
        page: HelpPage,
        language: String,
    ): String {
        val lang = language.takeIf { it in LANGUAGES } ?: DEFAULT_LANGUAGE
        return "$ROOT${page.file}?lang=$lang&app=1"
    }

    /**
     * Whether [url] is one of the help's own files: https, exactly [HOST] (no user name, no port), and a
     * plain path inside [PATH], with any query or fragment.
     */
    fun isHelp(url: String?): Boolean {
        val uri = parse(url) ?: return false
        return uri.scheme == "https" && uri.rawAuthority == HOST && uri.rawPath?.let(helpPath::matches) == true
    }

    /** What to do with a page's link to [url]. */
    fun link(url: String?): HelpLink {
        if (isHelp(url)) return HelpLink.INSIDE
        val uri = parse(url) ?: return HelpLink.DROP
        val web = uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null
        return if (web) HelpLink.BROWSER else HelpLink.DROP
    }

    /** Whether the help screen lets a page load [url]: only the help's own files. */
    fun allowsRequest(url: String?): Boolean = isHelp(url)

    /** [url] read as an address; null for text that is not one (URI refuses spaces, backslashes and the like). */
    private fun parse(url: String?): URI? = url?.let { runCatching { URI(it) }.getOrNull() }
}
