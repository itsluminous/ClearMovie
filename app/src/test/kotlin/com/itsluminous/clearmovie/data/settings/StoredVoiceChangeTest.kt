package com.itsluminous.clearmovie.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Settings' Change voice (cm-voice-toggle): off on a new install, on where an older version
 * added the voice pack, decided once and then kept as the user sets it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StoredVoiceChangeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val file: File by lazy { File(tmp.root, "settings.preferences_pb") }

    private fun dataStore(scope: CoroutineScope): DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = scope) { file }

    /** Whether the voice pack's voices and engine are here; null: checking it fails. */
    private var packAdded: Boolean? = false
    private var packReads = 0

    private fun TestScope.setting(
        store: DataStore<Preferences>,
        io: kotlinx.coroutines.CoroutineDispatcher = StandardTestDispatcher(testScheduler),
        scope: CoroutineScope = backgroundScope,
    ) = StoredVoiceChange(store, {
        packReads++
        packAdded ?: throw IllegalStateException("the pack's folder cannot be read")
    }, io, scope)

    @Test
    fun `a new install, with no voice pack, starts with voices off and keeps that answer`() =
        runTest {
            val store = dataStore(backgroundScope)
            assertThat(setting(store).on.first()).isFalse()
            assertThat(store.data.first()[KEY]).isFalse()
        }

    @Test
    fun `a phone with the voice pack from an older version starts with voices on`() =
        runTest {
            packAdded = true
            val store = dataStore(backgroundScope)
            assertThat(setting(store).on.first()).isTrue()
            assertThat(store.data.first()[KEY]).isTrue()
        }

    @Test
    fun `once decided, removing the voice pack does not turn voices off, and the pack is not read again`() =
        runTest {
            packAdded = true
            val store = dataStore(backgroundScope)
            assertThat(setting(store).on.first()).isTrue()
            packAdded = false
            assertThat(setting(store).on.first()).isTrue()
            assertThat(packReads).isEqualTo(1)
        }

    @Test
    fun `the user's choice wins over the voice pack, and lasts across launches`() =
        runTest {
            packAdded = true
            val job = Job()
            val first =
                setting(dataStore(CoroutineScope(UnconfinedTestDispatcher(testScheduler) + job)), UnconfinedTestDispatcher(testScheduler))
            first.set(false)
            job.cancelAndJoin()
            val second = setting(dataStore(backgroundScope), StandardTestDispatcher(testScheduler))
            assertThat(second.on.first()).isFalse()
            assertThat(packReads).isEqualTo(0)
        }

    @Test
    fun `turning it on and off reaches a screen that is watching`() =
        runTest {
            val store = dataStore(backgroundScope)
            val s = setting(store)
            val seen = Channel<Boolean>(Channel.UNLIMITED)
            backgroundScope.launch { s.on.collect { seen.send(it) } }
            assertThat(seen.receive()).isFalse()
            s.set(true)
            assertThat(seen.receive()).isTrue()
            s.set(false)
            assertThat(seen.receive()).isFalse()
        }

    @Test
    fun `an answer stored meanwhile is not overwritten by the first decision`() =
        runTest {
            packAdded = true
            val store = dataStore(backgroundScope)
            store.edit { it[KEY] = false }
            assertThat(setting(store).on.first()).isFalse()
            assertThat(packReads).isEqualTo(0)
        }

    @Test
    fun `a pack that cannot be checked leaves voices off for now, and undecided, so the next launch decides`() =
        runTest {
            packAdded = null
            val store = dataStore(backgroundScope)
            assertThat(setting(store).on.first()).isFalse()
            assertThat(store.data.first()[KEY]).isNull()
            packAdded = true
            assertThat(setting(store).on.first()).isTrue()
        }

    @Test
    fun `once read, a screen opening gets the value at once`() =
        runTest {
            val s = setting(dataStore(backgroundScope))
            assertThat(s.peek()).isNull()
            assertThat(s.on.first()).isFalse()
            assertThat(s.peek()).isFalse()
            s.set(true)
            s.on.first { it }
            assertThat(s.peek()).isTrue()
        }

    @Test
    fun `a settings file that cannot be read reads as off, after a few tries, and decides nothing`() =
        runTest {
            packAdded = true
            val broken =
                object : DataStore<Preferences> {
                    override val data = kotlinx.coroutines.flow.flow<Preferences> { throw java.io.IOException("disk") }

                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw java.io.IOException("disk")
                }
            assertThat(setting(broken).on.first()).isFalse()
            assertThat(packReads).isEqualTo(0)
        }

    @Test
    fun `the pack counts as added only with its voices and an engine for this phone`() {
        val manifest =
            com.itsluminous.clearmovie.domain.voice.VoicePackManifest(
                com.itsluminous.clearmovie.domain.voice.VoicePackManifest.NAME,
                1,
                listOf(
                    com.itsluminous.clearmovie.domain.voice
                        .VoicePackFile("voices.zip", com.itsluminous.clearmovie.domain.voice.VoicePackFile.VOICES, 1, 1, 1, "a".repeat(64)),
                ),
            )

        fun tools(
            supported: Boolean,
            missing: Boolean,
        ) = object : com.itsluminous.clearmovie.data.voice.VoiceTools by com.itsluminous.clearmovie.data.voice.VoiceTools.NONE {
            override val supported = supported
            override val manifest = manifest

            override fun missing(
                speech: com.itsluminous.clearmovie.domain.model.SpokenLanguage?,
                voice: com.itsluminous.clearmovie.domain.model.VoiceChoice?,
            ) = if (missing) manifest.files else emptyList()
        }
        assertThat(StoredVoiceChange.packAdded(tools(supported = true, missing = false))).isTrue()
        assertThat(StoredVoiceChange.packAdded(tools(supported = true, missing = true))).isFalse()
        // A processor the pack has no engine for: nothing is "missing" there, yet nothing was added.
        assertThat(StoredVoiceChange.packAdded(tools(supported = false, missing = false))).isFalse()
        assertThat(StoredVoiceChange.packAdded(com.itsluminous.clearmovie.data.voice.VoiceTools.NONE)).isFalse()
    }

    @Test
    fun `always on stands in for the switch in tests and previews`() =
        runTest {
            VoiceChangeSetting.ON.set(false)
            assertThat(VoiceChangeSetting.ON.on.first()).isTrue()
            assertThat(VoiceChangeSetting.ON.peek()).isTrue()
        }

    private companion object {
        val KEY = booleanPreferencesKey("voice_change")
    }
}
