package com.itsluminous.clearmovie.di

import android.os.SystemClock
import com.itsluminous.clearmovie.data.record.OtherAppRecorder
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

/** Record from another app (cm-record-other-app): one session at a time, for the whole app. */
@Module
@InstallIn(SingletonComponent::class)
object OtherAppModule {
    @Provides
    @Singleton
    fun provideOtherAppRecorder(recordings: VoiceRecordings): OtherAppRecorder =
        OtherAppRecorder(
            recordings,
            // Its state is the main thread's; files are written on the IO dispatcher inside.
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            SystemClock::elapsedRealtime,
        )
}
