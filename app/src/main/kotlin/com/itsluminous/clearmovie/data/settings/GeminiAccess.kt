package com.itsluminous.clearmovie.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.itsluminous.clearmovie.data.voice.GeminiKeyStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Gemini voices as Settings has them (cm-voice-gemini): whether the user turned them on, which
 * they do only by agreeing to the notice that their words go to Google ([on]), and the last four
 * characters of the key they saved ([keyEnd]; null: none saved).
 */
data class GeminiState(
    val on: Boolean = false,
    val keyEnd: String? = null,
) {
    /** Whether Gemini voices can be made now: agreed to, and a key saved. */
    val ready: Boolean get() = on && keyEnd != null
}

/**
 * The user's choice to use Gemini voices and their own key (cm-voice-gemini). Opt-in only: off
 * until the user agrees to the notice, and nothing is sent to Google while it is off. Easy to turn
 * off, and the key is removed on its own ([removeKey]).
 */
interface GeminiAccess {
    /** Null until read. */
    val state: StateFlow<GeminiState?>

    /** The key, only while Gemini voices are on and one is saved; null otherwise. Call off the main thread. */
    fun key(): String?

    /** The user agreed to the notice: Gemini voices are on. */
    suspend fun agree()

    /** Gemini voices are off: no request is made again until the user agrees again. The key stays until removed. */
    suspend fun turnOff()

    /** Saves [key] in place of any other; false when it cannot be a key, or could not be saved. */
    suspend fun saveKey(key: String): Boolean

    /** Removes the saved key. */
    suspend fun removeKey()

    companion object {
        /** Never on: for tests and previews. */
        val NONE: GeminiAccess =
            object : GeminiAccess {
                override val state: StateFlow<GeminiState?> = MutableStateFlow(GeminiState())

                override fun key(): String? = null

                override suspend fun agree() = Unit

                override suspend fun turnOff() = Unit

                override suspend fun saveKey(key: String) = false

                override suspend fun removeKey() = Unit
            }
    }
}

/**
 * [GeminiAccess] with the agreement in the settings DataStore and the key in [keys] (sealed with an
 * Android Keystore key), read from launch in the app's scope.
 */
class StoredGeminiAccess(
    private val dataStore: DataStore<Preferences>,
    private val keys: GeminiKeyStore,
    private val io: CoroutineDispatcher,
    scope: CoroutineScope,
) : GeminiAccess {
    /** The key's last four characters; read once off the main thread, then kept as it is saved and removed. */
    private val keyEnd = MutableStateFlow<KeyEnd?>(null)

    private class KeyEnd(
        val value: String?,
    )

    private val agreed =
        dataStore.data
            .map { it[GEMINI_ON] ?: false }
            // A settings file that cannot be read reads as off: the safe side.
            .catch { e -> if (e is IOException) emit(false) else throw e }

    override val state: StateFlow<GeminiState?> =
        combine(agreed, keyEnd) { on, end -> end?.let { GeminiState(on, it.value) } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch(io) { keyEnd.compareAndSet(null, KeyEnd(ending(keys.get()))) }
    }

    override fun key(): String? = if (state.value?.on == true) keys.get() else null

    override suspend fun agree() {
        dataStore.edit { it[GEMINI_ON] = true }
    }

    override suspend fun turnOff() {
        dataStore.edit { it[GEMINI_ON] = false }
    }

    override suspend fun saveKey(key: String): Boolean {
        val trimmed = key.trim()
        val ok = withContext(io) { keys.save(trimmed) }
        if (ok) keyEnd.value = KeyEnd(ending(trimmed))
        return ok
    }

    override suspend fun removeKey() {
        withContext(io) { keys.remove() }
        keyEnd.value = KeyEnd(null)
    }

    companion object {
        private val GEMINI_ON = booleanPreferencesKey("gemini_voices")

        /** The last four characters of [key], the only part ever shown back. */
        fun ending(key: String?): String? = key?.takeLast(4)
    }
}
