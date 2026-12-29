/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Added in AlphaGPS fork (2026-12-28): built-in local FTP photo receiver UI.
 */
package com.saschl.cameragps.ui.ftp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saschl.cameragps.R
import com.saschl.cameragps.ftp.state.FtpSettings
import com.saschl.cameragps.ftp.state.FtpSettingsStore
import com.saschl.cameragps.ftp.state.WifiDirectBand

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FtpSettingsDialog(
    initialSettings: FtpSettings,
    onDismiss: () -> Unit,
    onSave: (FtpSettings) -> Unit,
) {
    var portText by remember(initialSettings) { mutableStateOf(initialSettings.port.toString()) }
    var passiveStartText by remember(initialSettings) {
        mutableStateOf(initialSettings.passivePortStart.toString())
    }
    var passiveEndText by remember(initialSettings) {
        mutableStateOf(initialSettings.passivePortEnd.toString())
    }
    var usernameText by remember(initialSettings) { mutableStateOf(initialSettings.username) }
    var passwordText by remember(initialSettings) { mutableStateOf(initialSettings.password) }
    var allowAnonymous by remember(initialSettings) {
        mutableStateOf(initialSettings.allowAnonymous)
    }
    var ssidSuffixText by remember(initialSettings) {
        mutableStateOf(initialSettings.wifiDirectSsidSuffix)
    }
    var wifiPassText by remember(initialSettings) {
        mutableStateOf(initialSettings.wifiDirectPassphrase)
    }
    var selectedBand by remember(initialSettings) {
        mutableStateOf(initialSettings.wifiDirectBand)
    }

    val parsedPort = portText.trim().toIntOrNull()
    val isPortValid = parsedPort != null && FtpSettings.isValidPort(parsedPort)

    val parsedPassiveStart = passiveStartText.trim().toIntOrNull()
    val parsedPassiveEnd = passiveEndText.trim().toIntOrNull()
    val isPassiveValid = parsedPassiveStart != null &&
        parsedPassiveEnd != null &&
        FtpSettings.isValidPassivePortRange(parsedPassiveStart, parsedPassiveEnd)

    val trimmedUsername = usernameText.trim()
    val isUsernameValid = trimmedUsername.isNotEmpty()
    val isPasswordValid = allowAnonymous || passwordText.isNotEmpty()

    val validSuffixChars = ssidSuffixText.isNotEmpty() && ssidSuffixText.all { ch ->
        ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_'
    }
    val previewSsid = FtpSettings.WIFI_DIRECT_PREFIX + ssidSuffixText
    val previewSsidBytes = previewSsid.toByteArray(Charsets.UTF_8).size
    val isSsidValid = validSuffixChars && FtpSettings.isValidWifiDirectSsid(previewSsid)
    val isWifiPassValid = FtpSettings.isValidWifiPassphrase(wifiPassText)

    val allValid = isPortValid &&
        isPassiveValid &&
        isUsernameValid &&
        isPasswordValid &&
        isSsidValid &&
        isWifiPassValid

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.ftp_settings_title),
                    style = MaterialTheme.typography.titleLarge,
                )

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { input ->
                            portText = input.filter { it.isDigit() }.take(5)
                        },
                        label = { Text(stringResource(R.string.ftp_settings_port_label)) },
                        supportingText = {
                            Text(
                                text = if (isPortValid) {
                                    stringResource(R.string.ftp_settings_port_hint)
                                } else {
                                    stringResource(R.string.ftp_settings_error_port)
                                },
                            )
                        },
                        isError = !isPortValid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = passiveStartText,
                            onValueChange = { input ->
                                passiveStartText = input.filter { it.isDigit() }.take(5)
                            },
                            label = {
                                Text(stringResource(R.string.ftp_settings_passive_start_label))
                            },
                            isError = !isPassiveValid,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = passiveEndText,
                            onValueChange = { input ->
                                passiveEndText = input.filter { it.isDigit() }.take(5)
                            },
                            label = {
                                Text(stringResource(R.string.ftp_settings_passive_end_label))
                            },
                            isError = !isPassiveValid,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = if (isPassiveValid) {
                            stringResource(R.string.ftp_settings_passive_hint)
                        } else {
                            stringResource(R.string.ftp_settings_error_passive_range)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isPassiveValid) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )

                    HorizontalDivider()

                    OutlinedTextField(
                        value = usernameText,
                        onValueChange = { usernameText = it },
                        label = { Text(stringResource(R.string.ftp_settings_username_label)) },
                        supportingText = if (!isUsernameValid) {
                            { Text(stringResource(R.string.ftp_settings_error_username)) }
                        } else {
                            null
                        },
                        isError = !isUsernameValid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = passwordText,
                        onValueChange = { passwordText = it },
                        label = { Text(stringResource(R.string.ftp_settings_password_label)) },
                        supportingText = if (!isPasswordValid) {
                            { Text(stringResource(R.string.ftp_settings_error_password)) }
                        } else {
                            null
                        },
                        isError = !isPasswordValid,
                        singleLine = true,
                        trailingIcon = {
                            TextButton(
                                onClick = { passwordText = FtpSettingsStore.generateFtpPassword() },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_ftp_refresh_24),
                                    contentDescription = null,
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.ftp_settings_generate))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ftp_settings_anonymous_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.ftp_settings_anonymous_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = allowAnonymous,
                            onCheckedChange = { allowAnonymous = it },
                        )
                    }

                    HorizontalDivider()

                    Text(
                        text = stringResource(R.string.ftp_settings_wifi_section),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    OutlinedTextField(
                        value = ssidSuffixText,
                        onValueChange = { ssidSuffixText = it.take(24) },
                        label = { Text(stringResource(R.string.ftp_settings_ssid_suffix_label)) },
                        prefix = {
                            Text(
                                text = FtpSettings.WIFI_DIRECT_PREFIX,
                                fontFamily = FontFamily.Monospace,
                            )
                        },
                        supportingText = {
                            val text = when {
                                !validSuffixChars ->
                                    stringResource(R.string.ftp_settings_error_ssid_chars)
                                !isSsidValid ->
                                    stringResource(R.string.ftp_settings_error_ssid)
                                else ->
                                    stringResource(
                                        R.string.ftp_settings_ssid_preview,
                                        previewSsid,
                                        previewSsidBytes,
                                    )
                            }
                            Text(text)
                        },
                        isError = !isSsidValid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = wifiPassText,
                        onValueChange = { wifiPassText = it },
                        label = { Text(stringResource(R.string.ftp_settings_wifi_pass_label)) },
                        supportingText = {
                            Text(
                                if (isWifiPassValid) {
                                    stringResource(R.string.ftp_settings_wifi_pass_hint)
                                } else {
                                    stringResource(R.string.ftp_settings_error_wifi_pass)
                                },
                            )
                        },
                        isError = !isWifiPassValid,
                        singleLine = true,
                        trailingIcon = {
                            TextButton(
                                onClick = {
                                    wifiPassText = FtpSettingsStore.generateWifiPassphrase()
                                },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_ftp_refresh_24),
                                    contentDescription = null,
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.ftp_settings_generate))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.ftp_settings_band_label),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            WifiDirectBand.entries.forEach { band ->
                                val label = when (band) {
                                    WifiDirectBand.BAND_5GHZ ->
                                        stringResource(R.string.ftp_band_5ghz)
                                    WifiDirectBand.BAND_2GHZ ->
                                        stringResource(R.string.ftp_band_2ghz)
                                    WifiDirectBand.AUTO ->
                                        stringResource(R.string.ftp_band_auto)
                                }
                                FilterChip(
                                    selected = selectedBand == band,
                                    onClick = { selectedBand = band },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.ftp_action_cancel))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        enabled = allValid,
                        onClick = {
                            onSave(
                                initialSettings.copy(
                                    port = parsedPort!!,
                                    passivePortStart = parsedPassiveStart!!,
                                    passivePortEnd = parsedPassiveEnd!!,
                                    username = trimmedUsername,
                                    password = passwordText,
                                    allowAnonymous = allowAnonymous,
                                    wifiDirectSsidSuffix = ssidSuffixText,
                                    wifiDirectPassphrase = wifiPassText,
                                    wifiDirectBand = selectedBand,
                                ),
                            )
                        },
                    ) {
                        Text(stringResource(R.string.ftp_action_save))
                    }
                }
            }
        }
    }
}
