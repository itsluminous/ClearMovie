package com.itsluminous.clearmovie.capture

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.record.OtherAppClip
import com.itsluminous.clearmovie.data.record.OtherAppRecorder
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.data.record.PlaybackCaptureMic
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The foreground service of a Record from another app session
 * (cm-record-other-app), of type mediaProjection: it holds the screen-share
 * session the user agreed to in Android's question, shows the notification
 * and the floating button, and hands [OtherAppRecorder] a capture source for
 * each Record. ClearMovie reads only the sound, never the picture: no
 * virtual display is ever made.
 *
 * The session ends, keeping a clip being recorded, on End, when ClearMovie
 * comes back to the front, when the screen turns off, when Android ends the
 * share (the status bar's Stop sharing, or the system), and when the floating
 * button has waited 5 minutes without recording ([endWhenIdle]); the service then
 * lets go of the share and stops. It is never restarted by Android
 * (START_NOT_STICKY), and a Record, Stop or End with no session does nothing,
 * so nothing is captured outside a session the user started.
 *
 * Not exported: only the app's own explicit intents and immutable
 * PendingIntents reach it.
 */
@AndroidEntryPoint
class OtherAppCaptureService : Service() {
    @Inject
    lateinit var recorder: OtherAppRecorder

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var floating: FloatingRecordButton? = null
    private lateinit var notifications: OtherAppNotifications
    private var screenOff: BroadcastReceiver? = null
    private var watching: DefaultLifecycleObserver? = null
    private var idle: Job? = null
    private var foreground = false

    override fun attachBaseContext(base: Context) {
        // Android 10 to 12: the in-app language is AppCompat's own, which a service does not get by itself.
        val locales = AppCompatDelegate.getApplicationLocales()
        val context =
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !locales.isEmpty) {
                base.createConfigurationContext(
                    Configuration(base.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(locales.toLanguageTags())) },
                )
            } else {
                base
            }
        super.attachBaseContext(context)
    }

    override fun onCreate() {
        super.onCreate()
        notifications = OtherAppNotifications(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent)

            ACTION_RECORD -> recorder.record()

            ACTION_STOP -> recorder.stop()

            ACTION_END -> recorder.end()

            // Android 14+ lets the notification be swiped away: it comes back while the session is on.
            ACTION_REPOST -> if (projection != null) notify(recorder.state.value)
        }
        // A Record, Stop or End reaching a service with no session: nothing to do.
        if (projection == null && !foreground) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        // A second consent while a session runs (the editor never asks for one then): the running one stays as it is.
        if (projection != null) {
            Log.w(TAG, "A session is on already")
            return
        }
        // Started with startForegroundService: it must go to the foreground, even to stop at once.
        val shown =
            try {
                ServiceCompat.startForeground(
                    this,
                    OtherAppNotifications.NOTIFICATION_ID,
                    notifications.build(OtherAppState.Off, SystemClock.elapsedRealtime(), System.currentTimeMillis()),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
                true
            } catch (e: RuntimeException) {
                // Android 14+ refuses a mediaProjection service without a fresh consent (one already used, say).
                Log.w(TAG, "Foreground refused: ${e.javaClass.simpleName}")
                false
            }
        foreground = shown
        val code = intent.getIntExtra(EXTRA_CODE, 0)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        val p =
            if (shown && data != null) {
                try {
                    getSystemService(MediaProjectionManager::class.java)?.getMediaProjection(code, data)
                } catch (e: SecurityException) {
                    null
                } catch (e: IllegalStateException) {
                    null
                }
            } else {
                null
            }
        if (p == null) {
            Log.w(TAG, "No screen-share session")
            recorder.startFailed()
            tearDown()
            return
        }
        p.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    // Stop sharing in the status bar, or Android ending it.
                    main.post { recorder.end() }
                }
            },
            main,
        )
        val context = this
        if (!recorder.begin { PlaybackCaptureMic(context, p) }) {
            // No editor asked for this session (its request was lost, or one is on): said, and nothing is kept.
            recorder.startFailed()
            p.stop()
            tearDown()
            return
        }
        projection = p
        watchEnds()
        scope.launch {
            recorder.state.collect { state ->
                if (state == OtherAppState.Off) {
                    tearDown()
                } else {
                    notify(state)
                }
            }
        }
        // A clip that heard nothing is said at once, over the other app; the editor says it again on the return.
        scope.launch {
            recorder.heard.collect { clip ->
                // Only over the other app: in front, ClearMovie's own message says it.
                val away =
                    !ProcessLifecycleOwner
                        .get()
                        .lifecycle.currentState
                        .isAtLeast(Lifecycle.State.STARTED)
                if (clip is OtherAppClip.Silent && away) Toast.makeText(context, R.string.other_app_silent_short, Toast.LENGTH_LONG).show()
            }
        }
        if (Settings.canDrawOverlays(this)) {
            floating =
                FloatingRecordButton(
                    this,
                    recorder.state,
                    SystemClock::elapsedRealtime,
                    onRecord = recorder::record,
                    onStop = recorder::stop,
                    onBack = ::backToApp,
                ).also { if (!it.show()) floating = null }
        }
        // While the button shows the screen stays on (cm-screen-always-on), so a session nobody records in ends by
        // itself after a while. Without the button the phone's screen timeout ends it, as before.
        if (floating != null) {
            idle =
                scope.launch {
                    endWhenIdle(recorder.state) {
                        Log.i(TAG, "No recording for ${IDLE_END_MS / 60_000} minutes: the session ends")
                        recorder.end()
                        runCatching { Toast.makeText(context, R.string.other_app_idle_ended, Toast.LENGTH_LONG).show() }
                    }
                }
        }
    }

    /** The screen turning off and ClearMovie coming back both end the session. */
    private fun watchEnds() {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    if (intent.action == Intent.ACTION_SCREEN_OFF) recorder.end()
                }
            }
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        screenOff = receiver
        val owner = ProcessLifecycleOwner.get()
        // ClearMovie is usually still on screen when the session starts (Android's question closed over it): only a
        // return after it left counts. Already in the background (a slow start), the next return counts.
        var left = !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val observer =
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    left = true
                }

                override fun onStart(owner: LifecycleOwner) {
                    if (left) recorder.end()
                }
            }
        owner.lifecycle.addObserver(observer)
        watching = observer
    }

    private fun notify(state: OtherAppState) {
        val n = notifications.build(state, SystemClock.elapsedRealtime(), System.currentTimeMillis())
        // Without the notification permission (Android 13+) Android still lists it with the running apps.
        if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            runCatching { NotificationManagerCompat.from(this).notify(OtherAppNotifications.NOTIFICATION_ID, n) }
        }
    }

    /** Back to ClearMovie: the session ends (its clip is kept) and ClearMovie's own screen comes to the front. */
    private fun backToApp() {
        // First, while the floating button still shows: Android 15+ lets an app with a visible overlay window start
        // an activity from the background, and no longer once the window is gone.
        runCatching { startActivity(OtherAppNotifications.openApp(this)) }
        // ClearMovie coming to the front ends the session too (watchEnds); this ends it if the start was refused.
        recorder.end()
    }

    private fun tearDown() {
        idle?.cancel()
        idle = null
        floating?.hide()
        floating = null
        screenOff?.let { runCatching { unregisterReceiver(it) } }
        screenOff = null
        watching?.let { ProcessLifecycleOwner.get().lifecycle.removeObserver(it) }
        watching = null
        val p = projection
        projection = null
        p?.stop()
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        floating?.screenChanged()
    }

    override fun onDestroy() {
        // Killed or stopped another way: a clip is still kept, then the share goes.
        if (recorder.active) recorder.end()
        tearDown()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OtherAppCapture"
        const val ACTION_START = "com.itsluminous.clearmovie.action.OTHER_APP_START"
        const val ACTION_RECORD = "com.itsluminous.clearmovie.action.OTHER_APP_RECORD"
        const val ACTION_STOP = "com.itsluminous.clearmovie.action.OTHER_APP_STOP"
        const val ACTION_END = "com.itsluminous.clearmovie.action.OTHER_APP_END"
        const val ACTION_REPOST = "com.itsluminous.clearmovie.action.OTHER_APP_REPOST"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"

        /** Starts the session with Android's answer ([resultCode], [data]) to the screen-share question. */
        fun start(
            context: Context,
            resultCode: Int,
            data: Intent,
        ) {
            val intent =
                Intent(context, OtherAppCaptureService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_CODE, resultCode)
                    .putExtra(EXTRA_DATA, data)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
