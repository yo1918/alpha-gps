/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.saschl.cameragps.ftp.state.FtpNetworkMode
import com.saschl.cameragps.ftp.state.FtpSettings
import com.saschl.cameragps.ftp.state.WifiDirectBand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.net.Inet4Address
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class LocalNetworkErrorCode {
    WIFI_DISABLED,
    PERMISSION_MISSING,
    LOCAL_NETWORK_PERMISSION_MISSING,
    P2P_UNSUPPORTED,
    P2P_BUSY,
    P2P_TIMEOUT,
    P2P_FAILED,
    HOTSPOT_UNSUPPORTED,
    HOTSPOT_FAILED,
    NO_LOCAL_IP,
}

class LocalNetworkException(
    val code: LocalNetworkErrorCode,
    val reasonCode: Int? = null,
    override val message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

data class LocalNetworkInfo(
    val mode: FtpNetworkMode,
    val bindAddress: Inet4Address,
    val ssid: String?,
    val passphrase: String?,
    val bandLabel: String? = null,
    val usedAutoBandFallback: Boolean = false,
)

sealed class LocalNetworkResult {
    data class Success(val info: LocalNetworkInfo) : LocalNetworkResult()
    data class Failure(val error: LocalNetworkException) : LocalNetworkResult()
}

class LocalDirectNetworkManager(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wifiManager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val p2pManager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager

    private var p2pChannel: WifiP2pManager.Channel? = null
    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var p2pReceiver: BroadcastReceiver? = null
    private var monitorScope: CoroutineScope? = null
    private var ipRefreshJob: Job? = null

    private val p2pSignal = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    @Volatile
    private var activeInfo: LocalNetworkInfo? = null

    @Volatile
    private var activeMode: FtpNetworkMode? = null

    @Volatile
    private var ipChangedCallback: ((LocalNetworkInfo) -> Unit)? = null

    suspend fun start(
        settings: FtpSettings,
        onIpChanged: (LocalNetworkInfo) -> Unit,
    ): LocalNetworkResult {
        stopAsync()
        if (!hasLocalNetworkPermission(appContext)) {
            return LocalNetworkResult.Failure(
                LocalNetworkException(LocalNetworkErrorCode.LOCAL_NETWORK_PERMISSION_MISSING),
            )
        }
        activeMode = settings.networkMode
        ipChangedCallback = onIpChanged
        monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        return try {
            val info = when (settings.networkMode) {
                FtpNetworkMode.WIFI_DIRECT_GO -> startWifiDirectGroupOwner(settings)
                FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> startLocalOnlyHotspot()
                FtpNetworkMode.EXISTING_WIFI -> resolveExistingWifi()
            }
            activeInfo = info
            registerNetworkMonitors(settings.networkMode)
            LocalNetworkResult.Success(info)
        } catch (e: LocalNetworkException) {
            stopAsync()
            LocalNetworkResult.Failure(e)
        } catch (e: SecurityException) {
            stopAsync()
            LocalNetworkResult.Failure(
                LocalNetworkException(
                    code = LocalNetworkErrorCode.PERMISSION_MISSING,
                    message = e.message,
                    cause = e,
                ),
            )
        } catch (e: Exception) {
            stopAsync()
            LocalNetworkResult.Failure(
                LocalNetworkException(
                    code = when (settings.networkMode) {
                        FtpNetworkMode.WIFI_DIRECT_GO -> LocalNetworkErrorCode.P2P_FAILED
                        FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> LocalNetworkErrorCode.HOTSPOT_FAILED
                        FtpNetworkMode.EXISTING_WIFI -> LocalNetworkErrorCode.NO_LOCAL_IP
                    },
                    message = e.message,
                    cause = e,
                ),
            )
        }
    }

    suspend fun stopAsync() {
        val channel = detachCommonResources()
        if (channel != null && p2pManager != null) {
            val startMs = System.currentTimeMillis()
            withTimeoutOrNull(STOP_P2P_TIMEOUT_MS) {
                val cancelBudgetMs = minOf(CANCEL_CONNECT_TIMEOUT_MS, STOP_P2P_TIMEOUT_MS / 3)
                cancelConnectAwait(p2pManager, channel, cancelBudgetMs)
                val remainingMs = (STOP_P2P_TIMEOUT_MS - (System.currentTimeMillis() - startMs))
                    .coerceAtLeast(0L)
                if (remainingMs > 0L) {
                    removeGroupAwait(p2pManager, channel, remainingMs)
                }
            }
            closeChannelSafely(channel)
        }
    }

    fun stop() {
        val channel = detachCommonResources()
        if (channel != null && p2pManager != null) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                val latch = CountDownLatch(1)
                try {
                    p2pManager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            Timber.d("Wi-Fi Direct group removed")
                            latch.countDown()
                        }

                        override fun onFailure(reason: Int) {
                            Timber.d("Wi-Fi Direct removeGroup finished with reason=%d", reason)
                            latch.countDown()
                        }
                    })
                    latch.await(STOP_P2P_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (e: Exception) {
                    Timber.w(e, "Error removing Wi-Fi Direct group")
                }
                closeChannelSafely(channel)
            } else {
                val closed = AtomicBoolean(false)
                val closeOnce = {
                    if (closed.compareAndSet(false, true)) {
                        closeChannelSafely(channel)
                    }
                }
                val fallbackClose = Runnable { closeOnce() }
                mainHandler.postDelayed(fallbackClose, STOP_P2P_TIMEOUT_MS)
                try {
                    p2pManager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            Timber.d("Wi-Fi Direct group removed")
                            mainHandler.removeCallbacks(fallbackClose)
                            closeOnce()
                        }

                        override fun onFailure(reason: Int) {
                            Timber.d("Wi-Fi Direct removeGroup finished with reason=%d", reason)
                            mainHandler.removeCallbacks(fallbackClose)
                            closeOnce()
                        }
                    })
                } catch (e: Exception) {
                    Timber.w(e, "Error removing Wi-Fi Direct group")
                    mainHandler.removeCallbacks(fallbackClose)
                    closeOnce()
                }
            }
        }
    }

    private fun detachCommonResources(): WifiP2pManager.Channel? {
        ipRefreshJob?.cancel()
        ipRefreshJob = null
        monitorScope?.cancel()
        monitorScope = null
        ipChangedCallback = null

        unregisterNetworkMonitors()

        val reservation = hotspotReservation
        hotspotReservation = null
        if (reservation != null) {
            try {
                reservation.close()
            } catch (e: Exception) {
                Timber.w(e, "Failed to close LocalOnlyHotspot reservation")
            }
        }

        val channel = p2pChannel
        p2pChannel = null
        activeInfo = null
        activeMode = null
        return channel
    }

    private fun closeChannelSafely(channel: WifiP2pManager.Channel) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                channel.close()
            } catch (e: Exception) {
                Timber.w(e, "Error closing WifiP2pManager channel")
            }
        }
    }

    private fun hasWifiOrLocationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.NEARBY_WIFI_DEVICES,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun startWifiDirectGroupOwner(settings: FtpSettings): LocalNetworkInfo {
        val wm = wifiManager ?: throw LocalNetworkException(LocalNetworkErrorCode.P2P_UNSUPPORTED)
        if (!wm.isWifiEnabled) {
            throw LocalNetworkException(LocalNetworkErrorCode.WIFI_DISABLED)
        }
        if (!hasLocalNetworkPermission(appContext)) {
            throw LocalNetworkException(LocalNetworkErrorCode.LOCAL_NETWORK_PERMISSION_MISSING)
        }
        if (!hasWifiOrLocationPermission()) {
            throw LocalNetworkException(LocalNetworkErrorCode.PERMISSION_MISSING)
        }
        val manager = p2pManager ?: throw LocalNetworkException(LocalNetworkErrorCode.P2P_UNSUPPORTED)
        val channel = manager.initialize(appContext, Looper.getMainLooper()) {
            Timber.w("Wi-Fi Direct channel disconnected")
        } ?: throw LocalNetworkException(LocalNetworkErrorCode.P2P_UNSUPPORTED)
        p2pChannel = channel

        // Register P2P broadcast receiver before createGroup so early state changes wake verification.
        registerP2pReceiver()

        // Samsung One UI returns BUSY (reason=2) if a stale P2P group still exists.
        removeExistingGroupIfPresent(manager, channel)

        val supportsConfig = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val requestedSsid = if (supportsConfig) settings.wifiDirectSsid else null
        val requestedPassphrase = if (supportsConfig) settings.wifiDirectPassphrase else null

        val result = WifiDirectGroupStarter.start(
            requestedBand = settings.wifiDirectBand,
            supportsConfig = supportsConfig,
            verifyWindowMs = P2P_VERIFY_WINDOW_MS,
            successVerifyWindowMs = P2P_SUCCESS_VERIFY_WINDOW_MS,
            pollIntervalMs = P2P_VERIFY_POLL_INTERVAL_MS,
            createGroup = { attempt ->
                when (attempt) {
                    is WifiDirectAttempt.Config -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val config = buildP2pConfig(
                                settings.wifiDirectSsid,
                                settings.wifiDirectPassphrase,
                                mapOperatingBand(attempt.band),
                            )
                            createGroupAwait(manager, channel, config)
                        } else {
                            createLegacyGroupAwait(manager, channel)
                        }
                    }

                    WifiDirectAttempt.Legacy -> createLegacyGroupAwait(manager, channel)
                }
            },
            verifyGroup = { attempt ->
                val group = requestGroupInfoAwait(manager, channel)
                if (group == null || !group.isGroupOwner) {
                    return@start null
                }
                val bindIp = resolveWifiDirectBindIp(manager, channel) ?: return@start null
                val resolvedSsid = group.networkName?.takeIf { it.isNotBlank() } ?: requestedSsid
                val resolvedPassphrase = group.passphrase?.takeIf { it.isNotBlank() } ?: requestedPassphrase
                WifiDirectVerifiedGroup(
                    bindAddress = bindIp,
                    networkName = resolvedSsid,
                    passphrase = resolvedPassphrase,
                    bandLabel = attempt.bandLabel,
                    attempt = attempt,
                    usedAutoBandFallback = settings.wifiDirectBand == WifiDirectBand.BAND_5GHZ &&
                        attempt != WifiDirectAttempt.Config(WifiDirectBand.BAND_5GHZ),
                )
            },
            removeExistingGroup = {
                removeExistingGroupIfPresent(manager, channel)
            },
            waitForSignalOrTimeout = { timeoutMs ->
                withTimeoutOrNull(timeoutMs) {
                    p2pSignal.first()
                }
            },
            onLog = { message -> Timber.w("%s", message) },
        )

        return when (result) {
            is WifiDirectStartResult.Success -> {
                val group = result.group
                LocalNetworkInfo(
                    mode = FtpNetworkMode.WIFI_DIRECT_GO,
                    bindAddress = group.bindAddress,
                    ssid = group.networkName,
                    passphrase = group.passphrase,
                    bandLabel = group.bandLabel,
                    usedAutoBandFallback = group.usedAutoBandFallback,
                )
            }

            is WifiDirectStartResult.Failure -> {
                if (result.verifiedGroupMissing) {
                    throw LocalNetworkException(LocalNetworkErrorCode.NO_LOCAL_IP)
                }
                throw mapCreateGroupOutcome(result.lastOutcome)
            }
        }
    }

    private suspend fun resolveWifiDirectBindIp(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
    ): Inet4Address? {
        val candidate = LocalInterfaceResolver.resolveLocalCandidate(FtpNetworkMode.WIFI_DIRECT_GO)
        if (candidate != null && !candidate.interfaceName.startsWith("wlan", ignoreCase = true)) {
            return candidate.address
        }
        val connInfo = requestConnectionInfoAwait(manager, channel)
        val p2pAddress = connInfo?.groupOwnerAddress as? Inet4Address
        if (connInfo != null &&
            connInfo.groupFormed &&
            connInfo.isGroupOwner &&
            p2pAddress != null &&
            !LocalInterfaceResolver.isBlockedAddress(p2pAddress.hostAddress.orEmpty())
        ) {
            return p2pAddress
        }
        return null
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun buildP2pConfig(ssid: String, passphrase: String, band: Int): WifiP2pConfig {
        return WifiP2pConfig.Builder()
            .setNetworkName(ssid)
            .setPassphrase(passphrase)
            .setGroupOperatingBand(band)
            .enablePersistentMode(false)
            .build()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun mapOperatingBand(band: WifiDirectBand): Int = when (band) {
        WifiDirectBand.BAND_5GHZ -> WifiP2pConfig.GROUP_OWNER_BAND_5GHZ
        WifiDirectBand.BAND_2GHZ -> WifiP2pConfig.GROUP_OWNER_BAND_2GHZ
        WifiDirectBand.AUTO -> WifiP2pConfig.GROUP_OWNER_BAND_AUTO
    }

    private fun mapCreateGroupOutcome(outcome: CreateGroupOutcome): LocalNetworkException {
        return when (outcome) {
            CreateGroupOutcome.TimedOut ->
                LocalNetworkException(LocalNetworkErrorCode.P2P_TIMEOUT)

            is CreateGroupOutcome.Failure -> when (outcome.reason) {
                WifiP2pManager.P2P_UNSUPPORTED ->
                    LocalNetworkException(LocalNetworkErrorCode.P2P_UNSUPPORTED, reasonCode = outcome.reason)

                WifiP2pManager.BUSY ->
                    LocalNetworkException(LocalNetworkErrorCode.P2P_BUSY, reasonCode = outcome.reason)

                else ->
                    LocalNetworkException(LocalNetworkErrorCode.P2P_FAILED, reasonCode = outcome.reason)
            }

            CreateGroupOutcome.Success ->
                LocalNetworkException(LocalNetworkErrorCode.NO_LOCAL_IP)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun removeExistingGroupIfPresent(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
    ) {
        val existingGroup = requestGroupInfoAwait(manager, channel) ?: return
        Timber.d("Removing existing Wi-Fi Direct group: %s", existingGroup.networkName)
        removeGroupAwait(manager, channel, REMOVE_GROUP_TIMEOUT_MS)
        val deadlineMs = System.currentTimeMillis() + REMOVE_GROUP_POLL_TIMEOUT_MS
        while (System.currentTimeMillis() < deadlineMs) {
            if (requestGroupInfoAwait(manager, channel) == null) {
                break
            }
            delay(REMOVE_GROUP_POLL_INTERVAL_MS)
        }
        delay(REMOVE_GROUP_COOLDOWN_MS)
    }

    @SuppressLint("MissingPermission")
    private suspend fun removeGroupAwait(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        timeoutMs: Long,
    ) {
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Unit> { cont ->
                try {
                    manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onFailure(reason: Int) {
                            Timber.w("removeGroup failed with reason=%d", reason)
                            if (cont.isActive) cont.resume(Unit)
                        }
                    })
                } catch (e: Exception) {
                    Timber.w(e, "removeGroup threw exception")
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun cancelConnectAwait(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        timeoutMs: Long,
    ) {
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Unit> { cont ->
                try {
                    manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onFailure(reason: Int) {
                            Timber.d("cancelConnect finished with reason=%d", reason)
                            if (cont.isActive) cont.resume(Unit)
                        }
                    })
                } catch (e: Exception) {
                    Timber.w(e, "cancelConnect threw exception")
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun createGroupAwait(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        config: WifiP2pConfig,
    ): CreateGroupOutcome = withTimeoutOrNull(CREATE_GROUP_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            manager.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (cont.isActive) cont.resume(CreateGroupOutcome.Success)
                }

                override fun onFailure(reason: Int) {
                    if (cont.isActive) cont.resume(CreateGroupOutcome.Failure(reason))
                }
            })
        }
    } ?: CreateGroupOutcome.TimedOut

    @SuppressLint("MissingPermission")
    private suspend fun createLegacyGroupAwait(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
    ): CreateGroupOutcome = withTimeoutOrNull(CREATE_GROUP_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            manager.createGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (cont.isActive) cont.resume(CreateGroupOutcome.Success)
                }

                override fun onFailure(reason: Int) {
                    if (cont.isActive) cont.resume(CreateGroupOutcome.Failure(reason))
                }
            })
        }
    } ?: CreateGroupOutcome.TimedOut

    @SuppressLint("MissingPermission")
    private suspend fun requestGroupInfoAwait(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
    ): WifiP2pGroup? = withTimeoutOrNull(INFO_REQUEST_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            manager.requestGroupInfo(channel) { group ->
                if (cont.isActive) cont.resume(group)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestConnectionInfoAwait(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
    ): WifiP2pInfo? = withTimeoutOrNull(INFO_REQUEST_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            manager.requestConnectionInfo(channel) { info ->
                if (cont.isActive) cont.resume(info)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun startLocalOnlyHotspot(): LocalNetworkInfo {
        val wm = wifiManager ?: throw LocalNetworkException(LocalNetworkErrorCode.HOTSPOT_UNSUPPORTED)
        if (!hasWifiOrLocationPermission()) {
            throw LocalNetworkException(LocalNetworkErrorCode.PERMISSION_MISSING)
        }

        val reservation = suspendCancellableCoroutine<WifiManager.LocalOnlyHotspotReservation> { cont ->
            wm.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                        if (cont.isActive) {
                            cont.resume(res)
                        } else {
                            try {
                                res.close()
                            } catch (_: Exception) {
                            }
                        }
                    }

                    override fun onStopped() {
                        Timber.d("LocalOnlyHotspot stopped by system")
                    }

                    override fun onFailed(reason: Int) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                LocalNetworkException(
                                    code = LocalNetworkErrorCode.HOTSPOT_FAILED,
                                    reasonCode = reason,
                                ),
                            )
                        }
                    }
                },
                mainHandler,
            )
        }
        hotspotReservation = reservation

        val (ssid, passphrase) = extractHotspotCredentials(reservation)

        var resolvedIp: Inet4Address? = null
        val deadlineMs = System.currentTimeMillis() + HOTSPOT_POLL_TIMEOUT_MS
        while (System.currentTimeMillis() < deadlineMs) {
            resolvedIp = LocalInterfaceResolver.resolveLocalIpv4(FtpNetworkMode.LOCAL_ONLY_HOTSPOT)
            if (resolvedIp != null) break
            delay(POLL_INTERVAL_MS)
        }

        val bindIp = resolvedIp ?: throw LocalNetworkException(LocalNetworkErrorCode.NO_LOCAL_IP)
        return LocalNetworkInfo(
            mode = FtpNetworkMode.LOCAL_ONLY_HOTSPOT,
            bindAddress = bindIp,
            ssid = ssid,
            passphrase = passphrase,
            bandLabel = null,
        )
    }

    @Suppress("DEPRECATION")
    private fun extractHotspotCredentials(
        reservation: WifiManager.LocalOnlyHotspotReservation,
    ): Pair<String?, String?> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val softAp = reservation.softApConfiguration
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                softAp.wifiSsid?.toString()?.trim('"') ?: softAp.ssid
            } else {
                softAp.ssid
            }
            ssid to softAp.passphrase
        } else {
            val config = reservation.wifiConfiguration
            config?.SSID?.trim('"') to config?.preSharedKey
        }
    }

    private fun resolveExistingWifi(): LocalNetworkInfo {
        val bindIp = LocalInterfaceResolver.resolveLocalIpv4(FtpNetworkMode.EXISTING_WIFI)
            ?: throw LocalNetworkException(LocalNetworkErrorCode.NO_LOCAL_IP)
        val ssid = extractCurrentWifiSsid()
        return LocalNetworkInfo(
            mode = FtpNetworkMode.EXISTING_WIFI,
            bindAddress = bindIp,
            ssid = ssid,
            passphrase = null,
            bandLabel = null,
        )
    }

    @Suppress("DEPRECATION")
    private fun extractCurrentWifiSsid(): String? {
        return try {
            val cm = connectivityManager
            val wifiInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cm != null) {
                val activeNetwork = cm.activeNetwork
                val caps = activeNetwork?.let(cm::getNetworkCapabilities)
                caps?.transportInfo as? WifiInfo ?: wifiManager?.connectionInfo
            } else {
                wifiManager?.connectionInfo
            }
            val raw = wifiInfo?.ssid?.trim('"') ?: return null
            if (raw.isBlank() || raw.equals("<unknown ssid>", ignoreCase = true)) {
                null
            } else {
                raw
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun registerNetworkMonitors(mode: FtpNetworkMode) {
        val cm = connectivityManager
        if (cm != null) {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = scheduleIpRefresh()
                override fun onLost(network: Network) = scheduleIpRefresh()
                override fun onLinkPropertiesChanged(
                    network: Network,
                    linkProperties: android.net.LinkProperties,
                ) = scheduleIpRefresh()
            }
            try {
                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                cm.registerNetworkCallback(request, callback)
                networkCallback = callback
            } catch (e: Exception) {
                Timber.w(e, "Failed to register Wi-Fi NetworkCallback")
            }
        }

        if (mode == FtpNetworkMode.WIFI_DIRECT_GO && p2pReceiver == null) {
            registerP2pReceiver()
        }
    }

    private fun registerP2pReceiver() {
        if (p2pReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION,
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION,
                    -> {
                        p2pSignal.tryEmit(Unit)
                        if (activeInfo != null) {
                            scheduleIpRefresh()
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            p2pReceiver = receiver
        } catch (e: Exception) {
            Timber.w(e, "Failed to register Wi-Fi Direct broadcast receiver")
        }
    }

    private fun unregisterNetworkMonitors() {
        val cb = networkCallback
        networkCallback = null
        if (cb != null && connectivityManager != null) {
            try {
                connectivityManager.unregisterNetworkCallback(cb)
            } catch (e: Exception) {
                Timber.w(e, "Failed to unregister NetworkCallback")
            }
        }

        val receiver = p2pReceiver
        p2pReceiver = null
        if (receiver != null) {
            try {
                appContext.unregisterReceiver(receiver)
            } catch (e: Exception) {
                Timber.w(e, "Failed to unregister P2P receiver")
            }
        }
    }

    private fun scheduleIpRefresh() {
        val scope = monitorScope ?: return
        val mode = activeMode ?: return
        ipRefreshJob?.cancel()
        ipRefreshJob = scope.launch {
            delay(IP_CHANGE_DEBOUNCE_MS)
            val newIp = LocalInterfaceResolver.resolveLocalIpv4(mode) ?: return@launch
            val current = activeInfo ?: return@launch
            if (current.bindAddress.hostAddress != newIp.hostAddress) {
                val updatedSsid = if (mode == FtpNetworkMode.EXISTING_WIFI) {
                    extractCurrentWifiSsid() ?: current.ssid
                } else {
                    current.ssid
                }
                val updated = current.copy(bindAddress = newIp, ssid = updatedSsid)
                activeInfo = updated
                Timber.i(
                    "Local FTP bind IP changed: %s -> %s",
                    current.bindAddress.hostAddress,
                    newIp.hostAddress,
                )
                ipChangedCallback?.invoke(updated)
            }
        }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 250L
        private const val P2P_VERIFY_POLL_INTERVAL_MS = WifiDirectGroupStarter.DEFAULT_POLL_INTERVAL_MS
        private const val P2P_VERIFY_WINDOW_MS = WifiDirectGroupStarter.DEFAULT_VERIFY_WINDOW_MS
        private const val P2P_SUCCESS_VERIFY_WINDOW_MS =
            WifiDirectGroupStarter.DEFAULT_SUCCESS_VERIFY_WINDOW_MS
        private const val HOTSPOT_POLL_TIMEOUT_MS = 6_000L
        private const val CREATE_GROUP_TIMEOUT_MS = 6_000L
        private const val REMOVE_GROUP_TIMEOUT_MS = 3_000L
        private const val REMOVE_GROUP_POLL_TIMEOUT_MS = 2_000L
        private const val REMOVE_GROUP_POLL_INTERVAL_MS = 100L
        private const val REMOVE_GROUP_COOLDOWN_MS = 250L
        private const val CANCEL_CONNECT_TIMEOUT_MS = 400L
        private const val STOP_P2P_TIMEOUT_MS = 1_200L
        private const val INFO_REQUEST_TIMEOUT_MS = 2_000L
        private const val IP_CHANGE_DEBOUNCE_MS = 500L

        fun hasLocalNetworkPermission(
            context: Context,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): Boolean = isLocalNetworkPermissionGranted(sdkInt) { permission ->
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
    }
}
