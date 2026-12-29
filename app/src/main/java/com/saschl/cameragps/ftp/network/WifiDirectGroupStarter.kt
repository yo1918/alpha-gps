/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.network

import com.saschl.cameragps.ftp.state.WifiDirectBand
import java.net.Inet4Address

internal const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
internal const val API_LEVEL_LOCAL_NETWORK = 37

internal fun isLocalNetworkPermissionRequired(sdkInt: Int): Boolean =
    sdkInt >= API_LEVEL_LOCAL_NETWORK

internal fun isLocalNetworkPermissionGranted(
    sdkInt: Int,
    isGranted: (String) -> Boolean,
): Boolean = !isLocalNetworkPermissionRequired(sdkInt) || isGranted(PERMISSION_ACCESS_LOCAL_NETWORK)

sealed interface CreateGroupOutcome {
    data object Success : CreateGroupOutcome
    data class Failure(val reason: Int) : CreateGroupOutcome
    data object TimedOut : CreateGroupOutcome
}

sealed interface WifiDirectAttempt {
    data class Config(val band: WifiDirectBand) : WifiDirectAttempt
    data object Legacy : WifiDirectAttempt

    val bandLabel: String
        get() = when (this) {
            is Config -> when (band) {
                WifiDirectBand.BAND_5GHZ -> "5 GHz"
                WifiDirectBand.BAND_2GHZ -> "2.4 GHz"
                WifiDirectBand.AUTO -> "Auto"
            }

            Legacy -> "Auto"
        }
}

data class WifiDirectVerifiedGroup(
    val bindAddress: Inet4Address,
    val networkName: String?,
    val passphrase: String?,
    val bandLabel: String,
    val attempt: WifiDirectAttempt,
    val usedAutoBandFallback: Boolean,
)

sealed interface WifiDirectStartResult {
    data class Success(val group: WifiDirectVerifiedGroup) : WifiDirectStartResult
    data class Failure(
        val lastOutcome: CreateGroupOutcome,
        val verifiedGroupMissing: Boolean = false,
    ) : WifiDirectStartResult
}

object WifiDirectGroupStarter {
    const val P2P_ERROR = 0
    const val P2P_UNSUPPORTED = 1
    const val P2P_BUSY = 2

    const val DEFAULT_VERIFY_WINDOW_MS = 3_000L
    const val DEFAULT_SUCCESS_VERIFY_WINDOW_MS = 6_000L
    const val DEFAULT_POLL_INTERVAL_MS = 150L

    fun buildFallbackCandidates(
        requestedBand: WifiDirectBand,
        supportsConfig: Boolean = true,
    ): List<WifiDirectAttempt> {
        if (!supportsConfig) {
            return listOf(WifiDirectAttempt.Legacy)
        }
        return buildList {
            add(WifiDirectAttempt.Config(requestedBand))
            if (requestedBand != WifiDirectBand.AUTO) {
                add(WifiDirectAttempt.Config(WifiDirectBand.AUTO))
            }
            if (requestedBand != WifiDirectBand.BAND_2GHZ) {
                add(WifiDirectAttempt.Config(WifiDirectBand.BAND_2GHZ))
            }
            add(WifiDirectAttempt.Legacy)
        }
    }

    suspend fun start(
        requestedBand: WifiDirectBand,
        supportsConfig: Boolean = true,
        verifyWindowMs: Long = DEFAULT_VERIFY_WINDOW_MS,
        successVerifyWindowMs: Long = DEFAULT_SUCCESS_VERIFY_WINDOW_MS,
        pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
        createGroup: suspend (WifiDirectAttempt) -> CreateGroupOutcome,
        verifyGroup: suspend (WifiDirectAttempt) -> WifiDirectVerifiedGroup?,
        removeExistingGroup: suspend () -> Unit,
        waitForSignalOrTimeout: suspend (Long) -> Unit,
        clockMs: () -> Long = System::currentTimeMillis,
        onLog: (String) -> Unit = {},
    ): WifiDirectStartResult {
        val candidates = buildFallbackCandidates(requestedBand, supportsConfig)
        var lastOutcome: CreateGroupOutcome = CreateGroupOutcome.Failure(P2P_ERROR)

        for ((index, attempt) in candidates.withIndex()) {
            val outcome = createGroup(attempt)
            lastOutcome = outcome

            if (outcome is CreateGroupOutcome.Failure && outcome.reason == P2P_UNSUPPORTED) {
                onLog("Wi-Fi Direct unsupported (reason=${outcome.reason}) on attempt=$attempt")
                return WifiDirectStartResult.Failure(
                    lastOutcome = outcome,
                    verifiedGroupMissing = false,
                )
            }

            if (outcome !is CreateGroupOutcome.Success) {
                onLog("createGroup returned $outcome for $attempt; verifying actual group formation")
            }

            val windowMs = if (outcome is CreateGroupOutcome.Success) {
                successVerifyWindowMs
            } else {
                verifyWindowMs
            }
            val deadlineMs = clockMs() + windowMs

            while (true) {
                val verified = verifyGroup(attempt)
                if (verified != null) {
                    if (outcome !is CreateGroupOutcome.Success) {
                        onLog(
                            "Wi-Fi Direct group verified despite createGroup outcome=$outcome on $attempt",
                        )
                    }
                    return WifiDirectStartResult.Success(verified)
                }
                val remainingMs = deadlineMs - clockMs()
                if (remainingMs <= 0L) {
                    break
                }
                waitForSignalOrTimeout(minOf(pollIntervalMs, remainingMs))
            }

            if (index < candidates.lastIndex) {
                onLog(
                    "No verified Wi-Fi Direct group after $attempt ($outcome); removing stale group and falling back",
                )
                removeExistingGroup()
            }
        }

        return WifiDirectStartResult.Failure(
            lastOutcome = lastOutcome,
            verifiedGroupMissing = lastOutcome is CreateGroupOutcome.Success,
        )
    }
}
