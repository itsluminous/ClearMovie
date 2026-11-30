package com.itsluminous.clearmovie.di

import android.content.Context
import com.itsluminous.clearmovie.data.media.AndroidWaveforms
import com.itsluminous.clearmovie.data.media.Waveforms
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import java.io.File
import javax.inject.Singleton

/** The timeline's waveforms (cm-audio-waveform): one store for the app, so its memory outlives an editor. */
@Module
@InstallIn(SingletonComponent::class)
object WaveformModule {
    @Provides
    @Singleton
    fun provideWaveforms(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): Waveforms = AndroidWaveforms(context, File(context.cacheDir, "waveforms"), scope)
}
