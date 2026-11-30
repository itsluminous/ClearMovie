package com.itsluminous.clearmovie

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.media.MediaAccess
import com.itsluminous.clearmovie.data.preset.PresetStore
import com.itsluminous.clearmovie.data.project.AutosaveGuard
import com.itsluminous.clearmovie.data.project.CrashLog
import com.itsluminous.clearmovie.data.project.ProjectRepository
import com.itsluminous.clearmovie.data.settings.GeminiAccess
import com.itsluminous.clearmovie.data.settings.SettingsRepository
import com.itsluminous.clearmovie.data.settings.VoiceChangeSetting
import com.itsluminous.clearmovie.data.voice.VoicePackStore
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.di.ApplicationScope
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.ui.theme.applyNightMode
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

/**
 * Application entry point; the Hilt component lives here. It also gives
 * WorkManager Hilt's worker factory, so the export worker gets its
 * dependencies (WorkManager's own start-up initializer is removed in the
 * manifest for this).
 */
@HiltAndroidApp
class ClearMovieApplication :
    Application(),
    Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var projectRepository: ProjectRepository

    @Inject
    lateinit var crashLog: CrashLog

    @Inject
    lateinit var mediaAccess: MediaAccess

    @Inject
    lateinit var appFiles: AppFiles

    @Inject
    lateinit var presetStore: PresetStore

    /**
     * Settings' Change voice (cm-voice-toggle). Asked for here so it is read from launch, and screens open
     * with it known (`peek`); the device tests also set it through this before they open the editor.
     */
    @Inject
    lateinit var voiceChange: VoiceChangeSetting

    /**
     * Gemini voices (cm-voice-gemini): asked for here so whether they are on, and the saved key's end,
     * are read from launch; the device tests also agree and save a test key through this.
     */
    @Inject
    lateinit var gemini: GeminiAccess

    /** The voice pack's tools, made off the main thread only for the tidy-up below (cm-voice-trim). */
    @Inject
    lateinit var voiceTools: Lazy<VoiceTools>

    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        // The Light/Dark override must be in place before the first activity
        // inflates, or it would start in the phone's mode and recreate. The
        // settings file is a few bytes, so this read takes milliseconds. Any
        // failure falls back to following the phone rather than crashing start-up.
        val settings = runCatching { runBlocking { settingsRepository.settings.first() } }.getOrDefault(AppSettings())
        applyNightMode(settings.themeMode)

        // After a crash the video that was in the editor is not reopened (cm-crash-after-media-pick). Done now,
        // before any screen or share asks which video is open; only after a crash, so it costs nothing otherwise.
        if (crashLog.crashedLastTime()) {
            runCatching { runBlocking { projectRepository.forgetEditorAfterCrash(crashLog) } }
        }

        // Autosave: write pending edits when the app goes to the background
        // (before any low-memory kill) and when it crashes; a crash is also kept,
        // so the next launch opens Home and Settings can share it.
        val guard = AutosaveGuard(projectRepository, appScope, crashLog = crashLog)
        guard.installCrashHandler()
        ProcessLifecycleOwner.get().lifecycle.addObserver(guard)

        // Tidy up after an earlier process that was killed mid-copy, or between
        // resolving links and adding them to a project.
        appScope.launch {
            runCatching { appFiles.sweep(System.currentTimeMillis()) }
            runCatching { presetStore.sweepOrphans() }
            // A deleted preset whose last video is gone takes its files with it.
            runCatching { presetStore.sweepRetired() }
            runCatching { mediaAccess.reconcileGrants(contentResolver.persistedUriPermissions.map { it.uri.toString() }) }
            // The files of voices earlier versions offered and this one does not (Piper's Hindi voices, Hindi HD's
            // voices file) are freed on their own, so nobody has to find and remove them (cm-voice-trim).
            runCatching { if (VoicePackStore.retiredLeft(filesDir)) voiceTools.get().clearRetired() }
        }
    }
}
