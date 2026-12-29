/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Added in AlphaGPS fork (2026-12-28): Sony camera FTP setup guide sheet.
 */
package com.saschl.cameragps.ui.ftp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.saschl.cameragps.R
import com.saschl.cameragps.ftp.state.FtpConnectionInfo
import com.saschl.cameragps.ftp.state.FtpNetworkMode
import com.saschl.cameragps.ftp.state.FtpSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SonyFtpGuideSheet(
    settings: FtpSettings,
    connectionInfo: FtpConnectionInfo?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val effectiveMode = connectionInfo?.mode ?: settings.networkMode
    val displayIp = connectionInfo?.ipAddress
        ?: if (effectiveMode == FtpNetworkMode.WIFI_DIRECT_GO) {
            WIFI_DIRECT_DEFAULT_IP
        } else {
            stringResource(R.string.ftp_conn_value_pending)
        }
    val displayPort = connectionInfo?.port ?: settings.port
    val displaySsid = connectionInfo?.ssid
        ?: when (effectiveMode) {
            FtpNetworkMode.WIFI_DIRECT_GO -> settings.wifiDirectSsid
            FtpNetworkMode.LOCAL_ONLY_HOTSPOT -> stringResource(R.string.ftp_conn_value_pending)
            FtpNetworkMode.EXISTING_WIFI -> stringResource(R.string.ftp_conn_value_current_wifi)
        }
    val displayWifiPassword = connectionInfo?.wifiPassword
        ?: if (effectiveMode == FtpNetworkMode.WIFI_DIRECT_GO) {
            settings.wifiDirectPassphrase
        } else {
            null
        }
    val allowAnonymous = connectionInfo?.allowAnonymous ?: settings.allowAnonymous
    val displayUsername = connectionInfo?.username ?: settings.username
    val displayPassword = connectionInfo?.password ?: settings.password

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ftp_guide_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.ftp_guide_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ftp_guide_current_values_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    GuideValueRow(
                        label = stringResource(R.string.ftp_conn_ssid),
                        value = displaySsid,
                    )
                    if (!displayWifiPassword.isNullOrEmpty()) {
                        GuideValueRow(
                            label = stringResource(R.string.ftp_conn_wifi_password),
                            value = displayWifiPassword,
                        )
                    }
                    GuideValueRow(
                        label = stringResource(R.string.ftp_conn_ip),
                        value = displayIp,
                    )
                    GuideValueRow(
                        label = stringResource(R.string.ftp_conn_port),
                        value = displayPort.toString(),
                    )
                    if (allowAnonymous) {
                        GuideValueRow(
                            label = stringResource(R.string.ftp_conn_username),
                            value = stringResource(R.string.ftp_conn_anonymous_allowed),
                        )
                    } else {
                        GuideValueRow(
                            label = stringResource(R.string.ftp_conn_username),
                            value = displayUsername,
                        )
                        GuideValueRow(
                            label = stringResource(R.string.ftp_conn_password),
                            value = displayPassword,
                        )
                    }
                }
            }

            GuideStepCard(
                title = stringResource(R.string.ftp_guide_server_profile_title),
                body = stringResource(
                    R.string.ftp_guide_server_profile_body,
                    displayIp,
                    displayPort,
                ),
            )

            GuideStepCard(
                title = stringResource(R.string.ftp_guide_wifi_title),
                body = stringResource(R.string.ftp_guide_wifi_body, displaySsid),
            )

            GuideStepCard(
                title = stringResource(R.string.ftp_guide_jpeg_title),
                body = stringResource(R.string.ftp_guide_jpeg_body),
            )

            HorizontalDivider()

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ftp_guide_tip_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        text = stringResource(R.string.ftp_guide_tip_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.ftp_action_close))
            }
        }
    }
}

@Composable
private fun GuideValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun GuideStepCard(title: String, body: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
