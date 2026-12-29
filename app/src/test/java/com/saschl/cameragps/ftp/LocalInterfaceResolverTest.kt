/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp

import com.saschl.cameragps.ftp.network.LocalInterfaceResolver
import com.saschl.cameragps.ftp.network.NetworkInterfaceCandidate
import com.saschl.cameragps.ftp.state.FtpNetworkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class LocalInterfaceResolverTest {

    private fun candidate(
        name: String,
        ip: String,
        isUp: Boolean = true,
        isLoopback: Boolean = false,
    ): NetworkInterfaceCandidate {
        val addr = InetAddress.getByName(ip) as Inet4Address
        return NetworkInterfaceCandidate(
            interfaceName = name,
            address = addr,
            isUp = isUp,
            isLoopback = isLoopback,
        )
    }

    @Test
    fun blocksCellularVpnLoopbackLinkLocalAndUnspecified() {
        val candidates = listOf(
            candidate("rmnet0", "10.123.45.67"),
            candidate("ccmni0", "10.10.10.2"),
            candidate("wwan0", "100.64.1.2"),
            candidate("pdp_ip0", "10.1.2.3"),
            candidate("qmi0", "10.2.3.4"),
            candidate("tun0", "10.8.0.2"),
            candidate("ppp0", "172.16.0.5"),
            candidate("wg0", "10.99.0.2"),
            candidate("lo", "127.0.0.1", isLoopback = true),
            candidate("wlan0", "169.254.12.34"),
            candidate("wlan0", "0.0.0.0"),
        )

        assertNull(LocalInterfaceResolver.selectLocalIpv4(candidates, FtpNetworkMode.WIFI_DIRECT_GO))
        assertNull(LocalInterfaceResolver.selectLocalIpv4(candidates, FtpNetworkMode.LOCAL_ONLY_HOTSPOT))
        assertNull(LocalInterfaceResolver.selectLocalIpv4(candidates, FtpNetworkMode.EXISTING_WIFI))
    }

    @Test
    fun prioritizesWifiDirectGoAddressOnP2pInterface() {
        val candidates = listOf(
            candidate("rmnet0", "10.123.45.67"),
            candidate("tun0", "10.8.0.2"),
            candidate("wlan0", "192.168.0.45"),
            candidate("swlan0", "192.168.43.1"),
            candidate("p2p-wlan0-0", "192.168.49.10"),
            candidate("p2p-wlan0-0", "192.168.49.1"),
        )

        val selected = LocalInterfaceResolver.selectLocalIpv4(candidates, FtpNetworkMode.WIFI_DIRECT_GO)
        assertEquals("p2p-wlan0-0", selected?.interfaceName)
        assertEquals("192.168.49.1", selected?.address?.hostAddress)
    }

    @Test
    fun prioritizesSoftApForLocalOnlyHotspotAndWlanForExistingWifi() {
        val candidates = listOf(
            candidate("wlan0", "192.168.1.20"),
            candidate("swlan0", "192.168.43.1"),
            candidate("rmnet0", "10.0.0.1"),
        )

        val hotspot = LocalInterfaceResolver.selectLocalIpv4(candidates, FtpNetworkMode.LOCAL_ONLY_HOTSPOT)
        assertEquals("swlan0", hotspot?.interfaceName)
        assertEquals("192.168.43.1", hotspot?.address?.hostAddress)

        val existing = LocalInterfaceResolver.selectLocalIpv4(candidates, FtpNetworkMode.EXISTING_WIFI)
        assertEquals("wlan0", existing?.interfaceName)
        assertEquals("192.168.1.20", existing?.address?.hostAddress)
    }
}
