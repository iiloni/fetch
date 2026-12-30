package org.iloni.fetch.ui.translate

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** What the device's connection means for a download. */
internal enum class Connection { None, Metered, Free }

/** The device's connection, followed while this is composed. */
@Composable
internal fun rememberConnection(): Connection {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    var connection by remember(manager) { mutableStateOf(manager.connection()) }
    DisposableEffect(manager) {
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    connection =
                        if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                            Connection.Free
                        } else {
                            Connection.Metered
                        }
                }

                override fun onLost(network: Network) {
                    connection = Connection.None
                }
            }
        manager.registerDefaultNetworkCallback(callback)
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    return connection
}

/** Without a network Android calls it metered too. */
private fun ConnectivityManager.connection(): Connection =
    when {
        activeNetwork == null -> Connection.None
        isActiveNetworkMetered -> Connection.Metered
        else -> Connection.Free
    }
