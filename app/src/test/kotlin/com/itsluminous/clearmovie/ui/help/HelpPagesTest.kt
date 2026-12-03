package com.itsluminous.clearmovie.ui.help

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.testing.SourceTree
import com.itsluminous.clearmovie.testing.StringXml
import org.junit.Test
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * The in-app help's address rules (cm-tut-in-app-help): the address the help
 * screen opens carries only a language the help is written in and one of its
 * pages, and only the help's own files count as the help.
 */
class HelpPagesTest {
    private val root = "https://itsluminous.github.io/ClearMovie/help/"

    @Test
    fun `the help's languages are the app's`() {
        val tags =
            StringXml
                .entries(File(SourceTree.resDir, "values/strings_notranslate.xml"))
                .single { it.name == "supported_language_tags" }
                .values
        assertThat(HelpPages.LANGUAGES).containsExactlyElementsIn(tags).inOrder()
    }

    @Test
    fun `the start address is a help page in a known language`() {
        for (page in HelpPage.entries) {
            for (lang in HelpPages.LANGUAGES) {
                val url = HelpPages.startUrl(page, lang)
                assertThat(url).isEqualTo("$root${page.file}?lang=$lang&app=1")
                assertThat(HelpPages.isHelp(url)).isTrue()
                assertThat(HelpPages.link(url)).isEqualTo(HelpLink.INSIDE)
                assertThat(URI(url).rawQuery).isEqualTo("lang=$lang&app=1")
            }
        }
        assertThat(HelpPage.CONTENTS.file).isEqualTo("index.html")
        assertThat(HelpPage.EDITOR.file).isEqualTo("arrange.html")
    }

    @Test
    fun `an unknown language or anything put in its place becomes English`() {
        for (other in listOf("fr", "", "HI", "hi-IN", "en&x=1", "hi#top", "en?lang=hi", "../index", "hi-Latn-IN")) {
            assertWithMessage(other).that(HelpPages.startUrl(HelpPage.CONTENTS, other)).isEqualTo("${root}index.html?lang=en&app=1")
        }
    }

    @Test
    fun `the help's language follows the language the app shows`() {
        assertThat(HelpPages.language(Locale.forLanguageTag("en"))).isEqualTo("en")
        assertThat(HelpPages.language(Locale.forLanguageTag("en-IN"))).isEqualTo("en")
        assertThat(HelpPages.language(Locale.forLanguageTag("hi"))).isEqualTo("hi")
        assertThat(HelpPages.language(Locale.forLanguageTag("hi-IN"))).isEqualTo("hi")
        assertThat(HelpPages.language(Locale.forLanguageTag("hi-Latn"))).isEqualTo("hi-Latn")
        assertThat(HelpPages.language(Locale.forLanguageTag("hi-Latn-IN"))).isEqualTo("hi-Latn")
        // Languages the app has no strings for show English, and so does the help.
        assertThat(HelpPages.language(Locale.forLanguageTag("fr-FR"))).isEqualTo("en")
        assertThat(HelpPages.language(null)).isEqualTo("en")
    }

    @Test
    fun `a page name from the route opens that page, anything else the contents`() {
        assertThat(HelpPage.named("EDITOR")).isEqualTo(HelpPage.EDITOR)
        assertThat(HelpPage.named("CONTENTS")).isEqualTo(HelpPage.CONTENTS)
        assertThat(HelpPage.named("../x")).isEqualTo(HelpPage.CONTENTS)
        assertThat(HelpPage.named(null)).isEqualTo(HelpPage.CONTENTS)
    }

    @Test
    fun `the help's own files are the help`() {
        for (url in listOf(
            root,
            "${root}index.html",
            "${root}save.html#share-on-whatsapp",
            "${root}index.html?hl=hi-Latn",
            "${root}arrange.html?app=1&hl=hi#trim-video",
            "${root}assets/help.css",
            "${root}assets/help.js",
            "${root}img/hi-Latn/save-video-done.webp",
            "${root}search-hi.json",
        )) {
            assertWithMessage(url).that(HelpPages.isHelp(url)).isTrue()
            assertWithMessage(url).that(HelpPages.allowsRequest(url)).isTrue()
        }
    }

    @Test
    fun `nothing outside the help's folder on its host over https is the help`() {
        for (url in listOf(
            // Plain http, other schemes.
            "http://itsluminous.github.io/ClearMovie/help/index.html",
            "HTTPS://itsluminous.github.io/ClearMovie/help/index.html",
            "javascript:alert(1)",
            "intent://itsluminous.github.io/ClearMovie/help/#Intent;scheme=https;end",
            "file:///android_asset/index.html",
            "content://com.itsluminous.ClearMovie.files/x",
            "data:text/html,<p>hi</p>",
            "blob:https://itsluminous.github.io/1234",
            "about:blank",
            "//itsluminous.github.io/ClearMovie/help/",
            "/ClearMovie/help/index.html",
            // Other hosts, look-alikes, subdomains, a user name or a port.
            "https://github.io/ClearMovie/help/",
            "https://evil.itsluminous.github.io/ClearMovie/help/",
            "https://itsluminous.github.io.evil.com/ClearMovie/help/",
            "https://itsluminous.github.io@evil.com/ClearMovie/help/",
            "https://evil.com@itsluminous.github.io/ClearMovie/help/",
            "https://itsluminous.github.io:8443/ClearMovie/help/",
            "https://itsluminous.github.io:443/ClearMovie/help/",
            "https://ITSLUMINOUS.GITHUB.IO/ClearMovie/help/",
            "https://other.github.io/ClearMovie/help/",
            // Other paths on the same host.
            "https://itsluminous.github.io/",
            "https://itsluminous.github.io/ClearMovie/",
            "https://itsluminous.github.io/ClearMovie/index.html",
            "https://itsluminous.github.io/ClearMovie/help",
            "https://itsluminous.github.io/ClearMovie/helpx/index.html",
            "https://itsluminous.github.io/clearmovie/help/index.html",
            "https://itsluminous.github.io/ClearMovie/help/../index.html",
            "https://itsluminous.github.io/ClearMovie/help/./index.html",
            "https://itsluminous.github.io/ClearMovie/help/%2e%2e/index.html",
            "https://itsluminous.github.io/ClearMovie/help/%2E%2E%2Fsecret",
            "https://itsluminous.github.io/ClearMovie/help/a%2Fb",
            "https://itsluminous.github.io/ClearMovie/help//evil.com/x",
            "https://itsluminous.github.io/ClearMovie/help/.git/config",
            "https://itsluminous.github.io/ClearMovie/help/a\\b",
            "https://itsluminous.github.io/ClearMovie/help/ index.html",
            "https://itsluminous.github.io/OtherRepo/ClearMovie/help/",
            "",
            "not a url",
            null,
        )) {
            assertWithMessage("$url").that(HelpPages.isHelp(url)).isFalse()
            assertWithMessage("$url").that(HelpPages.allowsRequest(url)).isFalse()
            assertWithMessage("$url").that(HelpPages.link(url)).isNotEqualTo(HelpLink.INSIDE)
        }
    }

    @Test
    fun `other https pages open in the browser and everything else is dropped`() {
        for (url in listOf(
            "https://github.com/itsluminous/ClearMovie/releases",
            "https://itsluminous.github.io/ClearMovie/",
            "https://evil.itsluminous.github.io/ClearMovie/help/",
            "https://aistudio.google.com/apikey",
        )) {
            assertWithMessage(url).that(HelpPages.link(url)).isEqualTo(HelpLink.BROWSER)
        }
        for (url in listOf(
            "http://github.com/",
            "javascript:alert(document.cookie)",
            "JavaScript:alert(1)",
            "intent://scan/#Intent;scheme=zxing;package=com.google.zxing.client.android;end",
            "market://details?id=x",
            "tel:123",
            "mailto:a@b.c",
            "sms:123",
            "file:///sdcard/x",
            "content://x/y",
            "data:text/html,x",
            "https://user@evil.com/",
            "https:evil.com",
            "https:///nohost",
            "",
            null,
        )) {
            assertWithMessage("$url").that(HelpPages.link(url)).isEqualTo(HelpLink.DROP)
        }
    }
}
