package com.pocketpaper32.service

import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {

    /**
     * Detects the device's local LAN IPv4 address, prioritizing `wlan0` (Wi-Fi)
     * and falling back to other active non-loopback IPv4 interfaces (e.g. hotspot `ap0`).
     */
    fun getLocalWlanIpv4(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }

            // 1. Strict priority for wlan0
            interfaces.firstOrNull { it.name.equals("wlan0", ignoreCase = true) }
                ?.let { firstIpv4(it) }
                ?.let { return it }

            // 2. Other Wi-Fi / hotspot interfaces (wlan*, ap*)
            interfaces.firstOrNull {
                val n = it.name.lowercase()
                n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan")
            }?.let { firstIpv4(it) }?.let { return it }

            // 3. Any remaining non-cellular active IPv4 interface
            interfaces.firstOrNull {
                val n = it.name.lowercase()
                !n.startsWith("rmnet") && !n.startsWith("ccmni") && !n.startsWith("tun")
            }?.let { firstIpv4(it) }?.let { return it }

            "127.0.0.1"
        } catch (_: Throwable) {
            "127.0.0.1"
        }
    }

    fun readServerPort(serverDir: File, defaultPort: Int = 25565): Int {
        return try {
            val props = File(serverDir, "server.properties")
            if (!props.exists()) return defaultPort
            val line = props.useLines { lines ->
                lines.firstOrNull { it.trim().startsWith("server-port=") }
            } ?: return defaultPort
            line.substringAfter("server-port=").trim().toIntOrNull() ?: defaultPort
        } catch (_: Throwable) {
            defaultPort
        }
    }

    private fun firstIpv4(iface: NetworkInterface): String? {
        return iface.inetAddresses.toList()
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
    }
}
