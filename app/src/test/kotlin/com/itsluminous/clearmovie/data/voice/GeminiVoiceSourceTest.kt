package com.itsluminous.clearmovie.data.voice

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.settings.GeminiAccess
import com.itsluminous.clearmovie.data.settings.GeminiState
import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * Gemini's voices as a source (cm-voice-gemini), against a fake server: offered only once agreed
 * to with a key saved, nothing sent otherwise, a voice item in as few requests as fit
 * (cm-gemini-rate-limit), a rate limit waited out, and Stop or turning them off sending nothing more.
 */
@RunWith(RobolectricTestRunner::class)
class GeminiVoiceSourceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = "test-not-a-real-key-0123456789abcdWXYZ"

    private class FakeAccess(
        state: GeminiState?,
        private val key: String,
    ) : GeminiAccess {
        val flow = MutableStateFlow(state)
        override val state: StateFlow<GeminiState?> = flow

        override fun key(): String? = if (flow.value?.ready == true) key else null

        override suspend fun agree() {
            flow.value = flow.value?.copy(on = true)
        }

        override suspend fun turnOff() {
            flow.value = flow.value?.copy(on = false)
        }

        override suspend fun saveKey(key: String) = true

        override suspend fun removeKey() {
            flow.value = flow.value?.copy(keyEnd = null)
        }
    }

    private val files by lazy { AppFiles(tmp.newFolder("files"), tmp.newFolder("cache")) }
    private val recordings by lazy { VoiceRecordings(files, { error("no microphone in this test") }, { false }) }
    private val waits = mutableListOf<Long>()

    private fun source(
        access: GeminiAccess,
        server: FakeGeminiServer,
    ) = GeminiVoiceSource(access, { GeminiSpeech { server.open(it) } }, recordings, pause = { waits += it }, jitter = { 0 })

    /** A server that says each request as a voice would, its phrases apart (no limits). */
    private fun speaking() = GeminiFreeTier(perMinute = 1_000, perDay = 1_000).server

    private val ready = GeminiState(on = true, keyEnd = "WXYZ")
    private val words = listOf(VoicePhrase(0, "Welcome to the party."), VoicePhrase(0, "Please take your seats."))
    private val ok get() = FakeGeminiServer.answer(FakeGeminiServer.l16(FakeGeminiServer.tone(400)))

    @Test
    fun `its voices are offered only once Gemini voices are on and a key is saved`() {
        val server = FakeGeminiServer(listOf(ok))
        assertThat(source(FakeAccess(null, key), server).voices()).isNull()
        assertThat(source(FakeAccess(GeminiState(), key), server).voices()).isEmpty()
        assertThat(source(FakeAccess(GeminiState(on = true), key), server).voices()).isEmpty()
        assertThat(source(FakeAccess(GeminiState(keyEnd = "WXYZ"), key), server).voices()).isEmpty()
        assertThat(source(FakeAccess(ready, key), server).voices()).isEqualTo(GeminiVoice.entries)
        // Listing asks Google nothing.
        assertThat(server.opens).isEqualTo(0)
        assertThat(GeminiVoice.entries.map { it.source }.toSet()).containsExactly(VoiceChoice.Source.GEMINI)
        assertThat(GeminiVoice.entries.all { it.speaks(SpokenLanguage.HINDI) && it.speaks(SpokenLanguage.ENGLISH) }).isTrue()
        assertThat(GeminiVoice.entries.none { it.usesPack }).isTrue()
    }

    @Test
    fun `it tells the menu when they are turned on or off, or the key saved or removed`() =
        runBlocking {
            val access = FakeAccess(GeminiState(), key)
            val s = source(access, FakeGeminiServer(listOf(ok)))
            val seen = async(Dispatchers.Unconfined) { s.changes.take(2).toList() }
            access.agree()
            yield()
            access.flow.value = ready
            yield()
            access.removeKey()
            yield()
            assertThat(seen.await()).hasSize(2)
        }

    @Test
    fun `off, or with no key, nothing is sent`() {
        val server = FakeGeminiServer(listOf(ok))
        val off =
            assertThrows(VoiceFailure::class.java) {
                source(
                    FakeAccess(GeminiState(keyEnd = "WXYZ"), key),
                    server,
                ).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {
                }
            }
        assertThat(off.reason).isEqualTo(VoiceFailure.Reason.GEMINI_OFF)
        val noKey =
            assertThrows(VoiceFailure::class.java) {
                source(
                    FakeAccess(GeminiState(on = true), key),
                    server,
                ).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
            }
        assertThat(noKey.reason).isEqualTo(VoiceFailure.Reason.GEMINI_NO_KEY)
        assertThat(server.opens).isEqualTo(0)
        // Only its own voices, and words to say.
        val s = source(FakeAccess(ready, key), server)
        assertThrows(IllegalArgumentException::class.java) {
            s.speak(ProjectId("p"), words, VoiceChoice.INDIAN_FEMALE, SpokenLanguage.ENGLISH, null) {}
        }
        assertThat(
            assertThrows(VoiceFailure::class.java) {
                s.speak(ProjectId("p"), listOf(VoicePhrase(0, " ")), GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
            }.reason,
        ).isEqualTo(VoiceFailure.Reason.NO_WORDS)
        assertThat(server.opens).isEqualTo(0)
    }

    @Test
    fun `a voice item is asked for in one request, with the key and the voice`() {
        val server = speaking()
        // The file itself needs the phone's AAC encoder: here the job ends there, after both phrases were said.
        runCatching {
            source(
                FakeAccess(ready, key),
                server,
            ).speak(ProjectId("p"), words, GeminiVoice.FEMALE_2, SpokenLanguage.ENGLISH, null) {}
        }
        assertThat(server.requests).hasSize(1)
        assertThat(server.requests.single().headers["x-goog-api-key"]).isEqualTo(key)
        assertThat(server.requests.single().body).contains("Welcome to the party. <long pause> Please take your seats.")
        assertThat(server.requests.single().body).contains("\"voice\":\"Aoede\"")
    }

    @Test
    fun `when its pauses cannot be told apart, each phrase is asked for on its own`() {
        // A sound with no pause in it: which part is which phrase cannot be told, so each is asked for again.
        val server = FakeGeminiServer(listOf(ok))
        runCatching {
            source(FakeAccess(ready, key), server).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
        }
        assertThat(server.requests).hasSize(3)
        assertThat(server.requests[1].body).contains("\"text\":\"Welcome to the party.\"")
        assertThat(server.requests[2].body).contains("\"text\":\"Please take your seats.\"")
    }

    @Test
    fun `a phrase fitted faster before the next is sped up on the phone, not asked for again`() {
        val server = speaking()
        // A recording's phrases 300 ms apart: the first, 400 ms long, must be faster to fit.
        runCatching {
            source(FakeAccess(ready, key), server).speak(
                ProjectId("p"),
                listOf(VoicePhrase(0, "One."), VoicePhrase(340, "Two.")),
                GeminiVoice.MALE,
                SpokenLanguage.ENGLISH,
                2_000,
            ) {}
        }
        assertThat(server.requests).hasSize(1)
    }

    @Test
    fun `a rate limit is waited out as Google asks, or for up to a minute, then the job ends with it`() {
        val one = listOf(VoicePhrase(0, "Welcome to the party."))
        val busy = FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "3"))
        val recovers = FakeGeminiServer(listOf(busy, ok))
        runCatching {
            source(
                FakeAccess(ready, key),
                recovers,
            ).speak(ProjectId("p"), one, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
        }
        assertThat(recovers.requests).hasSize(2)
        // As asked, and a second more: Google rounds its figure down.
        assertThat(waits.sum()).isEqualTo(4_000)
        waits.clear()
        val stays = FakeGeminiServer(listOf(FakeGeminiServer.error(429, "rate_limit_exceeded")))
        val e =
            assertThrows(VoiceFailure::class.java) {
                source(FakeAccess(ready, key), stays).speak(ProjectId("p"), one, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
            }
        assertThat(e.reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(stays.requests).hasSize(1 + GeminiVoiceSource.BUSY_TRIES)
        // When Google does not say: from 10 s, doubling, at most a minute.
        assertThat(waits.sum()).isEqualTo(10_000L + 20_000L + 40_000L + 60_000L)
        // A daily limit, a bad key or no connection ends it at once.
        listOf(
            FakeGeminiServer.error(429, "quota_exceeded") to VoiceFailure.Reason.GEMINI_QUOTA,
            FakeGeminiServer.error(401, "authentication") to VoiceFailure.Reason.GEMINI_BAD_KEY,
            FakeGeminiServer.Answer(fail = java.net.UnknownHostException("x")) to VoiceFailure.Reason.OFFLINE,
        ).forEach { (answer, reason) ->
            val server = FakeGeminiServer(listOf(answer))
            val f =
                assertThrows(VoiceFailure::class.java) {
                    source(FakeAccess(ready, key), server).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
                }
            assertThat(f.reason).isEqualTo(reason)
            assertThat(server.opens).isEqualTo(1)
        }
    }

    @Test
    fun `a wait longer than the longest one ends the job at once`() {
        val server = FakeGeminiServer(listOf(FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "120"))))
        val e =
            assertThrows(VoiceFailure::class.java) {
                source(FakeAccess(ready, key), server).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
            }
        assertThat(e.reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(server.opens).isEqualTo(1)
        assertThat(waits).isEmpty()
    }

    @Test
    fun `a job waits at most five minutes in all`() {
        val one = listOf(VoicePhrase(0, "Welcome to the party."))
        val server = FakeGeminiServer(listOf(FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "80"))))
        val e =
            assertThrows(VoiceFailure::class.java) {
                source(FakeAccess(ready, key), server).speak(ProjectId("p"), one, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
            }
        assertThat(e.reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        // 81 s three times; a fourth would pass five minutes.
        assertThat(waits.sum()).isEqualTo(3 * 81_000L)
        assertThat(server.requests).hasSize(4)
    }

    @Test
    fun `a day-long wait ends the job at once too`() {
        val server = FakeGeminiServer(listOf(FakeGeminiServer.error(429, "rate_limit_exceeded", headers = mapOf("Retry-After" to "86400"))))
        val e =
            assertThrows(VoiceFailure::class.java) {
                source(FakeAccess(ready, key), server).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {}
            }
        assertThat(e.reason).isEqualTo(VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(server.opens).isEqualTo(1)
    }

    @Test
    fun `a call cancelled before its connection starts sends nothing, though closing it then does nothing`() {
        // As Android's own connection: disconnect() before it has connected has no effect.
        val sent = mutableListOf<Int>()
        var call: GeminiSpeech.Call? = null
        val client =
            GeminiSpeech {
                object : javax.net.ssl.HttpsURLConnection(it) {
                    override fun getOutputStream(): java.io.OutputStream {
                        // Cancelled now, as Stop would be, between attach and the body.
                        call?.cancel()
                        return object : java.io.OutputStream() {
                            override fun write(b: Int) {
                                sent += b
                            }
                        }
                    }

                    override fun getResponseCode() = 200

                    override fun connect() = Unit

                    override fun disconnect() = Unit

                    override fun usingProxy() = false

                    override fun getCipherSuite() = ""

                    override fun getLocalCertificates() = null

                    override fun getServerCertificates() = emptyArray<java.security.cert.Certificate>()
                }
            }
        val c = GeminiSpeech.Call().also { call = it }
        assertThrows(VoiceFailure::class.java) { client.say(key, "Hi", GeminiVoice.MALE, SpokenLanguage.ENGLISH, c) }
        assertThat(sent).isEmpty()
    }

    @Test
    fun `removing the key while a voice is made sends nothing more`() {
        val access = FakeAccess(ready, key)
        val server = FakeGeminiServer(listOf(ok))
        val e =
            assertThrows(VoiceFailure::class.java) {
                source(access, server).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {
                    if (server.requests.size == 1) access.flow.value = access.flow.value?.copy(keyEnd = null)
                }
            }
        assertThat(e.reason).isEqualTo(VoiceFailure.Reason.GEMINI_NO_KEY)
        assertThat(server.requests).hasSize(1)
    }

    @Test
    fun `a request that waits on Google is cancelled at once by Stop`() {
        // A server that never answers until its connection is closed.
        val gate = java.util.concurrent.CountDownLatch(1)
        val hanging =
            GeminiSpeech {
                object : javax.net.ssl.HttpsURLConnection(it) {
                    override fun getOutputStream() = java.io.ByteArrayOutputStream()

                    override fun getResponseCode(): Int {
                        gate.await()
                        throw java.net.SocketException("closed")
                    }

                    override fun connect() = Unit

                    override fun disconnect() = gate.countDown()

                    override fun usingProxy() = false

                    override fun getCipherSuite() = ""

                    override fun getLocalCertificates() = null

                    override fun getServerCertificates() = emptyArray<java.security.cert.Certificate>()
                }
            }
        val s = GeminiVoiceSource(FakeAccess(ready, key), { hanging }, recordings, pause = {})
        val started = System.nanoTime()
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            s.speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {
                // Stopped while the first request waits.
                if (++calls > 4) error("stopped")
            }
        }
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(5_000)
        assertThat(gate.count).isEqualTo(0)
    }

    @Test
    fun `before Gemini voices are read at launch, a job waits for them, and the menu is told once they are`() =
        runBlocking {
            val access = FakeAccess(null, key)
            val s = source(access, FakeGeminiServer(listOf(ok)))
            val seen = async(Dispatchers.Unconfined) { s.changes.take(1).toList() }
            access.flow.value = ready
            yield()
            assertThat(seen.await()).hasSize(1)
            // Read meanwhile on another thread: the job goes ahead (it ends at the phone's encoder here).
            val late = FakeAccess(null, key)
            val server = speaking()
            Thread {
                Thread.sleep(200)
                late.flow.value = ready
            }.start()
            runCatching { source(late, server).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {} }
            assertThat(server.requests).hasSize(1)
        }

    @Test
    fun `Stop, or turning Gemini voices off, sends nothing more`() {
        val server = FakeGeminiServer(listOf(ok))
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            source(FakeAccess(ready, key), server).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {
                // Stopped once the first phrase is said.
                if (++calls > 3 && server.requests.size == 1) error("stopped")
            }
        }
        assertThat(server.requests).hasSize(1)
        val access = FakeAccess(ready, key)
        val second = FakeGeminiServer(listOf(ok))
        val e =
            assertThrows(VoiceFailure::class.java) {
                source(access, second).speak(ProjectId("p"), words, GeminiVoice.MALE, SpokenLanguage.ENGLISH, null) {
                    if (second.requests.size == 1) access.flow.value = access.flow.value?.copy(on = false)
                }
            }
        assertThat(e.reason).isEqualTo(VoiceFailure.Reason.GEMINI_OFF)
        assertThat(second.requests).hasSize(1)
    }

    @Test
    fun `speeding up keeps the pitch and shortens the sound by the speed`() {
        val tone = FakeGeminiServer.tone(1_000, hz = 300.0)
        val fast = Tempo.faster(tone, 24_000, 1.25f)
        assertThat(abs(fast.size - tone.size / 1.25) / tone.size).isLessThan(0.03)

        // The same pitch: zero crossings per second stay about 600.
        fun crossings(s: ShortArray) = (1 until s.size).count { (s[it - 1] < 0) != (s[it] < 0) } * 24_000.0 / s.size
        assertThat(abs(crossings(fast) - crossings(tone))).isLessThan(30.0)
        assertThat(Tempo.faster(tone, 24_000, 1f)).isSameInstanceAs(tone)
    }
}
