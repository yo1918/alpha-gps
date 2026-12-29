/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.sasch.cameragps.sharednew.bluetooth.BleSessionPhase
import com.saschl.cameragps.AppServices
import com.saschl.cameragps.MainActivity
import com.saschl.cameragps.R
import com.saschl.cameragps.ftp.network.LocalDirectNetworkManager
import com.saschl.cameragps.ftp.network.LocalNetworkErrorCode
import com.saschl.cameragps.ftp.network.LocalNetworkException
import com.saschl.cameragps.ftp.network.LocalNetworkInfo
import com.saschl.cameragps.ftp.network.LocalNetworkResult
import com.saschl.cameragps.ftp.server.FtpCommitResult
import com.saschl.cameragps.ftp.server.FtpServerCallbacks
import com.saschl.cameragps.ftp.server.FtpServerConfig
import com.saschl.cameragps.ftp.server.FtpServerEngine
import com.saschl.cameragps.ftp.server.FtpStartException
import com.saschl.cameragps.ftp.state.FtpConnectionInfo
import com.saschl.cameragps.ftp.state.FtpRuntimeState
import com.saschl.cameragps.ftp.state.FtpServerStatus
import com.saschl.cameragps.ftp.state.FtpSettings
import com.saschl.cameragps.ftp.state.FtpSettingsStore
import com.saschl.cameragps.ftp.state.FtpTransferLogEntry
import com.saschl.cameragps.ftp.state.TransferStatus
import com.saschl.cameragps.ftp.storage.FtpFileCategory
import com.saschl.cameragps.ftp.storage.FtpMediaStoreSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class FtpReceiverService : LifecycleService() {

    private lateinit var settingsStore: FtpSettingsStore
    private lateinit var networkManager: LocalDirectNetworkManager
    private lateinit var notificationManager: NotificationManager
    private var appServices: AppServices? = null

    private data class PendingReceivedNotification(
        val savedFileName: String,
        val uriString: String,
        val mimeType: String,
        val category: FtpFileCategory,
        val relativePath: String,
    )

    private val serverMutex = Mutex()
    private val pendingNotifications = ConcurrentHashMap<String, PendingReceivedNotification>()

    private var serverEngine: FtpServerEngine? = null
    private var activeSettings: FtpSettings? = null
    private var activeNetworkInfo: LocalNetworkInfo? = null
    private var startJob: Job? = null
    private var stopJob: Job? = null
    private var idleTimeoutJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var isForeground = false

    @Volatile
    private var stopReasonInfo: String? = null

    @Volatile
    private var stopReasonError: String? = null

    private val serverCallbacks = object : FtpServerCallbacks {
        override fun onTransferActivity() {
            resetIdleTimer()
        }

        override fun onFileReady(
            originalFileName: String,
            tempFile: File,
            sizeBytes: Long,
        ): FtpCommitResult {
            val currentSettings = activeSettings ?: settingsStore.current()
            return try {
                val saved = runBlocking {
                    FtpMediaStoreSaver.save(
                        context = applicationContext,
                        originalFileName = originalFileName,
                        tempFile = tempFile,
                        saveRawEnabled = currentSettings.saveRawEnabled,
                        folderOrganizationMode = currentSettings.folderOrganizationMode,
                        bleCameraNameProvider = { resolveConnectedBleCameraName() },
                    )
                }
                val detail = getString(R.string.ftp_log_saved_to_path, saved.relativePath)
                if (currentSettings.notifyOnReceive) {
                    pendingNotifications[saved.uriString] = PendingReceivedNotification(
                        savedFileName = saved.savedFileName,
                        uriString = saved.uriString,
                        mimeType = saved.mimeType,
                        category = saved.category,
                        relativePath = saved.relativePath,
                    )
                }
                FtpCommitResult.Saved(
                    savedFileName = saved.savedFileName,
                    uriString = saved.uriString,
                    detail = detail,
                )
            } catch (e: Exception) {
                Timber.e(e, "Failed to save received file: %s", originalFileName)
                FtpCommitResult.Failed(e.message ?: getString(R.string.ftp_log_save_failed))
            }
        }

        override fun onTransferLog(entry: FtpTransferLogEntry) {
            val localizedDetail = when (entry.status) {
                TransferStatus.IGNORED_RAW -> getString(R.string.ftp_log_ignored_raw)
                TransferStatus.SUCCESS -> entry.detail
                TransferStatus.FAILED -> when {
                    entry.detail?.startsWith("Invalid file:") == true ->
                        getString(R.string.ftp_log_invalid_file)
                    entry.detail.isNullOrBlank() -> getString(R.string.ftp_log_transfer_aborted)
                    else -> entry.detail
                }
            }
            val pendingNotification = entry.contentUri?.let { pendingNotifications.remove(it) }
            FtpRuntimeState.appendLog(
                originalFileName = entry.originalFileName,
                savedFileName = entry.savedFileName,
                sizeBytes = entry.sizeBytes,
                status = entry.status,
                detail = localizedDetail,
                contentUri = entry.contentUri,
                timestampMillis = entry.timestampMillis,
            )
            if (entry.status == TransferStatus.SUCCESS) {
                updateRunningNotification()
                if (pendingNotification != null &&
                    (activeSettings?.notifyOnReceive ?: settingsStore.current().notifyOnReceive)
                ) {
                    notifyFileReceived(
                        savedFileName = pendingNotification.savedFileName,
                        uriString = pendingNotification.uriString,
                        mimeType = pendingNotification.mimeType,
                        category = pendingNotification.category,
                        relativePath = pendingNotification.relativePath,
                        receivedCount = FtpRuntimeState.current().receivedCount,
                    )
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        appServices = runCatching { AppServices.from(applicationContext) }.getOrNull()
        settingsStore = FtpSettingsStore(this)
        networkManager = LocalDirectNetworkManager(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannels()
    }

    private suspend fun resolveConnectedBleCameraName(): String? {
        val services = appServices ?: return null
        val sessions = services.orchestrator.sessions.value.values
        val activeSession = sessions.firstOrNull { it.isLocationReady }
            ?: sessions.firstOrNull {
                it.phase !in setOf(
                    BleSessionPhase.Disconnected,
                    BleSessionPhase.Connecting,
                    BleSessionPhase.Error,
                )
            }
            ?: return null
        val mac = activeSession.identifier
        val dbName = runCatching { services.deviceDao.getDeviceName(mac) }.getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("N/A", ignoreCase = true) }
        if (dbName != null) {
            return dbName
        }
        val hasBluetoothConnect = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        if (!hasBluetoothConnect) {
            return null
        }
        return runCatching {
            services.bluetoothManager.adapter?.getRemoteDevice(mac)?.name
        }.getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("N/A", ignoreCase = true) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_START

        when (action) {
            ACTION_STOP -> {
                stopReceiverAndSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE -> {
                val status = FtpRuntimeState.current().status
                if (status == FtpServerStatus.RUNNING || status == FtpServerStatus.STARTING) {
                    stopReceiverAndSelf()
                    return START_NOT_STICKY
                }
                if (!enterForegroundSafely()) {
                    return START_NOT_STICKY
                }
                beginStartSequence()
            }

            ACTION_REFRESH_SETTINGS -> {
                val refreshed = settingsStore.reload()
                activeSettings = refreshed
                serverEngine?.updateSaveRawEnabled(refreshed.saveRawEnabled)
                resetIdleTimer()
                updateRunningNotification()
            }

            else -> {
                if (!enterForegroundSafely()) {
                    return START_NOT_STICKY
                }
                beginStartSequence()
            }
        }

        return START_NOT_STICKY
    }

    private fun enterForegroundSafely(): Boolean {
        val notification = buildServiceNotification(
            title = getString(R.string.ftp_notif_title_starting),
            content = getString(R.string.ftp_notif_title_starting),
        )
        return try {
            ServiceCompat.startForeground(
                this,
                FTP_NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                } else {
                    0
                },
            )
            isForeground = true
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to start FTP foreground service")
            val message = getString(R.string.ftp_error_fgs_permission)
            stopReasonError = message
            FtpRuntimeState.setError(message)
            stopSelf()
            false
        }
    }

    private fun beginStartSequence() {
        val currentStatus = FtpRuntimeState.current().status
        if (currentStatus == FtpServerStatus.RUNNING || startJob?.isActive == true) {
            updateRunningNotification()
            return
        }

        stopReasonInfo = null
        stopReasonError = null
        val settings = settingsStore.reload()
        activeSettings = settings
        FtpRuntimeState.setStarting()

        startJob = lifecycleScope.launch(Dispatchers.IO) {
            serverMutex.withLock {
                FtpMediaStoreSaver.clearIncomingDir(applicationContext)
                acquireLocks()

                val networkResult = networkManager.start(
                    settings = settings,
                    onIpChanged = { updatedInfo -> handleIpChanged(updatedInfo) },
                )

                val networkInfo = when (networkResult) {
                    is LocalNetworkResult.Success -> networkResult.info
                    is LocalNetworkResult.Failure -> {
                        val errorMsg = formatNetworkError(networkResult.error)
                        Timber.e(networkResult.error, "FTP local network start failed")
                        failAndStop(errorMsg)
                        return@withLock
                    }
                }

                activeNetworkInfo = networkInfo

                val startedEngine = try {
                    createAndStartEngine(settings, networkInfo)
                } catch (e: FtpStartException) {
                    val errorMsg = formatServerStartError(e, networkInfo)
                    Timber.e(e, "FTP server engine start failed")
                    failAndStop(errorMsg)
                    return@withLock
                }

                serverEngine = startedEngine
                val connectionInfo = buildConnectionInfo(settings, networkInfo, startedEngine.boundPort)
                val infoNotice = if (networkInfo.usedAutoBandFallback) {
                    getString(R.string.ftp_info_band_fallback_auto)
                } else {
                    null
                }
                FtpRuntimeState.setRunning(connectionInfo, infoNotice)
                updateRunningNotification()
                resetIdleTimer()
            }
        }
    }

    private fun createAndStartEngine(
        settings: FtpSettings,
        networkInfo: LocalNetworkInfo,
    ): FtpServerEngine {
        val config = FtpServerConfig(
            bindAddress = networkInfo.bindAddress,
            port = settings.port,
            passivePortStart = settings.passivePortStart,
            passivePortEnd = settings.passivePortEnd,
            username = settings.username,
            password = settings.password,
            allowAnonymous = settings.allowAnonymous,
            saveRawEnabled = settings.saveRawEnabled,
            incomingDir = FtpMediaStoreSaver.incomingDir(applicationContext),
        )
        val engine = FtpServerEngine(config, serverCallbacks)
        engine.start()
        return engine
    }

    private fun handleIpChanged(updatedInfo: LocalNetworkInfo) {
        lifecycleScope.launch(Dispatchers.IO) {
            serverMutex.withLock {
                if (FtpRuntimeState.current().status != FtpServerStatus.RUNNING) {
                    return@withLock
                }
                val settings = activeSettings ?: return@withLock
                val oldEngine = serverEngine
                serverEngine = null
                oldEngine?.stop()

                val newEngine = try {
                    createAndStartEngine(settings, updatedInfo)
                } catch (e: FtpStartException) {
                    val errorMsg = formatServerStartError(e, updatedInfo)
                    Timber.e(e, "Failed to rebind FTP server after IP change")
                    failAndStop(errorMsg)
                    return@withLock
                }

                serverEngine = newEngine
                activeNetworkInfo = updatedInfo
                val connectionInfo = buildConnectionInfo(settings, updatedInfo, newEngine.boundPort)
                val ipText = updatedInfo.bindAddress.hostAddress.orEmpty()
                FtpRuntimeState.updateConnectionInfo(
                    connectionInfo = connectionInfo,
                    infoMessage = getString(R.string.ftp_info_ip_changed, ipText),
                )
                updateRunningNotification()
            }
        }
    }

    private fun buildConnectionInfo(
        settings: FtpSettings,
        networkInfo: LocalNetworkInfo,
        actualPort: Int,
    ): FtpConnectionInfo {
        return FtpConnectionInfo(
            mode = networkInfo.mode,
            ssid = networkInfo.ssid,
            wifiPassword = networkInfo.passphrase,
            ipAddress = networkInfo.bindAddress.hostAddress,
            port = if (actualPort > 0) actualPort else settings.port,
            username = settings.username,
            password = settings.password,
            allowAnonymous = settings.allowAnonymous,
            bandLabel = networkInfo.bandLabel,
        )
    }

    private fun resetIdleTimer() {
        idleTimeoutJob?.cancel()
        idleTimeoutJob = null
        val minutes = (activeSettings ?: settingsStore.current()).idleTimeout.minutes ?: return
        idleTimeoutJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(minutes * 60_000L)
            Timber.i("FTP idle timeout reached (%d min); stopping receiver", minutes)
            stopReceiverAndSelf(infoMessage = getString(R.string.ftp_info_idle_timeout, minutes))
        }
    }

    private suspend fun failAndStop(errorMessage: String) {
        stopReasonError = errorMessage
        stopReasonInfo = null
        cleanupResourcesAsync()
        FtpRuntimeState.setError(errorMessage)
        stopSelf()
    }

    private fun stopReceiverAndSelf(infoMessage: String? = null, errorMessage: String? = null) {
        if (stopJob?.isActive == true) {
            return
        }
        stopReasonInfo = infoMessage
        stopReasonError = errorMessage
        startJob?.cancel()
        startJob = null
        idleTimeoutJob?.cancel()
        idleTimeoutJob = null
        stopJob = lifecycleScope.launch(Dispatchers.IO) {
            serverMutex.withLock {
                cleanupResourcesAsync()
            }
            FtpRuntimeState.setStopped(infoMessage = infoMessage, errorMessage = errorMessage)
            stopSelf()
        }
    }

    private suspend fun cleanupResourcesAsync() {
        val engine = serverEngine
        serverEngine = null
        engine?.stop()

        networkManager.stopAsync()
        activeNetworkInfo = null

        FtpMediaStoreSaver.clearIncomingDir(applicationContext)
        pendingNotifications.clear()
        releaseLocks()

        if (isForeground) {
            isForeground = false
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
        }
    }

    private fun cleanupResources() {
        val engine = serverEngine
        serverEngine = null
        engine?.stop()

        networkManager.stop()
        activeNetworkInfo = null

        FtpMediaStoreSaver.clearIncomingDir(applicationContext)
        pendingNotifications.clear()
        releaseLocks()

        if (isForeground) {
            isForeground = false
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroy() {
        idleTimeoutJob?.cancel()
        idleTimeoutJob = null
        startJob?.cancel()
        startJob = null
        stopJob?.cancel()
        stopJob = null
        cleanupResources()
        if (FtpRuntimeState.current().status != FtpServerStatus.STOPPED &&
            FtpRuntimeState.current().status != FtpServerStatus.ERROR
        ) {
            FtpRuntimeState.setStopped(infoMessage = stopReasonInfo, errorMessage = stopReasonError)
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        if (wakeLock == null) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val lock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AlphaGPS:FtpReceiverWakeLock")
                lock?.setReferenceCounted(false)
                lock?.acquire(MAX_WAKELOCK_MS)
                wakeLock = lock
            } catch (e: SecurityException) {
                Timber.w(e, "WAKE_LOCK permission not granted; continuing without WakeLock")
            } catch (e: Exception) {
                Timber.w(e, "Failed to acquire WakeLock")
            }
        }

        if (wifiLock == null) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                val lock = wm?.createWifiLock(lockMode, "AlphaGPS:FtpReceiverWifiLock")
                lock?.setReferenceCounted(false)
                lock?.acquire()
                wifiLock = lock
            } catch (e: SecurityException) {
                Timber.w(e, "WAKE_LOCK permission not granted; continuing without WifiLock")
            } catch (e: Exception) {
                Timber.w(e, "Failed to acquire WifiLock")
            }
        }
    }

    private fun releaseLocks() {
        val wl = wakeLock
        wakeLock = null
        try {
            if (wl?.isHeld == true) {
                wl.release()
            }
        } catch (_: Exception) {
        }

        val wfl = wifiLock
        wifiLock = null
        try {
            if (wfl?.isHeld == true) {
                wfl.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannels() {
        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE_ID,
            getString(R.string.ftp_channel_service_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.ftp_channel_service_description)
            setSound(null, null)
            enableVibration(false)
        }

        notificationManager.deleteNotificationChannel(LEGACY_EVENT_CHANNEL_ID)

        val eventsChannel = NotificationChannel(
            CHANNEL_ID_EVENTS,
            getString(R.string.ftp_channel_events_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.ftp_channel_events_description)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
        }

        notificationManager.createNotificationChannel(serviceChannel)
        notificationManager.createNotificationChannel(eventsChannel)
    }

    private fun updateRunningNotification() {
        if (!isForeground) return
        val snapshot = FtpRuntimeState.current()
        val info = snapshot.connectionInfo
        val notification = if (info?.ipAddress != null) {
            val content = if (snapshot.receivedCount > 0) {
                getString(
                    R.string.ftp_notif_text_running_count,
                    info.ipAddress,
                    info.port,
                    snapshot.receivedCount,
                )
            } else {
                getString(R.string.ftp_notif_text_waiting, info.ipAddress, info.port)
            }
            buildServiceNotification(
                title = getString(R.string.ftp_notif_title_running),
                content = content,
            )
        } else {
            buildServiceNotification(
                title = getString(R.string.ftp_notif_title_starting),
                content = getString(R.string.ftp_notif_title_starting),
            )
        }

        try {
            notificationManager.notify(FTP_NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "Cannot update FTP notification without POST_NOTIFICATIONS")
        }
    }

    private fun buildServiceNotification(title: String, content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FtpReceiverService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_SERVICE_ID)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setSmallIcon(R.drawable.ic_ftp_tile)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.ftp_notif_action_stop), stopIntent)
            .build()
    }

    private fun notifyFileReceived(
        savedFileName: String,
        uriString: String,
        mimeType: String,
        category: FtpFileCategory,
        relativePath: String,
        receivedCount: Int = FtpRuntimeState.current().receivedCount,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val safeCount = receivedCount.coerceAtLeast(1)
        val uri = Uri.parse(uriString)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val viewPendingIntent = PendingIntent.getActivity(
            this,
            EVENT_VIEW_REQUEST_CODE,
            viewIntent,
            pendingFlags,
        )
        val sharePendingIntent = PendingIntent.getActivity(
            this,
            EVENT_SHARE_REQUEST_CODE,
            Intent.createChooser(shareIntent, getString(R.string.ftp_notif_action_share)),
            pendingFlags,
        )

        val folderPath = relativePath

        val builder = NotificationCompat.Builder(this, CHANNEL_ID_EVENTS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setSmallIcon(R.drawable.ic_ftp_tile)
            .setContentTitle(getString(R.string.ftp_notif_received_summary_title, safeCount))
            .setContentText(getString(R.string.ftp_notif_received_summary_text, savedFileName, folderPath))
            .setContentIntent(viewPendingIntent)
            .addAction(0, getString(R.string.ftp_notif_action_open), viewPendingIntent)
            .addAction(0, getString(R.string.ftp_notif_action_share), sharePendingIntent)

        if (category == FtpFileCategory.IMAGE) {
            decodeThumbnail(uri)?.let { bitmap ->
                builder.setLargeIcon(bitmap)
                builder.setStyle(
                    NotificationCompat.BigPictureStyle()
                        .bigPicture(bitmap)
                        .bigLargeIcon(null as Bitmap?),
                )
            }
        }

        try {
            notificationManager.notify(FTP_EVENT_NOTIFICATION_ID, builder.build())
        } catch (e: SecurityException) {
            Timber.w(e, "Failed to post photo received notification")
        }
    }

    private fun decodeThumbnail(uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null
            }
            var sampleSize = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > THUMBNAIL_MAX_PX) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (e: Exception) {
            Timber.d(e, "Unable to decode preview thumbnail for %s", uri)
            null
        }
    }

    private fun formatNetworkError(error: LocalNetworkException): String {
        return when (error.code) {
            LocalNetworkErrorCode.WIFI_DISABLED -> getString(R.string.ftp_error_wifi_disabled)
            LocalNetworkErrorCode.PERMISSION_MISSING -> getString(R.string.ftp_error_permission_missing)
            LocalNetworkErrorCode.LOCAL_NETWORK_PERMISSION_MISSING ->
                getString(R.string.ftp_error_local_network_permission_missing)
            LocalNetworkErrorCode.P2P_UNSUPPORTED -> getString(R.string.ftp_error_p2p_unsupported)
            LocalNetworkErrorCode.P2P_BUSY -> getString(R.string.ftp_error_p2p_busy, error.reasonCode ?: -1)
            LocalNetworkErrorCode.P2P_TIMEOUT -> getString(R.string.ftp_error_p2p_timeout)
            LocalNetworkErrorCode.P2P_FAILED -> getString(R.string.ftp_error_p2p_failed, error.reasonCode ?: -1)
            LocalNetworkErrorCode.HOTSPOT_UNSUPPORTED -> getString(R.string.ftp_error_hotspot_unsupported)
            LocalNetworkErrorCode.HOTSPOT_FAILED -> getString(R.string.ftp_error_hotspot_failed, error.reasonCode ?: -1)
            LocalNetworkErrorCode.NO_LOCAL_IP -> getString(R.string.ftp_error_no_local_ip)
        }
    }

    private fun formatServerStartError(error: FtpStartException, networkInfo: LocalNetworkInfo): String {
        return when (error) {
            is FtpStartException.PortInUse -> getString(R.string.ftp_error_port_in_use, error.port)
            is FtpStartException.InvalidBindAddress -> getString(
                R.string.ftp_error_bind_failed,
                error.host.orEmpty(),
                activeSettings?.port ?: FtpSettings.DEFAULT_PORT,
            )

            is FtpStartException.IoError -> getString(
                R.string.ftp_error_generic,
                error.detail.ifBlank { networkInfo.bindAddress.hostAddress.orEmpty() },
            )
        }
    }

    companion object {
        const val ACTION_START = "com.saschl.cameragps.ftp.action.START"
        const val ACTION_STOP = "com.saschl.cameragps.ftp.action.STOP"
        const val ACTION_TOGGLE = "com.saschl.cameragps.ftp.action.TOGGLE"
        const val ACTION_REFRESH_SETTINGS = "com.saschl.cameragps.ftp.action.REFRESH_SETTINGS"

        const val FTP_NOTIFICATION_ID = 4201
        const val FTP_EVENT_NOTIFICATION_ID = 4300
        const val CHANNEL_SERVICE_ID = "ftp_receiver_service"
        const val LEGACY_EVENT_CHANNEL_ID = "ftp_receiver_events"
        const val CHANNEL_ID_EVENTS = "ftp_receiver_events_silent"

        private const val EVENT_VIEW_REQUEST_CODE = FTP_EVENT_NOTIFICATION_ID * 2
        private const val EVENT_SHARE_REQUEST_CODE = FTP_EVENT_NOTIFICATION_ID * 2 + 1
        private const val THUMBNAIL_MAX_PX = 256
        private const val MAX_WAKELOCK_MS = 2 * 60 * 60 * 1_000L

        fun start(context: Context) {
            val intent = Intent(context, FtpReceiverService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FtpReceiverService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun toggle(context: Context) {
            val status = FtpRuntimeState.current().status
            if (status == FtpServerStatus.RUNNING || status == FtpServerStatus.STARTING) {
                stop(context)
            } else {
                start(context)
            }
        }

        fun refreshSettings(context: Context) {
            if (FtpRuntimeState.current().status == FtpServerStatus.RUNNING) {
                val intent = Intent(context, FtpReceiverService::class.java).apply {
                    action = ACTION_REFRESH_SETTINGS
                }
                context.startService(intent)
            }
        }
    }
}
