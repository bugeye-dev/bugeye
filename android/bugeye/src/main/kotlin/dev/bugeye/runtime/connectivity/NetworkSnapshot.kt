package dev.bugeye.runtime.connectivity

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import java.net.Inet4Address
import java.net.Inet6Address
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the device says about its current network, before any probe. */
internal data class NetworkSnapshot(
    val connected: Boolean = false,
    val transports: List<String> = emptyList(),
    /** Null before Android 6, which cannot say. */
    val validated: Boolean? = false,
    val metered: Boolean = false,
    val vpn: Boolean = false,
    val ipv4: Boolean = false,
    val ipv6: Boolean = false,
) {
    /** One headline, such as "Wi-Fi" or "Cellular + VPN". */
    val headline: String
        get() = when {
            !connected -> "No network"
            transports.isEmpty() -> "Connected"
            else -> transports.joinToString(" + ")
        }

    /** Label and value pairs, in the order the screen and the report show them. */
    fun rows(): List<Pair<String, String>> = if (!connected) {
        listOf("Network" to headline)
    } else {
        listOf(
            "Network" to headline,
            "Internet" to when (validated) {
                true -> "Reachable (validated by Android)"
                false -> "Not confirmed by Android"
                null -> "Not reported before Android 6"
            },
            "Metered" to if (metered) "Yes" else "No",
            "VPN" to if (vpn) "On" else "Off",
            "Addresses" to listOfNotNull("IPv4".takeIf { ipv4 }, "IPv6".takeIf { ipv6 }).ifEmpty { listOf("none") }
                .joinToString(" + "),
        )
    }

    fun reportLines(): List<String> = rows().map { (key, value) -> "$key: $value" }

    companion object {
        /** Maps the platform's transport ids to words. Unknown ones are left out. */
        fun transportName(transport: Int): String? = when (transport) {
            NetworkCapabilities.TRANSPORT_WIFI -> "Wi-Fi"
            NetworkCapabilities.TRANSPORT_CELLULAR -> "Cellular"
            NetworkCapabilities.TRANSPORT_ETHERNET -> "Ethernet"
            NetworkCapabilities.TRANSPORT_BLUETOOTH -> "Bluetooth"
            NetworkCapabilities.TRANSPORT_VPN -> "VPN"
            else -> null
        }
    }
}

/** Follows the default network while started. Needs only ACCESS_NETWORK_STATE. */
internal class NetworkWatcher(context: Context) {
    private val manager = context.applicationContext.getSystemService(
        Context.CONNECTIVITY_SERVICE,
    ) as ConnectivityManager
    private val mutable = MutableStateFlow(read())
    val snapshot: StateFlow<NetworkSnapshot> = mutable

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refresh()
    }

    private var registered = false

    fun start() {
        if (registered) return
        registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager.registerDefaultNetworkCallback(callback)
            } else {
                // Before 24 there is no default-network callback; any change just triggers a re-read.
                manager.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
            }
        }.isSuccess
        refresh()
    }

    fun stop() {
        if (!registered) return
        registered = false
        runCatching { manager.unregisterNetworkCallback(callback) }
    }

    private fun refresh() {
        mutable.value = read()
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun read(): NetworkSnapshot = runCatching {
        val network = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            manager.activeNetwork
        } else {
            manager.allNetworks.firstOrNull { manager.getNetworkInfo(it)?.isConnected == true }
        } ?: return NetworkSnapshot()
        val caps = manager.getNetworkCapabilities(network) ?: return NetworkSnapshot()
        val addresses = manager.getLinkProperties(network)?.linkAddresses.orEmpty().map { it.address }
        NetworkSnapshot(
            connected = true,
            transports = TRANSPORTS.filter { caps.hasTransport(it) }.mapNotNull(NetworkSnapshot::transportName),
            validated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } else {
                null
            },
            metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            ipv4 = addresses.any { it is Inet4Address },
            ipv6 = addresses.any { it is Inet6Address && !it.isLinkLocalAddress },
        )
    }.getOrDefault(NetworkSnapshot())

    private companion object {
        val TRANSPORTS = listOf(
            NetworkCapabilities.TRANSPORT_WIFI,
            NetworkCapabilities.TRANSPORT_CELLULAR,
            NetworkCapabilities.TRANSPORT_ETHERNET,
            NetworkCapabilities.TRANSPORT_BLUETOOTH,
            NetworkCapabilities.TRANSPORT_VPN,
        )
    }
}
