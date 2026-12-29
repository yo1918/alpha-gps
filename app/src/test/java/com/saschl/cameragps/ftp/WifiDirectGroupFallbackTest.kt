/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp

import com.saschl.cameragps.ftp.network.CreateGroupOutcome
import com.saschl.cameragps.ftp.network.PERMISSION_ACCESS_LOCAL_NETWORK
import com.saschl.cameragps.ftp.network.WifiDirectAttempt
import com.saschl.cameragps.ftp.network.WifiDirectGroupStarter
import com.saschl.cameragps.ftp.network.WifiDirectStartResult
import com.saschl.cameragps.ftp.network.WifiDirectVerifiedGroup
import com.saschl.cameragps.ftp.network.isLocalNetworkPermissionGranted
import com.saschl.cameragps.ftp.network.isLocalNetworkPermissionRequired
import com.saschl.cameragps.ftp.state.WifiDirectBand
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class WifiDirectGroupFallbackTest {

    private val goIp: Inet4Address = InetAddress.getByName("192.168.49.1") as Inet4Address

    private fun verifiedGroup(
        attempt: WifiDirectAttempt,
        requestedBand: WifiDirectBand,
        ssid: String = "DIRECT-AG-AlphaGPS",
        passphrase: String = "12345678",
    ): WifiDirectVerifiedGroup = WifiDirectVerifiedGroup(
        bindAddress = goIp,
        networkName = ssid,
        passphrase = passphrase,
        bandLabel = attempt.bandLabel,
        attempt = attempt,
        usedAutoBandFallback = requestedBand == WifiDirectBand.BAND_5GHZ &&
            attempt != WifiDirectAttempt.Config(WifiDirectBand.BAND_5GHZ),
    )

    @Test
    fun buildFallbackCandidatesFollowsExpectedOrder() {
        assertEquals(
            listOf(
                WifiDirectAttempt.Config(WifiDirectBand.BAND_5GHZ),
                WifiDirectAttempt.Config(WifiDirectBand.AUTO),
                WifiDirectAttempt.Config(WifiDirectBand.BAND_2GHZ),
                WifiDirectAttempt.Legacy,
            ),
            WifiDirectGroupStarter.buildFallbackCandidates(WifiDirectBand.BAND_5GHZ),
        )

        assertEquals(
            listOf(
                WifiDirectAttempt.Config(WifiDirectBand.BAND_2GHZ),
                WifiDirectAttempt.Config(WifiDirectBand.AUTO),
                WifiDirectAttempt.Legacy,
            ),
            WifiDirectGroupStarter.buildFallbackCandidates(WifiDirectBand.BAND_2GHZ),
        )

        assertEquals(
            listOf(
                WifiDirectAttempt.Config(WifiDirectBand.AUTO),
                WifiDirectAttempt.Config(WifiDirectBand.BAND_2GHZ),
                WifiDirectAttempt.Legacy,
            ),
            WifiDirectGroupStarter.buildFallbackCandidates(WifiDirectBand.AUTO),
        )

        assertEquals(
            listOf(WifiDirectAttempt.Legacy),
            WifiDirectGroupStarter.buildFallbackCandidates(
                requestedBand = WifiDirectBand.BAND_5GHZ,
                supportsConfig = false,
            ),
        )
    }

    @Test
    fun falseFailureZeroSucceedsWithoutFallbackOrRemoveGroup() = runBlocking {
        var nowMs = 0L
        val attempts = mutableListOf<WifiDirectAttempt>()
        var removeCount = 0
        var verifyChecks = 0

        val result = WifiDirectGroupStarter.start(
            requestedBand = WifiDirectBand.BAND_5GHZ,
            verifyWindowMs = 3_000L,
            pollIntervalMs = 150L,
            createGroup = { attempt ->
                attempts.add(attempt)
                CreateGroupOutcome.Failure(WifiDirectGroupStarter.P2P_ERROR)
            },
            verifyGroup = { attempt ->
                verifyChecks++
                // Simulates Fold8 Android 17: group appears ~110ms after false onFailure(0).
                if (nowMs >= 150L) {
                    verifiedGroup(
                        attempt = attempt,
                        requestedBand = WifiDirectBand.BAND_5GHZ,
                        ssid = "DIRECT-AG-Fold8",
                        passphrase = "secretpassword",
                    )
                } else {
                    null
                }
            },
            removeExistingGroup = { removeCount++ },
            waitForSignalOrTimeout = { step -> nowMs += step },
            clockMs = { nowMs },
        )

        assertTrue(result is WifiDirectStartResult.Success)
        val group = (result as WifiDirectStartResult.Success).group
        assertEquals(listOf(WifiDirectAttempt.Config(WifiDirectBand.BAND_5GHZ)), attempts)
        assertEquals(0, removeCount)
        assertTrue(verifyChecks >= 2)
        assertEquals("DIRECT-AG-Fold8", group.networkName)
        assertEquals("secretpassword", group.passphrase)
        assertEquals("5 GHz", group.bandLabel)
        assertFalse(group.usedAutoBandFallback)
    }

    @Test
    fun busyFailureSucceedsWhenGroupActuallyForms() = runBlocking {
        var nowMs = 0L
        val attempts = mutableListOf<WifiDirectAttempt>()
        var removeCount = 0

        val result = WifiDirectGroupStarter.start(
            requestedBand = WifiDirectBand.BAND_5GHZ,
            verifyWindowMs = 3_000L,
            pollIntervalMs = 150L,
            createGroup = { attempt ->
                attempts.add(attempt)
                CreateGroupOutcome.Failure(WifiDirectGroupStarter.P2P_BUSY)
            },
            verifyGroup = { attempt ->
                if (nowMs >= 300L) {
                    verifiedGroup(attempt = attempt, requestedBand = WifiDirectBand.BAND_5GHZ)
                } else {
                    null
                }
            },
            removeExistingGroup = { removeCount++ },
            waitForSignalOrTimeout = { step -> nowMs += step },
            clockMs = { nowMs },
        )

        assertTrue(result is WifiDirectStartResult.Success)
        assertEquals(listOf(WifiDirectAttempt.Config(WifiDirectBand.BAND_5GHZ)), attempts)
        assertEquals(0, removeCount)
        assertFalse((result as WifiDirectStartResult.Success).group.usedAutoBandFallback)
    }

    @Test
    fun fallsBackSequentiallyThroughAutoTwoGhzAndLegacyWhenNoGroupForms() = runBlocking {
        var nowMs = 0L
        val attempts = mutableListOf<WifiDirectAttempt>()
        val removalsAfterAttempt = mutableListOf<WifiDirectAttempt>()

        val result = WifiDirectGroupStarter.start(
            requestedBand = WifiDirectBand.BAND_5GHZ,
            verifyWindowMs = 600L,
            pollIntervalMs = 150L,
            createGroup = { attempt ->
                attempts.add(attempt)
                if (attempt == WifiDirectAttempt.Legacy) {
                    CreateGroupOutcome.Success
                } else {
                    CreateGroupOutcome.Failure(WifiDirectGroupStarter.P2P_ERROR)
                }
            },
            verifyGroup = { attempt ->
                if (attempt == WifiDirectAttempt.Legacy) {
                    verifiedGroup(attempt = attempt, requestedBand = WifiDirectBand.BAND_5GHZ)
                } else {
                    null
                }
            },
            removeExistingGroup = {
                removalsAfterAttempt.add(attempts.last())
            },
            waitForSignalOrTimeout = { step -> nowMs += step },
            clockMs = { nowMs },
        )

        val expectedFallbackOrder = listOf(
            WifiDirectAttempt.Config(WifiDirectBand.BAND_5GHZ),
            WifiDirectAttempt.Config(WifiDirectBand.AUTO),
            WifiDirectAttempt.Config(WifiDirectBand.BAND_2GHZ),
            WifiDirectAttempt.Legacy,
        )
        assertEquals(expectedFallbackOrder, attempts)
        assertEquals(expectedFallbackOrder.dropLast(1), removalsAfterAttempt)
        assertTrue(result is WifiDirectStartResult.Success)
        val group = (result as WifiDirectStartResult.Success).group
        assertEquals(WifiDirectAttempt.Legacy, group.attempt)
        assertTrue(group.usedAutoBandFallback)
    }

    @Test
    fun timedOutOutcomeIsDistinctFromFailureZero() = runBlocking {
        var nowMs = 0L
        val attempts = mutableListOf<WifiDirectAttempt>()
        var removeCount = 0

        val result = WifiDirectGroupStarter.start(
            requestedBand = WifiDirectBand.BAND_5GHZ,
            verifyWindowMs = 300L,
            pollIntervalMs = 150L,
            createGroup = { attempt ->
                attempts.add(attempt)
                CreateGroupOutcome.TimedOut
            },
            verifyGroup = { null },
            removeExistingGroup = { removeCount++ },
            waitForSignalOrTimeout = { step -> nowMs += step },
            clockMs = { nowMs },
        )

        assertTrue(result is WifiDirectStartResult.Failure)
        val failure = result as WifiDirectStartResult.Failure
        assertEquals(CreateGroupOutcome.TimedOut, failure.lastOutcome)
        assertNotEquals(
            CreateGroupOutcome.Failure(WifiDirectGroupStarter.P2P_ERROR),
            failure.lastOutcome,
        )
        assertFalse(failure.verifiedGroupMissing)
        assertEquals(4, attempts.size)
        assertEquals(3, removeCount)
    }

    @Test
    fun unsupportedFailureStopsImmediatelyWithoutPollingOrRemoval() = runBlocking {
        val attempts = mutableListOf<WifiDirectAttempt>()
        var verifyCount = 0
        var removeCount = 0

        val result = WifiDirectGroupStarter.start(
            requestedBand = WifiDirectBand.BAND_5GHZ,
            createGroup = { attempt ->
                attempts.add(attempt)
                CreateGroupOutcome.Failure(WifiDirectGroupStarter.P2P_UNSUPPORTED)
            },
            verifyGroup = {
                verifyCount++
                null
            },
            removeExistingGroup = { removeCount++ },
            waitForSignalOrTimeout = {},
        )

        assertTrue(result is WifiDirectStartResult.Failure)
        assertEquals(
            CreateGroupOutcome.Failure(WifiDirectGroupStarter.P2P_UNSUPPORTED),
            (result as WifiDirectStartResult.Failure).lastOutcome,
        )
        assertEquals(listOf(WifiDirectAttempt.Config(WifiDirectBand.BAND_5GHZ)), attempts)
        assertEquals(0, verifyCount)
        assertEquals(0, removeCount)
    }

    @Test
    fun localNetworkPermissionRequiredOnlyOnApi37AndAbove() {
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", PERMISSION_ACCESS_LOCAL_NETWORK)

        assertFalse(isLocalNetworkPermissionRequired(36))
        assertTrue(isLocalNetworkPermissionRequired(37))
        assertTrue(isLocalNetworkPermissionRequired(38))

        assertTrue(isLocalNetworkPermissionGranted(36) { false })
        assertFalse(isLocalNetworkPermissionGranted(37) { false })
        assertTrue(
            isLocalNetworkPermissionGranted(37) { perm ->
                perm == PERMISSION_ACCESS_LOCAL_NETWORK
            },
        )
        assertFalse(
            isLocalNetworkPermissionGranted(37) { perm ->
                perm == "android.permission.NEARBY_WIFI_DEVICES"
            },
        )
    }
}
