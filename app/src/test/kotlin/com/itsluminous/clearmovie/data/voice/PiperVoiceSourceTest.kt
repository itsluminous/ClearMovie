package com.itsluminous.clearmovie.data.voice

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.PiperVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Piper's Hindi voices (cm-voice-piper): an add-on of the voice pack that its own voices need, with
 * the engine but without the pack's voices file; removed on its own; offered as a voice source.
 */
class PiperVoiceSourceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, body) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val bytes = mutableMapOf<String, ByteArray>()

    private fun file(
        name: String,
        part: String,
        vararg entries: Pair<String, String>,
        abi: String? = null,
    ): VoicePackFile {
        val b = zip(*entries)
        bytes[name] = b
        return VoicePackFile(name, part, b.size.toLong(), entries.sumOf { it.second.length.toLong() }, entries.size, sha(b), abi)
    }

    private val voices = file("voices.zip", VoicePackFile.VOICES, "tts/voices.bin" to "six", "tts/tokens.txt" to "a 1")
    private val engine = file("engine-x86_64.zip", VoicePackFile.ENGINE, "lib/x86_64/libvosk.so" to "elf", abi = "x86_64")
    private val hindi = file("speech-hindi.zip", VoicePackFile.SPEECH_HI, "asr/hi/am/final.mdl" to "small")
    private val piper =
        file(
            "voices-piper-hindi.zip",
            VoicePackFile.VOICES_PIPER_HI,
            "tts-piper/hi_IN-pratham-medium.onnx" to "male model",
            "tts-piper/hi_IN-priyamvada-medium.onnx" to "female model",
            "tts-piper/tokens.txt" to "a 1",
            "tts-piper/LICENSE.txt" to "CC BY-NC-SA 4.0",
        )
    private val base = VoicePackManifest(VoicePackManifest.NAME, 1, listOf(voices, engine, hindi))
    private val addOn = VoicePackManifest(VoicePackManifest.NAME, 1, listOf(piper), folder = "piper-hindi-v1")
    private val manifest = base + addOn

    private fun store() = VoicePackStore(tmp.root, manifest, "x86_64") { Long.MAX_VALUE }

    private fun listed(f: VoicePackFile) = manifest.files.first { it.file == f.file }

    private var written = 0

    private fun add(
        s: VoicePackStore,
        vararg fs: VoicePackFile,
    ) = fs.forEach { f ->
        val download = File(tmp.newFolder("dl-${written++}"), f.file).also { it.writeBytes(bytes.getValue(f.file)) }
        assertThat(s.addDownloaded(listed(f), listOf(download)).added).hasSize(1)
    }

    @Test
    fun `a Piper voice needs the engine and its own file, never the pack's voices file`() {
        val s = store()
        assertThat(s.missing(null, PiperVoice.HINDI_MALE).map { it.file }).containsExactly(engine.file, piper.file)
        assertThat(s.piperMissing().map { it.file }).containsExactly(engine.file, piper.file)
        // A recording's words in Hindi also need the Hindi recognizer.
        assertThat(s.missing(SpokenLanguage.HINDI, PiperVoice.HINDI_FEMALE).map { it.file })
            .containsExactly(engine.file, hindi.file, piper.file)
        // The pack's own voices and the phone's never ask for Piper's file.
        assertThat(s.missing(null, VoiceChoice.INDIAN_MALE).map { it.file }).containsExactly(voices.file, engine.file)
        val phone = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local")
        assertThat(s.missing(null, phone)).isEmpty()
        assertThat(s.missing(SpokenLanguage.HINDI, phone).map { it.file }).containsExactly(engine.file, hindi.file)
        assertThat(s.piperReady()).isFalse()
        assertThat(s.piperBytes()).isEqualTo(0)
    }

    @Test
    fun `once added it is ready and counted, and its own Remove leaves the rest of the pack`() {
        val s = store()
        add(s, engine, piper, voices)
        assertThat(s.missing(null, PiperVoice.HINDI_MALE)).isEmpty()
        assertThat(s.piperMissing()).isEmpty()
        assertThat(s.piperReady()).isTrue()
        assertThat(s.voicesAdded()).isTrue()
        assertThat(s.piperBytes()).isEqualTo(piper.unpackedBytes)
        assertThat(File(s.piperDir, "hi_IN-pratham-medium.onnx").readText()).isEqualTo("male model")
        assertThat(File(s.piperDir, "LICENSE.txt").isFile).isTrue()
        s.removePiper()
        assertThat(s.piperReady()).isFalse()
        assertThat(s.piperDir.exists()).isFalse()
        assertThat(s.piperBytes()).isEqualTo(0)
        assertThat(s.isAdded(listed(engine))).isTrue()
        assertThat(s.isAdded(listed(voices))).isTrue()
        assertThat(s.missing(null, PiperVoice.HINDI_MALE).map { it.file }).containsExactly(piper.file)
        // The whole pack's Remove takes Piper's voices too.
        add(s, piper)
        s.remove()
        assertThat(s.piperReady()).isFalse()
    }

    @Test
    fun `a pack without Piper's add-on asks for nothing more for a Piper voice than the engine`() {
        val s = VoicePackStore(tmp.root, base, "x86_64") { Long.MAX_VALUE }
        assertThat(s.missing(null, PiperVoice.HINDI_MALE).map { it.file }).containsExactly(engine.file)
        s.removePiper()
        assertThat(s.piperBytes()).isEqualTo(0)
    }

    /** Voice tools that record what they are asked to speak. */
    private class Tools(
        override val manifest: VoicePackManifest?,
        override val supported: Boolean = true,
        override val engineWorks: Boolean? = null,
    ) : VoiceTools {
        val spoken = mutableListOf<VoiceChoice>()

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ) = emptyList<VoicePackFile>()

        override fun addPackFiles(
            sources: List<() -> InputStream?>,
            progress: (Float) -> Unit,
        ) = PackAddResult(emptyList(), 0)

        override fun packBytes() = 0L

        override fun removePack() = Unit

        override fun recognize(
            projectId: ProjectId,
            media: MediaRef.Copied,
            language: SpokenLanguage,
            progress: (Float) -> Unit,
        ): List<VoicePhrase> = emptyList()

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice {
            spoken += voice
            return SpokenVoice(MediaRef.Copied("voice-abc.m4a"), phrases, 1_000, emptyList())
        }
    }

    @Test
    fun `the source offers both voices wherever the pack runs and lists them, added or not`() {
        assertThat(PiperVoiceSource(Tools(manifest)).voices()).containsExactly(PiperVoice.HINDI_MALE, PiperVoice.HINDI_FEMALE).inOrder()
        assertThat(PiperVoiceSource(Tools(manifest, engineWorks = true)).voices()).hasSize(2)
        assertThat(PiperVoiceSource(Tools(manifest)).kind).isEqualTo(VoiceChoice.Source.PIPER)
        // Not where the pack cannot run, its engine did not load, or this version's pack has no Piper voices.
        assertThat(PiperVoiceSource(Tools(manifest, supported = false)).voices()).isEmpty()
        assertThat(PiperVoiceSource(Tools(manifest, engineWorks = false)).voices()).isEmpty()
        assertThat(PiperVoiceSource(Tools(base)).voices()).isEmpty()
        assertThat(PiperVoiceSource(Tools(null)).voices()).isEmpty()
        assertThat(PiperVoiceSource(VoiceTools.NONE).voices()).isEmpty()
    }

    @Test
    fun `the source has the pack's tools speak a Piper voice, and refuses any other`() {
        val tools = Tools(manifest)
        val source = PiperVoiceSource(tools)
        val phrases = listOf(VoicePhrase(0, "नमस्ते"))
        val made = source.speak(ProjectId("p"), phrases, PiperVoice.HINDI_FEMALE, SpokenLanguage.HINDI, null) {}
        assertThat(made.phrases).isEqualTo(phrases)
        assertThat(tools.spoken).containsExactly(PiperVoice.HINDI_FEMALE)
        assertThrows(IllegalArgumentException::class.java) {
            source.speak(ProjectId("p"), phrases, VoiceChoice.INDIAN_MALE, SpokenLanguage.HINDI, null) {}
        }
        assertThat(tools.spoken).hasSize(1)
    }

    @Test
    fun `a phrase is spoken a sentence at a time, a long sentence in parts cut at a space`() {
        assertThat(VoiceEngine.PiperSpeaker.sentences("ab cd. ef gh! ij?  kl"))
            .containsExactly(listOf("ab cd."), listOf("ef gh!"), listOf("ij?"), listOf("kl"))
            .inOrder()
        assertThat(VoiceEngine.PiperSpeaker.sentences("  . ")).isEmpty()
        assertThat(VoiceEngine.PiperSpeaker.sentences("   ")).isEmpty()
        val long = (1..300).joinToString(" ") { "ab" }
        // One sentence (no pause inside it), said in parts of at most the engine's call size.
        val parts = VoiceEngine.PiperSpeaker.sentences("$long.").single()
        assertThat(parts.size).isGreaterThan(1)
        assertThat(parts.all { it.codePointCount(0, it.length) <= VoiceEngine.MAX_TOKENS }).isTrue()
        assertThat(parts.joinToString(" ")).isEqualTo("$long.")
    }
}
