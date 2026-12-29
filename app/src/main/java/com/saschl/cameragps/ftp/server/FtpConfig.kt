/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.server

import com.saschl.cameragps.ftp.state.FtpTransferLogEntry
import java.io.File
import java.net.InetAddress

data class FtpServerConfig(
    val bindAddress: InetAddress,
    val port: Int,
    val passivePortStart: Int,
    val passivePortEnd: Int,
    val username: String,
    val password: String,
    val allowAnonymous: Boolean,
    val saveRawEnabled: Boolean,
    val incomingDir: File,
    val dataTimeoutMs: Int = DEFAULT_DATA_TIMEOUT_MS,
    val controlTimeoutMs: Int = DEFAULT_CONTROL_TIMEOUT_MS,
) {
    companion object {
        const val DEFAULT_DATA_TIMEOUT_MS = 30_000
        const val DEFAULT_CONTROL_TIMEOUT_MS = 120_000
    }
}

sealed class FtpStartException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class PortInUse(val port: Int, cause: Throwable? = null) :
        FtpStartException("Port $port is already in use", cause)

    class InvalidBindAddress(val host: String?, cause: Throwable? = null) :
        FtpStartException("Invalid bind address: $host", cause)

    class IoError(val detail: String, cause: Throwable? = null) :
        FtpStartException("FTP server I/O error: $detail", cause)
}

sealed class FtpCommitResult {
    data class Saved(
        val savedFileName: String,
        val uriString: String?,
        val detail: String? = null,
    ) : FtpCommitResult()

    data class Failed(
        val detail: String,
    ) : FtpCommitResult()
}

interface FtpServerCallbacks {
    fun onTransferActivity() {}

    fun onFileReady(
        originalFileName: String,
        tempFile: File,
        sizeBytes: Long,
    ): FtpCommitResult

    fun onTransferLog(entry: FtpTransferLogEntry) {}
}
