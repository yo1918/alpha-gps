/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Added in AlphaGPS fork (2026-12-28): built-in local FTP photo receiver screen.
 */
package com.saschl.cameragps.ui.ftp

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.saschl.cameragps.R
import com.saschl.cameragps.ftp.network.PERMISSION_ACCESS_LOCAL_NETWORK
import com.saschl.cameragps.ftp.network.isLocalNetworkPermissionRequired
import com.saschl.cameragps.ftp.service.FtpReceiverService
import com.saschl.cameragps.ftp.state.FtpConnectionInfo
import com.saschl.cameragps.ftp.state.FtpFolderOrganizationMode
import com.saschl.cameragps.ftp.state.FtpNetworkMode
import com.saschl.cameragps.ftp.state.FtpRuntimeState
import com.saschl.cameragps.ftp.state.FtpServerStatus
import com.saschl.cameragps.ftp.state.FtpSettings
import com.saschl.cameragps.ftp.state.FtpSettingsStore
import com.saschl.cameragps.ftp.state.FtpTransferLogEntry
import com.saschl.cameragps.ftp.state.IdleTimeoutOption
import com.saschl.cameragps.ftp.state.TransferStatus
import com.saschl.cameragps.ftp.state.WifiDirectBand
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val WIFI_DIRECT_DEFAULT_IP = "192.168.49.1"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FtpReceiverScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settingsStore = remember(context) { FtpSettingsStore(context.applicationContext) }
    val settings by settingsStore.settings.collectAsState()
    val runtime by FtpRuntimeState.state.collectAsState()

    var showSettingsDialog by remember { mutableStateOf(false) }
    var showGuideSheet by remember { mutableStateOf(false) }
    var pendingStartAfterPermission by remember { mutableStateOf(false) }
    var permissionCheckTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(lifecycleState) {
        if (lifecycleState == Lifecycle.State.RESUMED) {
            permissionCheckTick++
        }
    }

    val requiredPermissions = remember { requiredFtpPermissions() }
    val optionalNotificationPermission = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            null
        }
    }

    val missingRequiredPermissions = remember(permissionCheckTick) {
        requiredPermissions.filter { !isPermissionGranted(context, it) }
    }
    val notificationDenied = remember(permissionCheckTick) {
        optionalNotificationPermission != null &&
            !isPermissionGranted(context, optionalNotificationPermission)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionCheckTick++
        val stillMissingRequired = requiredPermissions.any { !isPermissionGranted(context, it) }
        if (pendingStartAfterPermission) {
            pendingStartAfterPermission = false
            if (!stillMissingRequired) {
                FtpReceiverService.start(context)
            }
        }
    }

    fun requestPermissionsForStart(startWhenGranted: Boolean) {
        val toRequest = buildList {
            addAll(missingRequiredPermissions)
            if (optionalNotificationPermission != null && notificationDenied) {
                add(optionalNotificationPermission)
            }
        }.distinct()
        if (toRequest.isEmpty()) {
            if (startWhenGranted) {
                FtpReceiverService.start(context)
            }
            return
        }
        pendingStartAfterPermission = startWhenGranted
        permissionLauncher.launch(toRequest.toTypedArray())
    }

    fun restartServerSafely() {
        coroutineScope.launch {
            snackbarHostState.showSnackbar(
                context.getString(R.string.ftp_server_restarting_notice),
            )
            FtpReceiverService.stop(context)
            withTimeoutOrNull(3_000L) {
                FtpRuntimeState.state.first {
                    it.status == FtpServerStatus.STOPPED || it.status == FtpServerStatus.ERROR
                }
            }
            delay(250L)
            FtpReceiverService.start(context)
        }
    }

    fun copyWithFeedback(label: String, value: String, toastMessage: String) {
        copyToClipboard(context, label, value)
        coroutineScope.launch {
            snackbarHostState.showSnackbar(toastMessage)
        }
    }

    val isRunningOrStarting =
        runtime.status == FtpServerStatus.RUNNING || runtime.status == FtpServerStatus.STARTING

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.ftp_screen_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.arrow_back_24px),
                            contentDescription = stringResource(R.string.ftp_cd_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showGuideSheet = true }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ftp_guide_24),
                            contentDescription = stringResource(R.string.ftp_cd_guide),
                        )
                    }
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(
                            painter = painterResource(R.drawable.settings_24px),
                            contentDescription = stringResource(R.string.ftp_cd_settings),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (missingRequiredPermissions.isNotEmpty()) {
                item(key = "perm_required") {
                    PermissionErrorCard(
                        missingPermissions = missingRequiredPermissions,
                        onRequest = { requestPermissionsForStart(startWhenGranted = false) },
                        onOpenSettings = { openAppSettings(context) },
                    )
                }
            } else if (notificationDenied) {
                item(key = "perm_notif") {
                    NotificationWarningCard(
                        onRequest = {
                            optionalNotificationPermission?.let { perm ->
                                permissionLauncher.launch(arrayOf(perm))
                            }
                        },
                        onOpenSettings = { openAppSettings(context) },
                    )
                }
            }

            item(key = "control_card") {
                ServerControlCard(
                    status = runtime.status,
                    receivedCount = runtime.receivedCount,
                    errorMessage = runtime.errorMessage,
                    infoMessage = runtime.infoMessage,
                    onToggle = { enable ->
                        if (enable) {
                            if (missingRequiredPermissions.isNotEmpty()) {
                                requestPermissionsForStart(startWhenGranted = true)
                            } else {
                                FtpReceiverService.start(context)
                            }
                        } else {
                            FtpReceiverService.stop(context)
                        }
                    },
                )
            }

            item(key = "network_mode") {
                NetworkModeCard(
                    selectedMode = settings.networkMode,
                    enabled = runtime.status != FtpServerStatus.STARTING,
                    onSelectMode = { mode ->
                        if (mode != settings.networkMode) {
                            settingsStore.update { it.copy(networkMode = mode) }
                            if (isRunningOrStarting) {
                                restartServerSafely()
                            }
                        }
                    },
                )
            }

            item(key = "connection_info") {
                ConnectionInfoCard(
                    settings = settings,
                    connectionInfo = runtime.connectionInfo,
                    isActive = runtime.status == FtpServerStatus.RUNNING,
                    isStartingOrRunning = isRunningOrStarting,
                    onCopyField = { label, value ->
                        copyWithFeedback(
                            label = label,
                            value = value,
                            toastMessage = context.getString(R.string.ftp_copied_toast, label),
                        )
                    },
                    onCopyAll = { summary ->
                        copyWithFeedback(
                            label = context.getString(R.string.ftp_copy_all_label),
                            value = summary,
                            toastMessage = context.getString(R.string.ftp_copied_all_toast),
                        )
                    },
                )
            }

            item(key = "storage_controls") {
                StorageAndControlCard(
                    settings = settings,
                    onToggleSaveRaw = { enabled ->
                        settingsStore.update { it.copy(saveRawEnabled = enabled) }
                        FtpReceiverService.refreshSettings(context)
                    },
                    onSelectFolderOrganizationMode = { mode ->
                        if (mode != settings.folderOrganizationMode) {
                            settingsStore.update { it.copy(folderOrganizationMode = mode) }
                            FtpReceiverService.refreshSettings(context)
                        }
                    },
                    onToggleNotify = { enabled ->
                        settingsStore.update { it.copy(notifyOnReceive = enabled) }
                        FtpReceiverService.refreshSettings(context)
                    },
                    onSelectIdleTimeout = { option ->
                        settingsStore.update { it.copy(idleTimeout = option) }
                        FtpReceiverService.refreshSettings(context)
                    },
                )
            }

            item(key = "logs_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.ftp_logs_section_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (runtime.logs.isNotEmpty()) {
                        TextButton(onClick = { FtpRuntimeState.clearLogs() }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_ftp_delete_24),
                                contentDescription = stringResource(R.string.ftp_cd_clear_logs),
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.ftp_logs_clear))
                        }
                    }
                }
            }

            if (runtime.logs.isEmpty()) {
                item(key = "logs_empty") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.ftp_logs_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(
                    items = runtime.logs,
                    key = { it.id },
                ) { entry ->
                    TransferLogRow(
                        entry = entry,
                        onOpen = { uriString ->
                            openInGallery(
                                context = context,
                                uriString = uriString,
                                onError = {
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.ftp_logs_open_failed),
                                        )
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }
    }

    if (showSettingsDialog) {
        FtpSettingsDialog(
            initialSettings = settings,
            onDismiss = { showSettingsDialog = false },
            onSave = { updated ->
                val needsRestart = runtime.status == FtpServerStatus.RUNNING && (
                    updated.port != settings.port ||
                        updated.passivePortStart != settings.passivePortStart ||
                        updated.passivePortEnd != settings.passivePortEnd ||
                        updated.username != settings.username ||
                        updated.password != settings.password ||
                        updated.allowAnonymous != settings.allowAnonymous ||
                        updated.wifiDirectSsidSuffix != settings.wifiDirectSsidSuffix ||
                        updated.wifiDirectPassphrase != settings.wifiDirectPassphrase ||
                        updated.wifiDirectBand != settings.wifiDirectBand
                    )
                settingsStore.save(updated)
                showSettingsDialog = false
                if (needsRestart) {
                    restartServerSafely()
                } else {
                    FtpReceiverService.refreshSettings(context)
                }
            },
        )
    }

    if (showGuideSheet) {
        SonyFtpGuideSheet(
            settings = settings,
            connectionInfo = runtime.connectionInfo,
            onDismiss = { showGuideSheet = false },
        )
    }
}

@Composable
private fun ServerControlCard(
    status: FtpServerStatus,
    receivedCount: Int,
    errorMessage: String?,
    infoMessage: String?,
    onToggle: (Boolean) -> Unit,
) {
    val isChecked = status == FtpServerStatus.RUNNING || status == FtpServerStatus.STARTING
    val statusText = when (status) {
        FtpServerStatus.STOPPED -> stringResource(R.string.ftp_status_stopped)
        FtpServerStatus.STARTING -> stringResource(R.string.ftp_status_starting)
        FtpServerStatus.RUNNING -> stringResource(R.string.ftp_status_running)
        FtpServerStatus.ERROR -> stringResource(R.string.ftp_status_error)
    }
    val (badgeBg, badgeFg) = when (status) {
        FtpServerStatus.RUNNING ->
            MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        FtpServerStatus.STARTING ->
            MaterialTheme.colorScheme.secondaryContainer to
                MaterialTheme.colorScheme.onSecondaryContainer
        FtpServerStatus.ERROR ->
            MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.onError
        FtpServerStatus.STOPPED ->
            MaterialTheme.colorScheme.surfaceContainerHighest to
                MaterialTheme.colorScheme.onSurfaceVariant
    }
    val hintText = when (status) {
        FtpServerStatus.STARTING -> stringResource(R.string.ftp_server_starting_hint)
        FtpServerStatus.RUNNING -> stringResource(R.string.ftp_server_running_hint)
        FtpServerStatus.STOPPED,
        FtpServerStatus.ERROR,
        -> stringResource(R.string.ftp_server_stopped_hint)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (status == FtpServerStatus.RUNNING) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusBadge(text = statusText, containerColor = badgeBg, contentColor = badgeFg)
                        Text(
                            text = stringResource(R.string.ftp_server_received_count, receivedCount),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (status == FtpServerStatus.RUNNING) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Text(
                        text = stringResource(R.string.ftp_server_control_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status == FtpServerStatus.RUNNING) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = isChecked,
                    onCheckedChange = onToggle,
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.warning_24px),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            if (!infoMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.info_24px),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = infoMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkModeCard(
    selectedMode: FtpNetworkMode,
    enabled: Boolean,
    onSelectMode: (FtpNetworkMode) -> Unit,
) {
    val description = when (selectedMode) {
        FtpNetworkMode.WIFI_DIRECT_GO -> stringResource(R.string.ftp_mode_wifi_direct_desc)
        FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> stringResource(R.string.ftp_mode_local_hotspot_desc)
        FtpNetworkMode.EXISTING_WIFI -> stringResource(R.string.ftp_mode_existing_wifi_desc)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.ftp_mode_section_title),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FtpNetworkMode.entries.forEach { mode ->
                    FilterChip(
                        selected = selectedMode == mode,
                        enabled = enabled,
                        onClick = { onSelectMode(mode) },
                        label = { Text(modeLabel(mode)) },
                    )
                }
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ConnectionInfoCard(
    settings: FtpSettings,
    connectionInfo: FtpConnectionInfo?,
    isActive: Boolean,
    isStartingOrRunning: Boolean,
    onCopyField: (label: String, value: String) -> Unit,
    onCopyAll: (summary: String) -> Unit,
) {
    val effectiveMode = connectionInfo?.mode ?: settings.networkMode
    val modeText = modeLabel(effectiveMode)
    val bandText = connectionInfo?.bandLabel ?: if (effectiveMode == FtpNetworkMode.WIFI_DIRECT_GO) {
        when (settings.wifiDirectBand) {
            WifiDirectBand.BAND_5GHZ -> stringResource(R.string.ftp_band_5ghz)
            WifiDirectBand.BAND_2GHZ -> stringResource(R.string.ftp_band_2ghz)
            WifiDirectBand.AUTO -> stringResource(R.string.ftp_band_auto)
        }
    } else {
        null
    }

    val ssidValue = connectionInfo?.ssid
        ?: when (effectiveMode) {
            FtpNetworkMode.WIFI_DIRECT_GO -> settings.wifiDirectSsid
            FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> null
            FtpNetworkMode.EXISTING_WIFI -> null
        }
    val wifiPasswordValue = connectionInfo?.wifiPassword
        ?: if (effectiveMode == FtpNetworkMode.WIFI_DIRECT_GO) {
            settings.wifiDirectPassphrase
        } else {
            null
        }
    val ipValue = connectionInfo?.ipAddress
        ?: if (effectiveMode == FtpNetworkMode.WIFI_DIRECT_GO) {
            WIFI_DIRECT_DEFAULT_IP
        } else {
            null
        }
    val portValue = (connectionInfo?.port ?: settings.port).toString()
    val allowAnonymous = connectionInfo?.allowAnonymous ?: settings.allowAnonymous
    val usernameValue = connectionInfo?.username ?: settings.username
    val passwordValue = connectionInfo?.password ?: settings.password

    val pendingText = stringResource(R.string.ftp_conn_value_pending)
    val currentWifiText = stringResource(R.string.ftp_conn_value_current_wifi)
    val anonymousText = stringResource(R.string.ftp_conn_anonymous_allowed)

    val labelMode = stringResource(R.string.ftp_conn_mode)
    val labelSsid = stringResource(R.string.ftp_conn_ssid)
    val labelWifiPass = stringResource(R.string.ftp_conn_wifi_password)
    val labelIp = stringResource(R.string.ftp_conn_ip)
    val labelPort = stringResource(R.string.ftp_conn_port)
    val labelUser = stringResource(R.string.ftp_conn_username)
    val labelPass = stringResource(R.string.ftp_conn_password)

    val summary = buildString {
        appendLine("$labelMode: $modeText${bandText?.let { " ($it)" }.orEmpty()}")
        appendLine(
            "$labelSsid: ${
                ssidValue ?: if (effectiveMode == FtpNetworkMode.EXISTING_WIFI) {
                    currentWifiText
                } else {
                    pendingText
                }
            }",
        )
        if (!wifiPasswordValue.isNullOrEmpty()) {
            appendLine("$labelWifiPass: $wifiPasswordValue")
        }
        appendLine("$labelIp: ${ipValue ?: pendingText}")
        appendLine("$labelPort: $portValue")
        if (allowAnonymous) {
            appendLine("$labelUser: $anonymousText")
        } else {
            appendLine("$labelUser: $usernameValue")
            appendLine("$labelPass: $passwordValue")
        }
    }.trimEnd()

    Card(
        modifier = Modifier.fillMaxWidth(),
        border = if (isActive) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.surfaceContainerHighest
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (isActive) {
                        stringResource(R.string.ftp_conn_title_active)
                    } else {
                        stringResource(R.string.ftp_conn_title_preview)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onCopyAll(summary) }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_ftp_copy_24),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.ftp_conn_copy_all))
                }
            }

            val isDirectApMode = effectiveMode == FtpNetworkMode.WIFI_DIRECT_GO ||
                effectiveMode == FtpNetworkMode.LOCAL_ONLY_HOTSPOT
            val wifiFirstSsid = ssidValue?.takeIf { it.isNotBlank() }
            if (isStartingOrRunning && isDirectApMode && wifiFirstSsid != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.info_24px),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.ftp_conn_wifi_first_hint, wifiFirstSsid),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Text(
                    text = stringResource(R.string.ftp_cellular_keep_badge),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

            ConnectionInfoRow(
                label = labelMode,
                value = if (bandText != null) "$modeText · $bandText" else modeText,
                copyValue = null,
                onCopy = onCopyField,
            )
            ConnectionInfoRow(
                label = labelSsid,
                value = ssidValue ?: if (effectiveMode == FtpNetworkMode.EXISTING_WIFI) {
                    currentWifiText
                } else {
                    pendingText
                },
                copyValue = ssidValue,
                monospace = true,
                onCopy = onCopyField,
            )
            if (effectiveMode != FtpNetworkMode.EXISTING_WIFI) {
                ConnectionInfoRow(
                    label = labelWifiPass,
                    value = wifiPasswordValue ?: pendingText,
                    copyValue = wifiPasswordValue,
                    monospace = true,
                    onCopy = onCopyField,
                )
            }
            ConnectionInfoRow(
                label = labelIp,
                value = ipValue ?: pendingText,
                copyValue = ipValue,
                monospace = true,
                emphasize = true,
                onCopy = onCopyField,
            )
            ConnectionInfoRow(
                label = labelPort,
                value = portValue,
                copyValue = portValue,
                monospace = true,
                emphasize = true,
                onCopy = onCopyField,
            )
            if (allowAnonymous) {
                ConnectionInfoRow(
                    label = labelUser,
                    value = anonymousText,
                    copyValue = null,
                    onCopy = onCopyField,
                )
            } else {
                ConnectionInfoRow(
                    label = labelUser,
                    value = usernameValue,
                    copyValue = usernameValue,
                    monospace = true,
                    onCopy = onCopyField,
                )
                ConnectionInfoRow(
                    label = labelPass,
                    value = passwordValue,
                    copyValue = passwordValue,
                    monospace = true,
                    onCopy = onCopyField,
                )
            }
        }
    }
}

@Composable
private fun ConnectionInfoRow(
    label: String,
    value: String,
    copyValue: String?,
    monospace: Boolean = false,
    emphasize: Boolean = false,
    onCopy: (label: String, value: String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = if (emphasize) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Normal,
                color = if (emphasize) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
        if (!copyValue.isNullOrEmpty()) {
            IconButton(
                onClick = { onCopy(label, copyValue) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ftp_copy_24),
                    contentDescription = stringResource(R.string.ftp_cd_copy, label),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageAndControlCard(
    settings: FtpSettings,
    onToggleSaveRaw: (Boolean) -> Unit,
    onSelectFolderOrganizationMode: (FtpFolderOrganizationMode) -> Unit,
    onToggleNotify: (Boolean) -> Unit,
    onSelectIdleTimeout: (IdleTimeoutOption) -> Unit,
) {
    val pathPreviewRes = when (settings.folderOrganizationMode) {
        FtpFolderOrganizationMode.SINGLE -> R.string.ftp_storage_image_path_single
        FtpFolderOrganizationMode.MODEL_SLASH_DATE -> R.string.ftp_storage_image_path_model_slash_date
        FtpFolderOrganizationMode.MODEL_DATE -> R.string.ftp_storage_image_path_model_date
        FtpFolderOrganizationMode.DATE_MODEL -> R.string.ftp_storage_image_path_date_model
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ftp_storage_section_title),
                style = MaterialTheme.typography.titleMedium,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.ftp_storage_image_path_label),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(pathPreviewRes),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Text(
                    text = stringResource(R.string.ftp_storage_folder_mode_title),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FtpFolderOrganizationMode.entries.forEach { mode ->
                        val labelRes = when (mode) {
                            FtpFolderOrganizationMode.SINGLE ->
                                R.string.ftp_storage_folder_mode_single
                            FtpFolderOrganizationMode.MODEL_SLASH_DATE ->
                                R.string.ftp_storage_folder_mode_model_slash_date
                            FtpFolderOrganizationMode.MODEL_DATE ->
                                R.string.ftp_storage_folder_mode_model_date
                            FtpFolderOrganizationMode.DATE_MODEL ->
                                R.string.ftp_storage_folder_mode_date_model
                        }
                        FilterChip(
                            selected = settings.folderOrganizationMode == mode,
                            onClick = { onSelectFolderOrganizationMode(mode) },
                            label = { Text(stringResource(labelRes)) },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.ftp_storage_folder_mode_gallery_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ftp_storage_save_raw_title),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.ftp_storage_save_raw_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.saveRawEnabled,
                    onCheckedChange = onToggleSaveRaw,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ftp_storage_notify_title),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.ftp_storage_notify_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.notifyOnReceive,
                    onCheckedChange = onToggleNotify,
                )
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.ftp_idle_timeout_title),
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IdleTimeoutOption.entries.forEach { option ->
                        val label = when (option) {
                            IdleTimeoutOption.OFF -> stringResource(R.string.ftp_idle_off)
                            IdleTimeoutOption.MIN_15 -> stringResource(R.string.ftp_idle_15)
                            IdleTimeoutOption.MIN_30 -> stringResource(R.string.ftp_idle_30)
                            IdleTimeoutOption.MIN_60 -> stringResource(R.string.ftp_idle_60)
                        }
                        FilterChip(
                            selected = settings.idleTimeout == option,
                            onClick = { onSelectIdleTimeout(option) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionErrorCard(
    missingPermissions: List<String>,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val descriptions = missingPermissions.mapNotNull { perm ->
        when (perm) {
            PERMISSION_ACCESS_LOCAL_NETWORK ->
                stringResource(R.string.ftp_perm_local_network_desc_37)
            Manifest.permission.NEARBY_WIFI_DEVICES ->
                stringResource(R.string.ftp_perm_wifi_desc_33)
            Manifest.permission.ACCESS_FINE_LOCATION ->
                stringResource(R.string.ftp_perm_location_desc)
            Manifest.permission.WRITE_EXTERNAL_STORAGE ->
                stringResource(R.string.ftp_perm_storage_desc)
            else -> null
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.warning_24px),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = stringResource(R.string.ftp_perm_required_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            descriptions.forEach { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(onClick = onRequest) {
                    Text(stringResource(R.string.ftp_perm_request_button))
                }
                OutlinedButton(onClick = onOpenSettings) {
                    Text(stringResource(R.string.ftp_perm_settings_button))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotificationWarningCard(
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.ftp_perm_notif_warning_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = stringResource(R.string.ftp_perm_notif_warning_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = onRequest) {
                    Text(stringResource(R.string.ftp_perm_request_button))
                }
                TextButton(onClick = onOpenSettings) {
                    Text(stringResource(R.string.ftp_perm_settings_button))
                }
            }
        }
    }
}

@Composable
private fun TransferLogRow(
    entry: FtpTransferLogEntry,
    onOpen: (String) -> Unit,
) {
    val canOpen = entry.status == TransferStatus.SUCCESS && !entry.contentUri.isNullOrBlank()
    val timeText = remember(entry.timestampMillis) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMillis))
    }
    val sizeText = remember(entry.sizeBytes) { formatBytes(entry.sizeBytes) }
    val (statusLabel, badgeBg, badgeFg) = when (entry.status) {
        TransferStatus.SUCCESS -> Triple(
            stringResource(R.string.ftp_logs_status_success),
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        TransferStatus.FAILED -> Triple(
            stringResource(R.string.ftp_logs_status_failed),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        TransferStatus.IGNORED_RAW -> Triple(
            stringResource(R.string.ftp_logs_status_ignored_raw),
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (canOpen) {
                    Modifier.clickable { onOpen(entry.contentUri) }
                } else {
                    Modifier
                },
            ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    StatusBadge(
                        text = statusLabel,
                        containerColor = badgeBg,
                        contentColor = badgeFg,
                    )
                }
                Text(
                    text = sizeText,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = entry.originalFileName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )

            if (!entry.savedFileName.isNullOrBlank() && entry.savedFileName != entry.originalFileName) {
                Text(
                    text = stringResource(R.string.ftp_logs_saved_as, entry.savedFileName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!entry.detail.isNullOrBlank()) {
                Text(
                    text = entry.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (entry.status == TransferStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            if (canOpen) {
                Text(
                    text = stringResource(R.string.ftp_logs_open_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
        )
    }
}

@Composable
private fun modeLabel(mode: FtpNetworkMode): String = when (mode) {
    FtpNetworkMode.WIFI_DIRECT_GO -> stringResource(R.string.ftp_mode_wifi_direct)
    FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> stringResource(R.string.ftp_mode_local_hotspot)
    FtpNetworkMode.EXISTING_WIFI -> stringResource(R.string.ftp_mode_existing_wifi)
}

internal fun requiredFtpPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> = buildList {
    if (isLocalNetworkPermissionRequired(sdkInt)) {
        add(PERMISSION_ACCESS_LOCAL_NETWORK)
    }
    if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    if (sdkInt <= Build.VERSION_CODES.P) {
        add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
}

internal fun hasRequiredFtpPermissions(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = requiredFtpPermissions(sdkInt).all { isPermissionGranted(context, it) }

private fun isPermissionGranted(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(context, permission) ==
        PackageManager.PERMISSION_GRANTED
}

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        // Ignored if system settings activity is unavailable.
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun openInGallery(context: Context, uriString: String, onError: () -> Unit) {
    val uri = uriString.toUri()
    val mimeType = context.contentResolver.getType(uri) ?: "image/*"
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onError()
    } catch (_: Exception) {
        onError()
    }
}

private fun formatBytes(sizeBytes: Long): String {
    return when {
        sizeBytes >= 1024L * 1024L ->
            String.format(Locale.US, "%.2f MB", sizeBytes / (1024.0 * 1024.0))
        sizeBytes >= 1024L ->
            String.format(Locale.US, "%.1f KB", sizeBytes / 1024.0)
        else -> "$sizeBytes B"
    }
}
