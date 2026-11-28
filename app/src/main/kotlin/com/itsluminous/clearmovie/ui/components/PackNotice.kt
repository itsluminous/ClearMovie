package com.itsluminous.clearmovie.ui.components

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.itsluminous.clearmovie.R

/** Whether the phone is online now, whether that is mobile data, and whether it is metered at all. */
internal data class NetworkNow(
    val connected: Boolean,
    val cellular: Boolean,
    val metered: Boolean,
)

/** [NetworkNow], kept up to date while on screen. */
@Composable
internal fun rememberNetwork(): NetworkNow {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }

    fun now(): NetworkNow {
        val caps = manager?.let { m -> m.activeNetwork?.let { m.getNetworkCapabilities(it) } }
        // Validated, as WorkManager waits for: a Wi-Fi sign-in page is not a connection yet.
        val connected =
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return NetworkNow(
            connected,
            connected && caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
            connected && caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true,
        )
    }
    var state by remember { mutableStateOf(now()) }
    DisposableEffect(manager) {
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    state = now()
                }

                override fun onLost(network: Network) {
                    state = now()
                }
            }
        val registered = runCatching { manager?.registerDefaultNetworkCallback(callback) }.isSuccess && manager != null
        onDispose { if (registered) runCatching { manager?.unregisterNetworkCallback(callback) } }
    }
    return state
}

/**
 * What to know before a voice pack download (cm-voice-pack-download; the editor's
 * dialog and, since cm-hindi-hd-choice, Settings' Hindi HD): that the phone must
 * free [room] bytes first (an error), that there is no connection, or that it is
 * on mobile data or a metered connection, with the [downloadBytes] it uses. Nothing
 * on an unmetered connection with room.
 */
@Composable
internal fun PackDownloadNotice(
    network: NetworkNow,
    downloadBytes: Long,
    room: Long,
    size: (Long) -> String,
    modifier: Modifier = Modifier,
) {
    val (text, error) =
        when {
            room > 0 -> stringResource(R.string.pack_error_space, size(room)) to true
            !network.connected -> stringResource(R.string.pack_offline) to false
            network.cellular -> stringResource(R.string.pack_mobile_data, size(downloadBytes)) to false
            network.metered -> stringResource(R.string.pack_metered, size(downloadBytes)) to false
            else -> return
        }
    Text(
        text,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
