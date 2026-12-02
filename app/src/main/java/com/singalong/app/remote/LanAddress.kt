package com.singalong.app.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address

internal data class LanBinding(val address: String, val network: Network)
internal fun lanBinding(context: Context): LanBinding? {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager.activeNetwork ?: return null
    val capabilities = manager.getNetworkCapabilities(network) ?: return null
    if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
    val address = manager.getLinkProperties(network)?.linkAddresses?.map { it.address }
        ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress && !it.isLoopbackAddress } ?: return null
    return LanBinding(address.hostAddress!!, network)
}

data class RoomUiState(
    val active: Boolean = false, val starting: Boolean = false, val url: String = "", val code: String = "",
    val codeExpiresAt: Long = 0, val guests: Int = 0, val shareLyrics: Boolean = true,
)
