/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.state

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

class FtpSettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadAndEnsureCredentials())
    val settings: StateFlow<FtpSettings> = _settings.asStateFlow()

    fun current(): FtpSettings = _settings.value

    fun reload(): FtpSettings {
        val loaded = loadAndEnsureCredentials()
        _settings.value = loaded
        return loaded
    }

    fun update(transform: (FtpSettings) -> FtpSettings): FtpSettings {
        val updated = normalize(transform(_settings.value))
        persist(updated)
        _settings.value = updated
        return updated
    }

    fun save(newSettings: FtpSettings): FtpSettings {
        val normalized = normalize(newSettings)
        persist(normalized)
        _settings.value = normalized
        return normalized
    }

    fun regenerateFtpPassword(): FtpSettings = update {
        it.copy(password = generateFtpPassword())
    }

    fun regenerateWifiPassphrase(): FtpSettings = update {
        it.copy(wifiDirectPassphrase = generateWifiPassphrase())
    }

    private fun loadAndEnsureCredentials(): FtpSettings {
        var needsPersist = false

        val storedMode = prefs.getString(KEY_NETWORK_MODE, null)
        val networkMode = FtpNetworkMode.entries.firstOrNull { it.name == storedMode }
            ?: FtpNetworkMode.WIFI_DIRECT_GO

        val storedPort = prefs.getInt(KEY_PORT, FtpSettings.DEFAULT_PORT)
        val port = if (FtpSettings.isValidPort(storedPort)) storedPort else FtpSettings.DEFAULT_PORT

        val rawPassiveStart = prefs.getInt(KEY_PASSIVE_START, FtpSettings.DEFAULT_PASSIVE_PORT_START)
        val rawPassiveEnd = prefs.getInt(KEY_PASSIVE_END, FtpSettings.DEFAULT_PASSIVE_PORT_END)
        val (passiveStart, passiveEnd) = if (FtpSettings.isValidPassivePortRange(rawPassiveStart, rawPassiveEnd)) {
            rawPassiveStart to rawPassiveEnd
        } else {
            FtpSettings.DEFAULT_PASSIVE_PORT_START to FtpSettings.DEFAULT_PASSIVE_PORT_END
        }

        val rawUsername = prefs.getString(KEY_USERNAME, null)?.trim().orEmpty()
        val username = rawUsername.ifEmpty {
            needsPersist = true
            FtpSettings.DEFAULT_USERNAME
        }

        val rawPassword = prefs.getString(KEY_PASSWORD, null).orEmpty()
        val password = rawPassword.ifEmpty {
            needsPersist = true
            generateFtpPassword()
        }

        val allowAnonymous = prefs.getBoolean(KEY_ALLOW_ANONYMOUS, false)

        val rawSuffix = prefs.getString(KEY_WIFI_DIRECT_SUFFIX, FtpSettings.DEFAULT_WIFI_DIRECT_SUFFIX).orEmpty()
        val suffix = FtpSettings.sanitizeWifiDirectSuffix(rawSuffix)

        val rawWifiPass = prefs.getString(KEY_WIFI_DIRECT_PASSPHRASE, null).orEmpty()
        val wifiPassphrase = if (FtpSettings.isValidWifiPassphrase(rawWifiPass)) {
            rawWifiPass
        } else {
            needsPersist = true
            generateWifiPassphrase()
        }

        val storedBand = prefs.getString(KEY_WIFI_DIRECT_BAND, null)
        val band = WifiDirectBand.entries.firstOrNull { it.name == storedBand }
            ?: WifiDirectBand.BAND_5GHZ

        val saveRawEnabled = prefs.getBoolean(KEY_SAVE_RAW_ENABLED, false)
        val folderOrganizationMode = if (prefs.contains(KEY_FOLDER_ORGANIZATION_MODE)) {
            val storedOrgMode = prefs.getString(KEY_FOLDER_ORGANIZATION_MODE, null)
            FtpFolderOrganizationMode.entries.firstOrNull { it.name == storedOrgMode }
                ?: FtpFolderOrganizationMode.MODEL_DATE
        } else if (!prefs.getBoolean(KEY_ORGANIZE_BY_MODEL_AND_DATE, true)) {
            FtpFolderOrganizationMode.SINGLE
        } else {
            FtpFolderOrganizationMode.MODEL_DATE
        }
        val notifyOnReceive = prefs.getBoolean(KEY_NOTIFY_ON_RECEIVE, true)

        val storedTimeout = prefs.getString(KEY_IDLE_TIMEOUT, null)
        val idleTimeout = IdleTimeoutOption.entries.firstOrNull { it.name == storedTimeout }
            ?: IdleTimeoutOption.MIN_30

        val loaded = FtpSettings(
            networkMode = networkMode,
            port = port,
            passivePortStart = passiveStart,
            passivePortEnd = passiveEnd,
            username = username,
            password = password,
            allowAnonymous = allowAnonymous,
            wifiDirectSsidSuffix = suffix,
            wifiDirectPassphrase = wifiPassphrase,
            wifiDirectBand = band,
            saveRawEnabled = saveRawEnabled,
            folderOrganizationMode = folderOrganizationMode,
            notifyOnReceive = notifyOnReceive,
            idleTimeout = idleTimeout,
        )

        if (needsPersist) {
            persist(loaded)
        }
        return loaded
    }

    private fun normalize(settings: FtpSettings): FtpSettings {
        val port = if (FtpSettings.isValidPort(settings.port)) {
            settings.port
        } else {
            FtpSettings.DEFAULT_PORT
        }
        val (passiveStart, passiveEnd) = if (
            FtpSettings.isValidPassivePortRange(settings.passivePortStart, settings.passivePortEnd)
        ) {
            settings.passivePortStart to settings.passivePortEnd
        } else {
            FtpSettings.DEFAULT_PASSIVE_PORT_START to FtpSettings.DEFAULT_PASSIVE_PORT_END
        }
        val username = settings.username.trim().ifEmpty { FtpSettings.DEFAULT_USERNAME }
        val password = settings.password.ifEmpty { generateFtpPassword() }
        val suffix = FtpSettings.sanitizeWifiDirectSuffix(settings.wifiDirectSsidSuffix)
        val wifiPassphrase = if (FtpSettings.isValidWifiPassphrase(settings.wifiDirectPassphrase)) {
            settings.wifiDirectPassphrase
        } else {
            generateWifiPassphrase()
        }
        return settings.copy(
            port = port,
            passivePortStart = passiveStart,
            passivePortEnd = passiveEnd,
            username = username,
            password = password,
            wifiDirectSsidSuffix = suffix,
            wifiDirectPassphrase = wifiPassphrase,
        )
    }

    private fun persist(settings: FtpSettings) {
        prefs.edit {
            putString(KEY_NETWORK_MODE, settings.networkMode.name)
            putInt(KEY_PORT, settings.port)
            putInt(KEY_PASSIVE_START, settings.passivePortStart)
            putInt(KEY_PASSIVE_END, settings.passivePortEnd)
            putString(KEY_USERNAME, settings.username)
            putString(KEY_PASSWORD, settings.password)
            putBoolean(KEY_ALLOW_ANONYMOUS, settings.allowAnonymous)
            putString(KEY_WIFI_DIRECT_SUFFIX, settings.wifiDirectSsidSuffix)
            putString(KEY_WIFI_DIRECT_PASSPHRASE, settings.wifiDirectPassphrase)
            putString(KEY_WIFI_DIRECT_BAND, settings.wifiDirectBand.name)
            putBoolean(KEY_SAVE_RAW_ENABLED, settings.saveRawEnabled)
            putString(KEY_FOLDER_ORGANIZATION_MODE, settings.folderOrganizationMode.name)
            putBoolean(KEY_NOTIFY_ON_RECEIVE, settings.notifyOnReceive)
            putString(KEY_IDLE_TIMEOUT, settings.idleTimeout.name)
        }
    }

    companion object {
        const val PREFS_NAME = "alpha_gps_ftp_settings"

        private const val KEY_NETWORK_MODE = "network_mode"
        private const val KEY_PORT = "port"
        private const val KEY_PASSIVE_START = "passive_port_start"
        private const val KEY_PASSIVE_END = "passive_port_end"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_ALLOW_ANONYMOUS = "allow_anonymous"
        private const val KEY_WIFI_DIRECT_SUFFIX = "wifi_direct_ssid_suffix"
        private const val KEY_WIFI_DIRECT_PASSPHRASE = "wifi_direct_passphrase"
        private const val KEY_WIFI_DIRECT_BAND = "wifi_direct_band"
        private const val KEY_SAVE_RAW_ENABLED = "save_raw_enabled"
        private const val KEY_FOLDER_ORGANIZATION_MODE = "folder_organization_mode"
        private const val KEY_ORGANIZE_BY_MODEL_AND_DATE = "organize_by_model_and_date"
        private const val KEY_NOTIFY_ON_RECEIVE = "notify_on_receive"
        private const val KEY_IDLE_TIMEOUT = "idle_timeout"

        // Exclude visually ambiguous characters: 0, O, o, 1, l, I
        private const val UNAMBIGUOUS_ALPHANUM =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789"
        private const val FTP_PASSWORD_LENGTH = 8
        private const val WIFI_PASSPHRASE_LENGTH = 10

        private val secureRandom = SecureRandom()

        fun generateFtpPassword(): String = randomString(FTP_PASSWORD_LENGTH)

        fun generateWifiPassphrase(): String = randomString(WIFI_PASSPHRASE_LENGTH)

        private fun randomString(length: Int): String {
            return buildString(length) {
                repeat(length) {
                    val idx = secureRandom.nextInt(UNAMBIGUOUS_ALPHANUM.length)
                    append(UNAMBIGUOUS_ALPHANUM[idx])
                }
            }
        }
    }
}
