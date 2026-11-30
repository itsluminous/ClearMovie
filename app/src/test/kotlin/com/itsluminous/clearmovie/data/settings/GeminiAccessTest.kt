package com.itsluminous.clearmovie.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.voice.GeminiKeyStore
import com.itsluminous.clearmovie.data.voice.SecretCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Gemini voices' agreement and key (cm-voice-gemini): off until the user agrees, the key sealed (never
 * in plain text in its file), shown back by its last four characters only, and removable.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GeminiAccessTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = "test-not-a-real-key-0123456789abcdWXYZ"

    /** AES-GCM with a key made here, in place of the Android Keystore (which a JVM test has not got). */
    class SoftwareCipher : SecretCipher {
        var secret: SecretKey? = null
        var forgotten = 0

        override fun seal(plain: ByteArray): ByteArray {
            val k =
                secret ?: KeyGenerator
                    .getInstance("AES")
                    .apply { init(256) }
                    .generateKey()
                    .also { secret = it }
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
            return c.iv + c.doFinal(plain)
        }

        override fun open(sealed: ByteArray): ByteArray? =
            runCatching {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, secret ?: return null, GCMParameterSpec(128, sealed, 0, 12))
                c.doFinal(sealed, 12, sealed.size - 12)
            }.getOrNull()

        override fun forget() {
            secret = null
            forgotten++
        }
    }

    private val file: File by lazy { File(tmp.root, "no_backup/gemini/key") }
    private val cipher = SoftwareCipher()
    private val keys by lazy { GeminiKeyStore(file, cipher) }

    @Test
    fun `the key is sealed in its file, read back, and removed with the key that sealed it`() {
        assertThat(keys.get()).isNull()
        assertThat(keys.save(key)).isTrue()
        assertThat(file.isFile).isTrue()
        // Never in plain text: not the key, nor any long part of it.
        val bytes = file.readBytes()
        assertThat(String(bytes, Charsets.ISO_8859_1)).doesNotContain(key.substring(4, 16))
        assertThat(keys.get()).isEqualTo(key)
        // Another key takes its place.
        assertThat(keys.save(key.reversed())).isTrue()
        assertThat(keys.get()).isEqualTo(key.reversed())
        keys.remove()
        assertThat(file.exists()).isFalse()
        assertThat(cipher.forgotten).isEqualTo(1)
        assertThat(keys.get()).isNull()
    }

    @Test
    fun `what cannot be a key is not saved, and a file that cannot be opened reads as no key`() {
        assertThat(keys.save("short")).isFalse()
        assertThat(keys.save("$key\nX-Evil: 1")).isFalse()
        assertThat(file.exists()).isFalse()
        assertThat(keys.save(key)).isTrue()
        // Changed bytes, or a Keystore key gone (a restored backup elsewhere): no key, never a wrong one.
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        assertThat(keys.get()).isNull()
        assertThat(keys.save(key)).isTrue()
        cipher.secret = null
        assertThat(keys.get()).isNull()
    }

    private fun dataStore(scope: CoroutineScope): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "settings.preferences_pb") }

    @Test
    fun `off until agreed, the key only while on, and its end the only part shown`() =
        runTest {
            val io = UnconfinedTestDispatcher(testScheduler)
            val access = StoredGeminiAccess(dataStore(backgroundScope), keys, io, backgroundScope)
            assertThat(access.state.filterNotNull().first()).isEqualTo(GeminiState(on = false, keyEnd = null))
            assertThat(access.saveKey("  $key  ")).isTrue()
            assertThat(access.state.filterNotNull().first { it.keyEnd != null }).isEqualTo(GeminiState(on = false, keyEnd = "WXYZ"))
            // Saved but not agreed to: the key is not handed out, so nothing can be sent.
            assertThat(access.key()).isNull()
            access.agree()
            val on = access.state.filterNotNull().first { it.on }
            assertThat(on.ready).isTrue()
            assertThat(access.key()).isEqualTo(key)
            access.turnOff()
            assertThat(
                access.state
                    .filterNotNull()
                    .first { !it.on }
                    .keyEnd,
            ).isEqualTo("WXYZ")
            assertThat(access.key()).isNull()
            access.agree()
            access.removeKey()
            val removed = access.state.filterNotNull().first { it.keyEnd == null }
            assertThat(removed.on).isTrue()
            assertThat(removed.ready).isFalse()
            assertThat(access.key()).isNull()
            assertThat(file.exists()).isFalse()
            assertThat(access.saveKey("not a key")).isFalse()
        }

    @Test
    fun `a key saved before is known at the next launch, by its end`() =
        runTest {
            assertThat(keys.save(key)).isTrue()
            val access = StoredGeminiAccess(dataStore(backgroundScope), keys, UnconfinedTestDispatcher(testScheduler), backgroundScope)
            assertThat(
                access.state
                    .filterNotNull()
                    .first()
                    .keyEnd,
            ).isEqualTo("WXYZ")
        }
}
