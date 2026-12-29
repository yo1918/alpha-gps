/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.network

import com.saschl.cameragps.ftp.state.FtpNetworkMode
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

data class NetworkInterfaceCandidate(
    val interfaceName: String,
    val address: Inet4Address,
    val isUp: Boolean = true,
    val isLoopback: Boolean = false,
)

object LocalInterfaceResolver {

    const val WIFI_DIRECT_DEFAULT_GO_IP = "192.168.49.1"

    private val BLOCKED_PREFIXES = listOf(
        "rmnet",
        "ccmni",
        "wwan",
        "pdp",
        "qmi",
        "tun",
        "ppp",
        "wg",
        "lo",
        "dummy",
        "sit",
        "ip6tnl",
    )

    fun isBlockedInterfaceName(interfaceName: String): Boolean {
        val lower = interfaceName.lowercase(Locale.US)
        return BLOCKED_PREFIXES.any { prefix -> lower.startsWith(prefix) }
    }

    fun isBlockedAddress(hostAddress: String): Boolean {
        return hostAddress == "0.0.0.0" ||
            hostAddress.startsWith("127.") ||
            hostAddress.startsWith("169.254.") ||
            isMulticastIpv4(hostAddress)
    }

    private fun isMulticastIpv4(hostAddress: String): Boolean {
        val firstOctet = hostAddress.substringBefore('.').toIntOrNull() ?: return false
        return firstOctet in 224..239
    }

    fun selectLocalIpv4(
        candidates: List<NetworkInterfaceCandidate>,
        mode: FtpNetworkMode,
    ): NetworkInterfaceCandidate? {
        val eligible = candidates.filter { candidate ->
            if (!candidate.isUp || candidate.isLoopback) return@filter false
            if (isBlockedInterfaceName(candidate.interfaceName)) return@filter false
            val ip = candidate.address.hostAddress ?: return@filter false
            if (isBlockedAddress(ip)) return@filter false
            hasAllowedPrefix(candidate.interfaceName, mode)
        }

        if (eligible.isEmpty()) return null

        return eligible.minWithOrNull(
            compareBy<NetworkInterfaceCandidate> { prefixPriority(it.interfaceName, mode) }
                .thenBy { ipPriority(it.address.hostAddress.orEmpty(), mode) }
                .thenBy { it.interfaceName.lowercase(Locale.US) }
                .thenBy { it.address.hostAddress.orEmpty() },
        )
    }

    private fun hasAllowedPrefix(interfaceName: String, mode: FtpNetworkMode): Boolean {
        val lower = interfaceName.lowercase(Locale.US)
        return when (mode) {
            FtpNetworkMode.WIFI_DIRECT_GO ->
                lower.startsWith("p2p") ||
                    lower.startsWith("swlan") ||
                    lower.startsWith("ap") ||
                    lower.startsWith("softap") ||
                    lower.startsWith("wlan")

            FtpNetworkMode.LOCAL_ONLY_HOTSPOT ->
                lower.startsWith("swlan") ||
                    lower.startsWith("ap") ||
                    lower.startsWith("softap") ||
                    lower.startsWith("wlan")

            FtpNetworkMode.EXISTING_WIFI ->
                lower.startsWith("wlan") ||
                    lower.startsWith("ap") ||
                    lower.startsWith("softap") ||
                    lower.startsWith("swlan")
        }
    }

    private fun prefixPriority(interfaceName: String, mode: FtpNetworkMode): Int {
        val lower = interfaceName.lowercase(Locale.US)
        return when (mode) {
            FtpNetworkMode.WIFI_DIRECT_GO -> when {
                lower.startsWith("p2p") -> 0
                lower.startsWith("swlan") -> 1
                lower.startsWith("ap") || lower.startsWith("softap") -> 2
                lower.startsWith("wlan") -> 3
                else -> 99
            }

            FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> when {
                lower.startsWith("swlan") -> 0
                lower.startsWith("ap") || lower.startsWith("softap") -> 1
                lower.startsWith("wlan") -> 2
                else -> 99
            }

            FtpNetworkMode.EXISTING_WIFI -> when {
                lower.startsWith("wlan") -> 0
                lower.startsWith("ap") || lower.startsWith("softap") -> 1
                lower.startsWith("swlan") -> 2
                else -> 99
            }
        }
    }

    private fun ipPriority(ip: String, mode: FtpNetworkMode): Int {
        return when (mode) {
            FtpNetworkMode.WIFI_DIRECT_GO -> when {
                ip == WIFI_DIRECT_DEFAULT_GO_IP -> 0
                ip.startsWith("192.168.49.") -> 1
                else -> 2
            }

            FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> when {
                ip.startsWith("192.168.43.") || ip.startsWith("192.168.49.") -> 0
                ip.startsWith("192.168.") -> 1
                else -> 2
            }

            FtpNetworkMode.EXISTING_WIFI -> when {
                ip.startsWith("192.168.") -> 0
                ip.startsWith("10.") -> 1
                ip.startsWith("172.") -> 2
                else -> 3
            }
        }
    }

    fun collectCandidates(): List<NetworkInterfaceCandidate> {
        val result = mutableListOf<NetworkInterfaceCandidate>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }

        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            val isUp = try {
                iface.isUp
            } catch (_: Exception) {
                false
            }
            val isLoopback = try {
                iface.isLoopback
            } catch (_: Exception) {
                false
            }
            val addresses = iface.inetAddresses
            while (addresses.hasMoreElements()) {
                val addr = addresses.nextElement()
                if (addr is Inet4Address) {
                    result.add(
                        NetworkInterfaceCandidate(
                            interfaceName = iface.name.orEmpty(),
                            address = addr,
                            isUp = isUp,
                            isLoopback = isLoopback,
                        ),
                    )
                }
            }
        }
        return result
    }

    fun resolveLocalCandidate(mode: FtpNetworkMode): NetworkInterfaceCandidate? =
        selectLocalIpv4(collectCandidates(), mode)

    fun resolveLocalIpv4(mode: FtpNetworkMode): Inet4Address? =
        resolveLocalCandidate(mode)?.address
}
