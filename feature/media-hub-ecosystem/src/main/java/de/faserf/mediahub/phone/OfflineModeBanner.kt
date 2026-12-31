// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import de.faserf.mediahub.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class NetworkConnectivityState(
    val isOnline: Boolean = true,
    val isDataSaver: Boolean = false,
)

@Composable
fun rememberNetworkConnectivity(): State<NetworkConnectivityState> {
    val ctx = LocalContext.current
    val cm = remember(ctx) { ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager }
    val state = remember { mutableStateOf(readConnectivity(cm)) }
    DisposableEffect(cm) {
        if (cm == null) return@DisposableEffect onDispose {}
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                state.value = readConnectivity(cm)
            }

            override fun onLost(network: Network) {
                state.value = readConnectivity(cm)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                state.value = readConnectivity(cm)
            }
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(req, cb) }
        onDispose { runCatching { cm.unregisterNetworkCallback(cb) } }
    }
    return state
}

private fun readConnectivity(cm: ConnectivityManager?): NetworkConnectivityState {
    if (cm == null) return NetworkConnectivityState(isOnline = true, isDataSaver = false)
    val active = cm.activeNetwork
    val caps = active?.let { cm.getNetworkCapabilities(it) }
    val online = caps != null &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    val dataSaver = cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    return NetworkConnectivityState(isOnline = online, isDataSaver = dataSaver)
}

@Composable
fun OfflineModeBanner(modifier: Modifier = Modifier) {
    val net by rememberNetworkConnectivity()
    var dismissed by remember { mutableStateOf(false) }
    if (net.isOnline && dismissed) dismissed = false
    AnimatedVisibility(
        visible = !net.isOnline && !dismissed,
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut(),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xE67C2D12))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = Color(0xFFFED7AA))
            Text(
                "Offline Mode — playing cached & local audio",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { dismissed = true }) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss offline banner", tint = Color.White)
            }
        }
    }
}

@Composable
fun OfflineActionModal(
    actionLabel: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.CloudOff, contentDescription = null) },
        title = { Text(stringResource(R.string.media_you_are_offline)) },
        text = { Text("\"$actionLabel\" requires an internet connection. Cached tracks and local audio remain available.") },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("OK") }
        },
    )
}
