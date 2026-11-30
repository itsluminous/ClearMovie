package com.itsluminous.clearmovie.data.voice

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.domain.voice.VoicePackSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test
import java.io.File

/**
 * cm-voice-trim: the app no longer takes Piper's Hindi voices or Hindi HD's voices file, but the
 * repository keeps both, as listed, because released versions download them at their pinned
 * commits. What the app clears on a phone is exactly what those manifests put there.
 */
class RetiredVoicePacksTest {
    private fun repoFile(path: String) = listOf(File("../$path"), File(path)).first { it.exists() }

    private fun manifest(folder: String) = requireNotNull(VoicePackManifest.parse(repoFile("voice-packs/$folder/manifest.json").readText()))

    /** A manifest's files as name, part and bytes, read as plain JSON: this version no longer reads Piper's part. */
    private fun listed(folder: String): List<Triple<String, String, Long>> =
        Json
            .parseToJsonElement(repoFile("voice-packs/$folder/manifest.json").readText())
            .jsonObject
            .getValue("files")
            .jsonArray
            .map { e ->
                val o = e.jsonObject
                Triple(
                    o.getValue("file").jsonPrimitive.content,
                    o.getValue("part").jsonPrimitive.content + " " + o.getValue("sha256").jsonPrimitive.content,
                    o.getValue("bytes").jsonPrimitive.long,
                )
            }

    @Test
    fun `the retired files stay in the repository with the bytes their manifests list`() {
        for ((folder, part) in listOf("piper-hindi-v1" to "voices-piper-hi", "hindi-hd-v1" to VoicePackFile.VOICES_HI_HD)) {
            val (name, _, bytes) = listed(folder).single { it.second.substringBefore(' ') == part }
            val zip = File(repoFile("voice-packs/$folder/manifest.json").parentFile, name)
            assertThat(zip.isFile).isTrue()
            assertThat(zip.length()).isEqualTo(bytes)
            assertThat(File(zip.parentFile, "README.md").isFile).isTrue()
        }
    }

    @Test
    fun `what the app clears is what earlier versions added for them, and nothing the app still takes`() {
        val (piperFile, piperPartSha, _) = listed("piper-hindi-v1").single()
        val (hdFile, hdPartSha, _) = listed("hindi-hd-v1").single { it.second.substringBefore(' ') == VoicePackFile.VOICES_HI_HD }
        val (piperPart, piperSha) = piperPartSha.split(' ')
        val (hdPart, hdSha) = hdPartSha.split(' ')
        assertThat(VoicePackStore.RETIRED.map { it.sha256 }).containsExactly(hdSha, piperSha).inOrder()
        // This version no longer reads Piper's manifest at all.
        assertThat(VoicePackManifest.parse(repoFile("voice-packs/piper-hindi-v1/manifest.json").readText())).isNull()
        assertThat(VoicePackStore.RETIRED.map { it.zip }).containsExactly(hdFile, piperFile).inOrder()
        assertThat(VoicePackStore.RETIRED.map { it.part }).containsExactly(hdPart, piperPart).inOrder()
        assertThat(VoicePackStore.RETIRED.map { it.folder }).containsExactly("tts-hd", "tts-piper").inOrder()
        // The app's own manifests, as it loads them, take none of these files and no folder they used.
        val base = manifest("v1")
        val taken = base + manifest("hindi-hd-v1").withoutRetiredVoices()
        assertThat(taken.files.map { it.file }).containsNoneOf(hdFile, piperFile)
        val used = taken.files.flatMap { VoicePackFile.foldersOf(it.part) }
        assertThat(used).containsNoneOf("tts-hd", "tts-piper")
        // Piper's folder is no longer downloaded from at all.
        assertThat(VoicePackSource.COMMITS.keys).containsExactly("v1", "hindi-hd-v1")
        assertThat(VoicePackSource.url("piper-hindi-v1", piperFile)).isNull()
    }
}
