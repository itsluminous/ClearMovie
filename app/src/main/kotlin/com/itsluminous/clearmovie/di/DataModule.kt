package com.itsluminous.clearmovie.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.itsluminous.clearmovie.data.settings.SettingsRepository
import com.itsluminous.clearmovie.data.settings.SettingsRepositoryImpl
import com.itsluminous.clearmovie.data.settings.StoredVoiceChange
import com.itsluminous.clearmovie.data.settings.VoiceChangeSetting
import com.itsluminous.clearmovie.data.voice.VoiceTools
import dagger.Binds
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun provideSettingsDataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            // A corrupt settings file resets to defaults instead of crashing every launch.
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = { context.preferencesDataStoreFile("settings") },
        )

    /**
     * Settings' Change voice (cm-voice-toggle), read from launch in the app's scope. Lazy voice tools: their
     * manifest is read only when an install first decides (on where the voice pack's voices and engine are here).
     */
    @Provides
    @Singleton
    fun provideVoiceChange(
        dataStore: DataStore<Preferences>,
        tools: Lazy<VoiceTools>,
        @ApplicationScope scope: CoroutineScope,
    ): VoiceChangeSetting =
        StoredVoiceChange(
            dataStore,
            packAdded = { StoredVoiceChange.packAdded(tools.get()) },
            io = Dispatchers.IO,
            scope = scope,
        )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryBindings {
    @Binds
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository
}
