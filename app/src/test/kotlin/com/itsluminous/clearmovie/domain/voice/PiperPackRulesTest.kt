package com.itsluminous.clearmovie.domain.voice

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Piper's Hindi voices (cm-voice-piper): the repo folder the app takes, its pinned source, and its licence. */
class PiperPackRulesTest {
    private fun repoFile(path: String) = listOf(File("../$path"), File(path)).first { it.exists() }

    private val inRepo get() = repoFile("voice-packs/piper-hindi-v1/manifest.json")
    private val manifest get() = requireNotNull(VoicePackManifest.parse(inRepo.readText()))

    @Test
    fun `Piper's voices are downloaded only from their pinned commit`() {
        val commit = VoicePackSource.COMMITS.getValue("piper-hindi-v1")
        assertThat(commit).matches("[0-9a-f]{40}")
        assertThat(commit).isNotEqualTo(VoicePackSource.COMMITS.getValue("v1"))
        assertThat(commit).isNotEqualTo(VoicePackSource.COMMITS.getValue("hindi-hd-v1"))
        val url = VoicePackSource.url("piper-hindi-v1", "voices-piper-hindi.zip")
        assertThat(url)
            .isEqualTo("https://raw.githubusercontent.com/itsluminous/ClearMovie/$commit/voice-packs/piper-hindi-v1/voices-piper-hindi.zip")
        assertThat(VoicePackSource.allowed(url!!)).isTrue()
        // The same file at another folder's commit, another version's folder, or on another host is refused.
        assertThat(VoicePackSource.allowed(url.replace(commit, VoicePackSource.COMMITS.getValue("v1")))).isFalse()
        assertThat(VoicePackSource.allowed(url.replace("piper-hindi-v1", "piper-hindi-v2"))).isFalse()
        assertThat(VoicePackSource.allowed(url.replace("raw.githubusercontent.com", "huggingface.co"))).isFalse()
        assertThat(VoicePackSource.allowed(url.replace("https://", "http://"))).isFalse()
        assertThat(VoicePackSource.url("piper-hindi-v1", "manifest.json")).isNull()
        assertThat(VoicePackSource.url("piper-hindi-v2", "voices-piper-hindi.zip")).isNull()
        assertThat(VoicePackFile.FOLDER.matches("piper-hindi-v1")).isTrue()
        assertThat(VoicePackFile.FOLDER.matches("piper-v1")).isFalse()
    }

    @Test
    fun `the app takes exactly the Piper pack in its repo folder, its bytes as listed`() {
        val asset =
            listOf(
                File("src/main/assets/voice-pack/manifest-piper-hindi-v1.json"),
                File("app/src/main/assets/voice-pack/manifest-piper-hindi-v1.json"),
            ).first { it.isFile }
        assertThat(asset.readText()).isEqualTo(inRepo.readText())
        val m = manifest
        assertThat(m.folderName).isEqualTo("piper-hindi-v1")
        assertThat(m.files.map { it.part }).containsExactly(VoicePackFile.VOICES_PIPER_HI)
        assertThat(m.piper()).isEqualTo(m.files)
        val folder =
            inRepo.parentFile
                .listFiles()
                .orEmpty()
                .map { it.name }
                .toSet()
        assertThat(folder).isEqualTo(setOf("voices-piper-hindi.zip", "manifest.json", "README.md"))
        val f = m.files.single()
        val zip = File(inRepo.parentFile, f.file)
        assertThat(zip.length()).isEqualTo(f.bytes)
        assertThat(zip.length()).isAtMost(VoicePackFile.MAX_FILE_BYTES)
        val sha = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }
        assertThat(sha).isEqualTo(f.sha256)
        // Every entry inside its own folder, with the licence and the notice, as many and as big as listed.
        ZipFile(zip).use { z ->
            val entries = z.entries().toList().filterNot { it.isDirectory }
            assertThat(entries).hasSize(f.entries)
            assertThat(entries.sumOf { it.size }).isEqualTo(f.unpackedBytes)
            assertThat(entries.all { VoicePackFile.safeEntry(f.part, it.name) }).isTrue()
            val names = entries.map { it.name }
            assertThat(names).containsAtLeast("tts-piper/LICENSE.txt", "tts-piper/NOTICE.txt", "tts-piper/tokens.txt")
            for (model in listOf("hi_IN-pratham-medium", "hi_IN-priyamvada-medium")) assertThat(names).contains("tts-piper/$model.onnx")
            val notice = z.getInputStream(z.getEntry("tts-piper/NOTICE.txt")).bufferedReader().readText()
            assertThat(notice).contains("CC BY-NC-SA 4.0")
            assertThat(notice).contains("non-commercial")
            val licence = z.getInputStream(z.getEntry("tts-piper/LICENSE.txt")).bufferedReader().readText()
            assertThat(licence).startsWith("Attribution-NonCommercial-ShareAlike 4.0 International")
        }
        // With the packs it adds to, as the app loads them: its file is marked with its folder.
        val base = requireNotNull(VoicePackManifest.parse(repoFile("voice-packs/v1/manifest.json").readText()))
        val hd = requireNotNull(VoicePackManifest.parse(repoFile("voice-packs/hindi-hd-v1/manifest.json").readText()))
        val all = base + hd + m
        assertThat(all.piper().map { all.folderOf(it) }).containsExactly("piper-hindi-v1")
        assertThat(all.files.all { it.valid() }).isTrue()
        assertThat(all.fitsPhone(all.piper().single(), "arm64-v8a", HindiModel.SMALL)).isTrue()
        // Piper's file is never part of what a pack voice or a recording's words need.
        assertThat(all.needed("arm64-v8a", SpokenLanguage.HINDI)).doesNotContain(all.piper().single())
    }

    @Test
    fun `the app carries the licence with its attribution, and the pack folder's README names it first`() {
        val licence =
            listOf(
                File("src/main/assets/licenses/CC-BY-NC-SA-4.0-piper-hindi.txt"),
                File("app/src/main/assets/licenses/CC-BY-NC-SA-4.0-piper-hindi.txt"),
            ).first { it.isFile }.readText()
        assertThat(licence).contains("PravalX")
        assertThat(licence).contains("rhasspy/piper-voices")
        assertThat(licence).contains("k2-fsa")
        assertThat(licence).contains("Attribution-NonCommercial-ShareAlike 4.0 International Public License")
        val readme = repoFile("voice-packs/piper-hindi-v1/README.md").readText()
        assertThat(readme.substringBefore("## Files")).contains("non-commercial use only")
        assertThat(readme).contains("CC BY-NC-SA 4.0")
        assertThat(readme).contains(manifest.files.single().sha256)
    }

    /** Piper's phoneme symbols, from the tokens.txt in the repo's zip. */
    private val piperTokens: Set<String> by lazy {
        ZipFile(File(inRepo.parentFile, "voices-piper-hindi.zip")).use { z ->
            z
                .getInputStream(z.getEntry("tts-piper/tokens.txt"))
                .bufferedReader()
                .readLines()
                .mapNotNull { l -> l.substringBeforeLast(' ', "").takeIf { it.isNotEmpty() } }
                .toSet()
        }
    }

    private fun missingFrom(phonemes: String): Set<String> =
        phonemes
            .codePoints()
            .toArray()
            .map { String(Character.toChars(it)) }
            .filter { it != " " && it !in piperTokens }
            .toSet()

    @Test
    fun `every Hindi letter's phonemes are in Piper's symbols, affricates and dental marks kept`() {
        val letters = ('\u0905'..'\u0914') + ('\u0915'..'\u0939')
        val signs = ('\u093E'..'\u094C')
        val words =
            letters.map { it.toString() } + signs.map { "क$it" } +
                listOf("कं", "काँ", "कः", "क़", "ख़", "ग़", "ज़", "फ़", "ड़", "ढ़", "क्ष", "त्र", "ज्ञ", "श्र")
        for (w in words) {
            val ph = PiperPhonemes.forEngine(HindiPhonemes.word(w))
            assertWithMessage(w).that(missingFrom(ph)).isEmpty()
        }
        val phonemizer = Phonemizer({ null }, piperTokens, PiperPhonemes::forEngine)
        val ph = phonemizer.hindi("चाय, जल्दी, छत, झील, थाली, धन, हम। भाई॥ अंत").phonemes
        assertThat(ph).contains("tʃaːj")
        assertThat(ph).contains("dʒ")
        assertThat(ph).contains("tʃʰ")
        assertThat(ph).contains("t\u032A")
        assertThat(ph).contains("ɦ")
        assertThat(ph).doesNotContain("ʧ")
        assertThat(ph).doesNotContain("ʤ")
        // A long nasal vowel is written as espeak writes it: the nasal mark, then the length mark.
        val nasal = phonemizer.hindi("में हैं नहीं").phonemes
        assertThat(nasal).contains("e\u0303\u02D0")
        assertThat(nasal).doesNotContain("\u02D0\u0303")
        // The danda and double danda end sentences.
        assertThat(ph.count { it == '.' }).isEqualTo(2)
        // Kokoro's own symbols for the same words are unchanged.
        assertThat(Phonemizer({ null }, setOf("ʧ", "a", "ː", "j")).hindi("चाय").phonemes).isEqualTo("ʧaːj")
    }

    @Test
    fun `English words in Hindi text keep every sound in Piper's symbols, by the pack's dictionary or by rule`() {
        for (w in listOf("Diwali", "party", "welcome", "Priya", "Arjun", "birthday", "Rohit", "Chennai", "Mumbai", "house", "joy")) {
            assertWithMessage(w).that(missingFrom(PiperPhonemes.forEngine(EnglishRules.of(w)))).isEmpty()
        }
        // Every symbol the rules can write, not only these words'.
        for (sym in EnglishRules.symbols) assertWithMessage(sym).that(missingFrom(PiperPhonemes.forEngine(sym))).isEmpty()
        // Every symbol of the pack's English dictionary (Kokoro's), once in Piper's.
        val lexicon =
            ZipFile(repoFile("voice-packs/v1/voices.zip")).use { z ->
                z.getInputStream(z.getEntry("tts/lexicon-gb-en.txt")).bufferedReader().readLines()
            }
        val symbols = lexicon.flatMap { l -> l.substringAfter(' ', "").replace(" ", "").map { it.toString() } }.toSet()
        assertThat(missingFrom(PiperPhonemes.forEngine(symbols.joinToString("")))).isEmpty()
        val phonemizer = Phonemizer({ if (it == "party") "pˈɑːti" else null }, piperTokens, PiperPhonemes::forEngine)
        val r = phonemizer.hindi("आज की Diwali party है।")
        assertThat(r.byRule).containsExactly("Diwali")
        assertThat(r.phonemes).contains("pˈɑːti")
    }
}
