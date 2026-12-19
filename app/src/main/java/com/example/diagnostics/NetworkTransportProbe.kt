package com.example.diagnostics

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.model.NetworkEndpoint
import com.example.data.model.ProbeResult
import com.example.data.model.TransportType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

object NetworkTransportProbe {

    fun discoverLocalEndpoints(context: Context, port: Int = 7777): List<NetworkEndpoint> {
        val results = mutableListOf<NetworkEndpoint>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeCaps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val vpnActive = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (nif in interfaces) {
                try {
                    if (!nif.isUp || nif.isLoopback) continue
                    val name = nif.name.orEmpty()
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                        val host = addr.hostAddress?.substringBefore("%") ?: continue

                        when (addr) {
                            is Inet4Address -> {
                                val isVpnName = name.startsWith("tun") || name.startsWith("wg") ||
                                    name.startsWith("zt") || name.startsWith("tap")
                                val isCgnat = isTailscaleCgnat(host)
                                val type = if (isVpnName || isCgnat || (vpnActive && !name.startsWith("wlan"))) {
                                    TransportType.MESH_VPN
                                } else {
                                    TransportType.LAN
                                }
                                val detail = when (type) {
                                    TransportType.MESH_VPN -> if (isCgnat) "Detected Tailscale/CGNAT tunnel ($name)" else "Virtual VPN interface ($name)"
                                    TransportType.LAN -> "Direct Wi-Fi / Hotspot LAN ($name)"
                                    else -> name
                                }
                                results.add(
                                    NetworkEndpoint(
                                        id = "${name}_$host",
                                        interfaceName = name,
                                        address = host,
                                        port = port,
                                        transportType = type,
                                        detail = detail
                                    )
                                )
                            }
                            is Inet6Address -> {
                                if (!addr.isSiteLocalAddress && !addr.isUniqueLocalIpv6()) {
                                    results.add(
                                        NetworkEndpoint(
                                            id = "${name}_$host",
                                            interfaceName = name,
                                            address = host,
                                            port = port,
                                            transportType = TransportType.IPV6,
                                            detail = "Public IPv6 ($name) — verify Terraria 1.4.6 support"
                                        )
                                    )
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Skip restricted or transient virtual interface without dropping others
                }
            }
        } catch (_: Exception) {
            // Return whatever endpoints were safely enumerated
        }

        return results.sortedBy { endpointPriority(it.transportType) }
    }

    suspend fun probeTcpEndpoint(host: String, port: Int = 7777, timeoutMs: Int = 3000): ProbeResult =
        withContext(Dispatchers.IO) {
            val cleanHost = host.trim().removePrefix("[").removeSuffix("]")
            val formattedHost = if (cleanHost.contains(":")) "[$cleanHost]" else cleanHost
            val label = "$formattedHost:$port"
            if (cleanHost.isBlank()) {
                return@withContext ProbeResult(
                    endpoint = label,
                    reachable = false,
                    message = "No endpoint IP provided to probe.",
                    checkedAtMs = System.currentTimeMillis()
                )
            }
            if (port !in 1..65535) {
                return@withContext ProbeResult(
                    endpoint = label,
                    reachable = false,
                    message = "Port must be between 1 and 65535.",
                    checkedAtMs = System.currentTimeMillis()
                )
            }
            val start = System.currentTimeMillis()
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(cleanHost, port), timeoutMs)
                }
                val rtt = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                ProbeResult(
                    endpoint = label,
                    reachable = true,
                    latencyMs = rtt,
                    message = "TCP port $port accepted connection (${rtt} ms).",
                    checkedAtMs = System.currentTimeMillis()
                )
            } catch (e: Exception) {
                ProbeResult(
                    endpoint = label,
                    reachable = false,
                    latencyMs = null,
                    message = "Unreachable on port $port: ${e.message ?: e.javaClass.simpleName}",
                    checkedAtMs = System.currentTimeMillis()
                )
            }
        }

    private fun isTailscaleCgnat(ipv4: String): Boolean {
        val parts = ipv4.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return parts[0] == 100 && parts[1] in 64..127
    }

    private fun Inet6Address.isUniqueLocalIpv6(): Boolean {
        val first = address.firstOrNull()?.toInt()?.and(0xFF) ?: return false
        return first == 0xFC || first == 0xFD
    }

    private fun endpointPriority(type: TransportType): Int = when (type) {
        TransportType.LAN -> 0
        TransportType.MESH_VPN -> 1
        TransportType.MANUAL -> 2
        TransportType.IPV6 -> 3
        TransportType.NONE -> 4
    }
}
