/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.state

enum class FtpNetworkMode {
    WIFI_DIRECT_GO,
    LOCAL_ONLY_HOTSPOT,
    EXISTING_WIFI,
}

enum class WifiDirectBand {
    BAND_5GHZ,
    BAND_2GHZ,
    AUTO,
}

enum class IdleTimeoutOption(val minutes: Int?) {
    OFF(null),
    MIN_15(15),
    MIN_30(30),
    MIN_60(60),
}

enum class FtpServerStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR,
}

enum class TransferStatus {
    SUCCESS,
    FAILED,
    IGNORED_RAW,
}

enum class FtpFolderOrganizationMode {
    SINGLE,
    MODEL_SLASH_DATE,
    MODEL_DATE,
    DATE_MODEL,
}

data class FtpSettings(
    val networkMode: FtpNetworkMode = FtpNetworkMode.WIFI_DIRECT_GO,
    val port: Int = DEFAULT_PORT,
    val passivePortStart: Int = DEFAULT_PASSIVE_PORT_START,
    val passivePortEnd: Int = DEFAULT_PASSIVE_PORT_END,
    val username: String = DEFAULT_USERNAME,
    val password: String = "",
    val allowAnonymous: Boolean = false,
    val wifiDirectSsidSuffix: String = DEFAULT_WIFI_DIRECT_SUFFIX,
    val wifiDirectPassphrase: String = "",
    val wifiDirectBand: WifiDirectBand = WifiDirectBand.BAND_5GHZ,
    val saveRawEnabled: Boolean = false,
    val folderOrganizationMode: FtpFolderOrganizationMode = FtpFolderOrganizationMode.MODEL_DATE,
    val notifyOnReceive: Boolean = true,
    val idleTimeout: IdleTimeoutOption = IdleTimeoutOption.MIN_30,
) {
    val wifiDirectSsid: String
        get() = buildValidWifiDirectSsid(wifiDirectSsidSuffix)

    companion object {
        const val DEFAULT_PORT = 2121
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
        const val DEFAULT_PASSIVE_PORT_START = 50000
        const val DEFAULT_PASSIVE_PORT_END = 50010
        const val DEFAULT_USERNAME = "sony"
        const val DEFAULT_WIFI_DIRECT_SUFFIX = "AlphaGPS"
        const val WIFI_DIRECT_PREFIX = "DIRECT-AG-"
        const val MIN_WIFI_DIRECT_SSID_BYTES = 9
        const val MAX_WIFI_DIRECT_SSID_BYTES = 32
        const val MIN_WIFI_PASSPHRASE_LEN = 8
        const val MAX_WIFI_PASSPHRASE_LEN = 63

        private val WIFI_DIRECT_SSID_REGEX = Regex("^DIRECT-[A-Za-z0-9]{2}.*")

        fun isValidPort(port: Int): Boolean = port in MIN_PORT..MAX_PORT

        fun isValidPassivePortRange(start: Int, end: Int): Boolean =
            start in MIN_PORT..MAX_PORT && end in MIN_PORT..MAX_PORT && start <= end

        fun isValidWifiDirectSsid(ssid: String): Boolean {
            val byteLength = ssid.toByteArray(Charsets.UTF_8).size
            return byteLength in MIN_WIFI_DIRECT_SSID_BYTES..MAX_WIFI_DIRECT_SSID_BYTES &&
                WIFI_DIRECT_SSID_REGEX.matches(ssid)
        }

        fun isValidWifiPassphrase(passphrase: String): Boolean {
            if (passphrase.length !in MIN_WIFI_PASSPHRASE_LEN..MAX_WIFI_PASSPHRASE_LEN) {
                return false
            }
            return passphrase.all { ch -> ch.code in 0x20..0x7E }
        }

        fun sanitizeWifiDirectSuffix(rawSuffix: String): String {
            val filtered = buildString {
                for (ch in rawSuffix) {
                    if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_') {
                        append(ch)
                    }
                }
            }
            return filtered.ifEmpty { DEFAULT_WIFI_DIRECT_SUFFIX }
        }

        fun buildValidWifiDirectSsid(suffix: String): String {
            val cleanSuffix = sanitizeWifiDirectSuffix(suffix)
            val maxSuffixBytes = MAX_WIFI_DIRECT_SSID_BYTES - WIFI_DIRECT_PREFIX.toByteArray(Charsets.UTF_8).size
            val trimmedSuffix = cleanSuffix.take(maxSuffixBytes)
            val candidate = WIFI_DIRECT_PREFIX + trimmedSuffix
            return if (isValidWifiDirectSsid(candidate)) {
                candidate
            } else {
                WIFI_DIRECT_PREFIX + DEFAULT_WIFI_DIRECT_SUFFIX
            }
        }
    }
}

data class FtpTransferLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val originalFileName: String,
    val savedFileName: String?,
    val sizeBytes: Long,
    val status: TransferStatus,
    val detail: String?,
    val contentUri: String?,
)

data class FtpConnectionInfo(
    val mode: FtpNetworkMode,
    val ssid: String?,
    val wifiPassword: String?,
    val ipAddress: String?,
    val port: Int,
    val username: String,
    val password: String,
    val allowAnonymous: Boolean,
    val bandLabel: String? = null,
)

data class FtpRuntimeSnapshot(
    val status: FtpServerStatus = FtpServerStatus.STOPPED,
    val connectionInfo: FtpConnectionInfo? = null,
    val receivedCount: Int = 0,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val logs: List<FtpTransferLogEntry> = emptyList(),
)
