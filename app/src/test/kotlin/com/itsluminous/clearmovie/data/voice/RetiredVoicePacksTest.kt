package com.itsluminous.clearmovie.data.voice

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.domain.voice.VoicePackSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

/**
 * cm-voice-trim: the app no longer takes Piper's Hindi voices or Hindi HD's voices file. Neither is
 * in the repository's folders any more; released versions reach both at their pinned commits
 * (`piper-hindi-v1` at a15b8fb9619ac28350c038c4bebd48b55ee1e354, `hindi-hd-v1` at
 * 4ffa7dae44bf6bac7af2e2928dbdeb78abf596f0). What the app clears on a phone is exactly what those
 * versions put there, as their manifests listed it.
 */
class RetiredVoicePacksTest {
    /** The app's own copy of a manifest, in its assets, as it loads it. */
    private fun asset(path: String): VoicePackManifest {
        val file = listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path")).first { it.isFile }
        return requireNotNull(VoicePackManifest.parse(file.readText()))
    }

    @Test
    fun `what the app clears is a snapshot of what earlier versions added for them`() {
        // The values copied from the manifests at the pinned commits above, which this tree no longer
        // holds: a change here must be checked against those commits.
        assertThat(VoicePackStore.RETIRED)
            .containsExactly(
                VoicePackStore.Retired(
                    "voices-hindi-hd.zip",
                    "voices-hi-hd",
                    "6d865fc775cb9210c23151f706d6c94afbf7adad4a631b9b619408824e8050ae",
                    "tts-hd",
                ),
                VoicePackStore.Retired(
                    "voices-piper-hindi.zip",
                    "voices-piper-hi",
                    "deb203998c271c426c4a737e8750bebbd86cc366982736b243401a486b26cec3",
                    "tts-piper",
                ),
            ).inOrder()
        // Hindi HD's voices file unpacked into the folder its part names.
        assertThat(VoicePackStore.RETIRED.first().part).isEqualTo(VoicePackFile.VOICES_HI_HD)
        assertThat(VoicePackFile.folderOf(VoicePackFile.VOICES_HI_HD)).isEqualTo(VoicePackStore.RETIRED.first().folder)
        // Piper's entry agrees with the copy of its pinned manifest below, read as plain JSON.
        val piperListed =
            Json
                .parseToJsonElement(PIPER_MANIFEST)
                .jsonObject
                .getValue("files")
                .jsonArray
                .single()
                .jsonObject
        val piper = VoicePackStore.RETIRED.last()
        assertThat(listOf("file", "part", "sha256").map { piperListed.getValue(it).jsonPrimitive.content })
            .containsExactly(piper.zip, piper.part, piper.sha256)
            .inOrder()
        // This version no longer reads Piper's manifest at all (its folder name alone refuses it).
        assertThat(VoicePackManifest.parse(PIPER_MANIFEST)).isNull()
        // Its part is refused on its own, not only its folder: the same file as a known part is valid.
        val piperFile = VoicePackFile(piper.zip, piper.part, 26_816_834, 37_175_008, 7, piper.sha256)
        assertThat(piperFile.valid()).isFalse()
        assertThat(piperFile.copy(part = VoicePackFile.VOICES).valid()).isTrue()
    }

    @Test
    fun `the app takes none of them and no folder they used, and never downloads from Piper's folder`() {
        val retiredFiles = VoicePackStore.RETIRED.map { it.zip }
        val hindiHd = asset(VoicePackStore.HINDI_HD_MANIFEST_ASSET)
        val taken = asset(VoicePackStore.MANIFEST_ASSET) + hindiHd.withoutRetiredVoices()
        assertThat(taken.files.map { it.file }).containsNoneIn(retiredFiles)
        assertThat(taken.files.flatMap { VoicePackFile.foldersOf(it.part) }).containsNoneIn(VoicePackStore.RETIRED.map { it.folder })
        // Hindi HD's manifest no longer lists its voices file at all, by name, part or SHA-256.
        assertThat(hindiHd.files.map { it.file }).containsNoneIn(retiredFiles)
        assertThat(hindiHd.files.map { it.part }).doesNotContain(VoicePackFile.VOICES_HI_HD)
        val shas = taken.files.flatMap { f -> listOf(f.sha256) + f.pieces.map { it.sha256 } }
        assertThat(shas).containsNoneIn(VoicePackStore.RETIRED.map { it.sha256 })
        // Piper's folder is no longer downloaded from at all.
        assertThat(VoicePackSource.COMMITS.keys).containsExactly("v1", "hindi-hd-v1")
        assertThat(VoicePackSource.url("piper-hindi-v1", "voices-piper-hindi.zip")).isNull()
    }

    private companion object {
        /** The contents of `voice-packs/piper-hindi-v1/manifest.json` at a15b8fb9619ac28350c038c4bebd48b55ee1e354, as compact JSON. */
        const val PIPER_MANIFEST =
            """{"pack":"clearmovie-voice-pack","version":1,"folder":"piper-hindi-v1","files":[{"file":"voices-piper-hindi.zip",""" +
                """"part":"voices-piper-hi","bytes":26816834,"unpackedBytes":37175008,"entries":7,""" +
                """"sha256":"deb203998c271c426c4a737e8750bebbd86cc366982736b243401a486b26cec3"}]}"""
    }
}
