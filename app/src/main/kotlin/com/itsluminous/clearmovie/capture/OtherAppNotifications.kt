package com.itsluminous.clearmovie.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.record.OtherAppState

/**
 * The notification of a Record from another app session (cm-record-other-app),
 * also the session's foreground service notification: Record or Stop, with the
 * time recorded so far, and End. Tapping it returns to ClearMovie, which ends
 * the session. It is the way to record when the floating button is not
 * allowed. Quiet: no sound, no vibration.
 *
 * Every PendingIntent is immutable and explicit: the app's own activity, and
 * its own unexported service.
 */
class OtherAppNotifications(
    private val context: Context,
) {
    fun ensureChannel() {
        val channel =
            NotificationChannel(CHANNEL_ID, context.getString(R.string.notification_channel_other_app), NotificationManager.IMPORTANCE_LOW)
                .apply {
                    description = context.getString(R.string.notification_channel_other_app_description)
                    setSound(null, null)
                    enableVibration(false)
                }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /** What the notification says in [state]; [nowElapsedMs] and [nowWallMs] are the clocks now, for the time recorded. */
    fun build(
        state: OtherAppState,
        nowElapsedMs: Long,
        nowWallMs: Long,
    ): Notification {
        ensureChannel()
        val b =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_record_other_app)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setDeleteIntent(service(REQUEST_REPOST, OtherAppCaptureService.ACTION_REPOST))
                .setContentIntent(
                    // An activity directly (Android 12+ lets no service started from a notification open one); coming
                    // back to ClearMovie ends the session (OtherAppCaptureService watches the app come to the front).
                    PendingIntent.getActivity(
                        context,
                        REQUEST_BACK,
                        openApp(context),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
        when (state) {
            is OtherAppState.Recording -> {
                b
                    .setContentTitle(context.getString(R.string.other_app_recording_title))
                    .setContentText(context.getString(R.string.other_app_recording_text))
                    .setUsesChronometer(true)
                    .setShowWhen(true)
                    .setWhen(nowWallMs - (nowElapsedMs - state.sinceMs).coerceAtLeast(0))
                    .addAction(
                        R.drawable.ic_stop,
                        context.getString(R.string.other_app_stop),
                        service(REQUEST_STOP, OtherAppCaptureService.ACTION_STOP),
                    )
            }

            is OtherAppState.Saving -> {
                b.setContentTitle(context.getString(R.string.other_app_saving_title)).setShowWhen(false)
            }

            else -> {
                b
                    .setContentTitle(context.getString(R.string.other_app_ready_title))
                    .setContentText(context.getString(R.string.other_app_ready_text))
                    .setShowWhen(false)
                    .addAction(
                        R.drawable.ic_record_dot,
                        context.getString(R.string.other_app_record_action),
                        service(REQUEST_RECORD, OtherAppCaptureService.ACTION_RECORD),
                    )
            }
        }
        b.addAction(R.drawable.ic_close, context.getString(R.string.other_app_end), service(REQUEST_END, OtherAppCaptureService.ACTION_END))
        return b.build()
    }

    private fun service(
        request: Int,
        action: String,
    ): PendingIntent =
        PendingIntent.getService(
            context,
            request,
            Intent(context, OtherAppCaptureService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    companion object {
        const val CHANNEL_ID = "other_app"
        const val NOTIFICATION_ID = 4201
        private const val REQUEST_RECORD = 11
        private const val REQUEST_STOP = 12
        private const val REQUEST_END = 13
        private const val REQUEST_BACK = 14
        private const val REQUEST_REPOST = 15

        /** The intent that brings ClearMovie's own task back to the front. */
        fun openApp(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }
}
