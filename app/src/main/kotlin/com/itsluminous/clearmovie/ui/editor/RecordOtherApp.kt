package com.itsluminous.clearmovie.ui.editor

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.capture.OtherAppCaptureService
import com.itsluminous.clearmovie.domain.model.TrackId
import kotlinx.coroutines.launch

// Record from another app on a voice row (cm-record-other-app): what it does, the permissions, and Android's
// screen-share question.

const val OTHER_APP_EXPLAIN_TAG = "other_app_explain"
const val OTHER_APP_START_TAG = "other_app_start"
const val OTHER_APP_OVERLAY_TAG = "other_app_overlay"
const val OTHER_APP_OVERLAY_SETTINGS_TAG = "other_app_overlay_settings"
const val OTHER_APP_OVERLAY_SKIP_TAG = "other_app_overlay_skip"
const val OTHER_APP_MIC_OFF_TAG = "other_app_mic_off"

/** The steps before Android's question, kept through a rotation. */
private enum class Step { EXPLAIN, MIC, NOTIFICATIONS, OVERLAY_ASK, OVERLAY_SETTINGS, CONSENT }

/**
 * What Record from another app calls. It first says, in two plain
 * sentences, what happens: Android asks to share the screen, ClearMovie
 * records only the sound, and which sound can be recorded. Then, each only
 * when needed: the microphone permission (Android requires it for any sound
 * capture; the microphone stays off), notifications (Android 13+, for the
 * notification's Record and Stop), and once ever the floating button's
 * "Display over other apps", explained first and skippable (the notification
 * then records). Last, Android's screen-share question; on Yes the session's
 * service starts and ClearMovie steps back, so the other app can be opened.
 * [prepare] is the editor's check (room on the video, no session on) and
 * keeps where the clips go; [declined] says the question was turned down.
 */
@Composable
internal fun rememberRecordOtherApp(
    prepare: (TrackId, Long) -> Boolean,
    declined: () -> Unit,
    started: suspend (start: () -> Unit) -> Boolean,
): (TrackId, Long) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestPrepare by rememberUpdatedState(prepare)
    val latestDeclined by rememberUpdatedState(declined)
    val latestStarted by rememberUpdatedState(started)
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var step by rememberSaveable { mutableStateOf<Step?>(null) }
    var micBlocked by rememberSaveable { mutableStateOf(false) }
    var micForGood by rememberSaveable { mutableStateOf(false) }

    val consent =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                scope.launch {
                    // Out of the way only once the session is on, so the app with the sound can be opened; coming back
                    // ends it. Otherwise ClearMovie stays and says it did not start.
                    if (latestStarted { OtherAppCaptureService.start(context, result.resultCode, data) }) {
                        context.findActivityForCapture()?.moveTaskToBack(true)
                    }
                }
            } else {
                latestDeclined()
            }
        }

    val proceed = remember { Proceed() }
    val mic =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) {
                proceed.to(Step.NOTIFICATIONS)
            } else {
                step = null
                target = null
                val activity = context.findActivityForCapture()
                // Said every time: with Open Settings once Android will not ask again, else only why it is needed.
                micForGood =
                    activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                micBlocked = true
            }
        }
    val notifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Asked once: without it the floating button records (the overlay question then comes every time).
            OtherAppPrefs.setNotificationsAsked(context)
            proceed.to(Step.OVERLAY_ASK)
        }
    val overlaySettings =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            proceed.to(Step.OVERLAY_SETTINGS)
        }

    fun next(from: Step) {
        val t = OtherAppTarget.decode(target)
        if (t == null) {
            step = null
            return
        }
        var s: Step? = from
        while (s != null) {
            when (s) {
                Step.EXPLAIN -> {
                    s = Step.MIC
                }

                Step.MIC -> {
                    if (!granted(context, Manifest.permission.RECORD_AUDIO)) {
                        // Android's own question; the explanation already said why.
                        step = null
                        mic.launch(Manifest.permission.RECORD_AUDIO)
                        return
                    }
                    s = Step.NOTIFICATIONS
                }

                Step.NOTIFICATIONS -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !granted(context, Manifest.permission.POST_NOTIFICATIONS) &&
                        !OtherAppPrefs.notificationsAsked(context)
                    ) {
                        step = null
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        return
                    }
                    s = Step.OVERLAY_ASK
                }

                Step.OVERLAY_ASK -> {
                    if (!Settings.canDrawOverlays(context) && (!OtherAppPrefs.overlayAsked(context) || !notificationsOn(context))) {
                        step = Step.OVERLAY_ASK
                        return
                    }
                    s = Step.CONSENT
                }

                Step.OVERLAY_SETTINGS -> {
                    // Neither the floating button nor the notification: nothing could press Record, so no session.
                    if (!Settings.canDrawOverlays(context) && !notificationsOn(context)) {
                        step = null
                        target = null
                        return
                    }
                    s = Step.CONSENT
                }

                Step.CONSENT -> {
                    step = null
                    target = null
                    if (!latestPrepare(t.first, t.second)) return
                    val mpm = context.getSystemService(MediaProjectionManager::class.java)
                    if (mpm == null) {
                        latestDeclined()
                        return
                    }
                    // Android 14+: the whole screen, so no app list to choose from; only the sound is read either way.
                    val ask =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                        } else {
                            mpm.createScreenCaptureIntent()
                        }
                    runCatching { consent.launch(ask) }.onFailure { latestDeclined() }
                    return
                }
            }
        }
    }

    proceed.to = ::next

    when (step) {
        Step.EXPLAIN -> {
            AlertDialog(
                onDismissRequest = {
                    step = null
                    target = null
                },
                icon = { Icon(painterResource(R.drawable.ic_record_other_app), contentDescription = null) },
                title = { Text(stringResource(R.string.other_app_title)) },
                text = { Text(stringResource(R.string.other_app_explain)) },
                confirmButton = {
                    TextButton(onClick = { next(Step.EXPLAIN) }, modifier = Modifier.testTag(OTHER_APP_START_TAG)) {
                        Text(stringResource(R.string.other_app_start))
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        step = null
                        target = null
                    }) { Text(stringResource(R.string.media_access_not_now)) }
                },
                modifier = Modifier.testTag(OTHER_APP_EXPLAIN_TAG),
            )
        }

        Step.OVERLAY_ASK -> {
            AlertDialog(
                onDismissRequest = {
                    OtherAppPrefs.setOverlayAsked(context)
                    next(Step.OVERLAY_SETTINGS)
                },
                icon = { Icon(painterResource(R.drawable.ic_record_dot), contentDescription = null) },
                title = { Text(stringResource(R.string.other_app_overlay_title)) },
                text = {
                    Text(
                        stringResource(
                            if (notificationsOn(context)) R.string.other_app_overlay_body else R.string.other_app_overlay_needed_body,
                        ),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            OtherAppPrefs.setOverlayAsked(context)
                            step = null
                            val intent =
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))
                            runCatching { overlaySettings.launch(intent) }.onFailure { next(Step.OVERLAY_SETTINGS) }
                        },
                        modifier = Modifier.testTag(OTHER_APP_OVERLAY_SETTINGS_TAG),
                    ) { Text(stringResource(R.string.media_access_open_settings)) }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            OtherAppPrefs.setOverlayAsked(context)
                            next(Step.OVERLAY_SETTINGS)
                        },
                        modifier = Modifier.testTag(OTHER_APP_OVERLAY_SKIP_TAG),
                    ) {
                        Text(
                            stringResource(
                                if (notificationsOn(context)) R.string.other_app_overlay_skip else R.string.media_access_not_now,
                            ),
                        )
                    }
                },
                modifier = Modifier.testTag(OTHER_APP_OVERLAY_TAG),
            )
        }

        else -> {
            Unit
        }
    }

    if (micBlocked) {
        AlertDialog(
            onDismissRequest = { micBlocked = false },
            icon = { Icon(painterResource(R.drawable.ic_record_other_app), contentDescription = null) },
            title = { Text(stringResource(R.string.mic_off_title)) },
            text = { Text(stringResource(if (micForGood) R.string.other_app_mic_off_body else R.string.other_app_mic_needed_body)) },
            confirmButton = {
                if (micForGood) {
                    TextButton(onClick = {
                        micBlocked = false
                        val intent =
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }
                    }) { Text(stringResource(R.string.media_access_open_settings)) }
                } else {
                    TextButton(onClick = { micBlocked = false }) { Text(stringResource(R.string.action_close)) }
                }
            },
            dismissButton =
                if (micForGood) {
                    { TextButton(onClick = { micBlocked = false }) { Text(stringResource(R.string.action_close)) } }
                } else {
                    null
                },
            modifier = Modifier.testTag(OTHER_APP_MIC_OFF_TAG),
        )
    }

    return { trackId, atMs ->
        target = OtherAppTarget.encode(trackId, atMs)
        step = Step.EXPLAIN
    }
}

/** The next step, for the launchers made before it. */
private class Proceed {
    var to: (Step) -> Unit = {}
}

/** Whether ClearMovie's notifications show (the notification's Record and Stop). */
private fun notificationsOn(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

private fun granted(
    context: Context,
    permission: String,
): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** The row and start of the session being asked for, as saved text. */
private object OtherAppTarget {
    fun encode(
        trackId: TrackId,
        atMs: Long,
    ) = "$atMs:${trackId.value}"

    fun decode(text: String?): Pair<TrackId, Long>? =
        text?.let {
            runCatching {
                val (ms, id) = it.split(':', limit = 2)
                TrackId(id) to ms.toLong().coerceAtLeast(0)
            }.getOrNull()
        }
}

/** Questions asked once ever: the floating button's permission, and notifications for this feature. */
internal object OtherAppPrefs {
    private const val FILE = "other_app"
    private const val OVERLAY_ASKED = "overlay_asked"
    private const val NOTIFICATIONS_ASKED = "notifications_asked"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun overlayAsked(context: Context) = prefs(context).getBoolean(OVERLAY_ASKED, false)

    fun setOverlayAsked(context: Context) = prefs(context).edit().putBoolean(OVERLAY_ASKED, true).apply()

    fun notificationsAsked(context: Context) = prefs(context).getBoolean(NOTIFICATIONS_ASKED, false)

    fun setNotificationsAsked(context: Context) = prefs(context).edit().putBoolean(NOTIFICATIONS_ASKED, true).apply()
}

private tailrec fun Context.findActivityForCapture(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivityForCapture()
        else -> null
    }
