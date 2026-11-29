package com.itsluminous.clearmovie.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.itsluminous.clearmovie.data.voice.VoiceTools
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Settings' Change voice switch (cm-voice-toggle). Off, the editor records in the user's own
 * voice only: no voice to pick, no typed words, no preset default voice and no voice pack
 * offer. Voice items already made in another voice keep playing as made.
 */
interface VoiceChangeSetting {
    /** Whether voices can be changed. */
    val on: Flow<Boolean>

    /** The value now, if it is known yet (null: still being read), so a screen can open with it. */
    fun peek(): Boolean?

    suspend fun set(on: Boolean)

    companion object {
        /** Always on, as before the switch: for tests and previews. */
        val ON: VoiceChangeSetting =
            object : VoiceChangeSetting {
                override val on: Flow<Boolean> = flowOf(true)

                override fun peek(): Boolean = true

                override suspend fun set(on: Boolean) = Unit
            }
    }
}

/**
 * [VoiceChangeSetting] in the settings DataStore, read once for the whole app from launch (the
 * Application asks for it), so screens open with it known. An install that never chose decides
 * once, from the voice pack: a phone where an older version added it (a voice needed it) keeps
 * voices on; any other phone, a new install among them, starts with them off. The answer is
 * stored, so removing the pack later does not turn voices off by itself. A settings file reset
 * after it was found corrupt decides again the same way. Made once, in the app's own scope (di).
 */
class StoredVoiceChange(
    private val dataStore: DataStore<Preferences>,
    /** Whether the voice pack's voices and engine are on the phone, read only when an install first decides. */
    private val packAdded: () -> Boolean,
    private val io: CoroutineDispatcher,
    scope: CoroutineScope,
) : VoiceChangeSetting {
    private val state: StateFlow<Boolean?> =
        dataStore.data
            // A read that fails now may work in a moment; after a few tries it reads as off, the safe side.
            .retryWhen { e, attempt -> (e is IOException && attempt < READ_TRIES).also { if (it) delay(RETRY_MS) } }
            .map { it[VOICE_CHANGE] ?: decide() }
            .catch { e -> if (e is IOException) emit(false) else throw e }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, null)

    override val on: Flow<Boolean> = state.filterNotNull()

    override fun peek(): Boolean? = state.value

    override suspend fun set(on: Boolean) {
        dataStore.edit { it[VOICE_CHANGE] = on }
    }

    /**
     * The first answer: on only where the voice pack was added; a choice stored meanwhile wins. When the
     * pack cannot be checked: off for now, and not stored, so the next read of the settings decides again.
     */
    private suspend fun decide(): Boolean {
        val added = withContext(io) { runCatching { packAdded() } }.getOrNull() ?: return false
        return try {
            dataStore.edit { if (it[VOICE_CHANGE] == null) it[VOICE_CHANGE] = added }[VOICE_CHANGE] ?: added
        } catch (e: IOException) {
            // An unwritable file leaves it undecided: the next read decides again.
            added
        }
    }

    companion object {
        private val VOICE_CHANGE = booleanPreferencesKey("voice_change")
        private const val READ_TRIES = 3L
        private const val RETRY_MS = 200L

        /**
         * Whether an older version added the voice pack on this phone: its voices and engine are here, and
         * the engine is one for this phone's processor (where there is none, nothing counts as added).
         */
        fun packAdded(tools: VoiceTools): Boolean = tools.supported && tools.manifest != null && tools.missing(null).isEmpty()
    }
}
