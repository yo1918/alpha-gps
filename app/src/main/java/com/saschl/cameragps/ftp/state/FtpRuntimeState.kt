/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

object FtpRuntimeState {

    const val MAX_LOG_ENTRIES = 100

    private val nextLogId = AtomicLong(1L)
    private val _state = MutableStateFlow(FtpRuntimeSnapshot())
    val state: StateFlow<FtpRuntimeSnapshot> = _state.asStateFlow()

    fun current(): FtpRuntimeSnapshot = _state.value

    fun setStarting(connectionInfo: FtpConnectionInfo? = null) {
        _state.update { current ->
            current.copy(
                status = FtpServerStatus.STARTING,
                connectionInfo = connectionInfo,
                receivedCount = 0,
                errorMessage = null,
                infoMessage = null,
            )
        }
    }

    fun setRunning(connectionInfo: FtpConnectionInfo, infoMessage: String? = null) {
        _state.update { current ->
            current.copy(
                status = FtpServerStatus.RUNNING,
                connectionInfo = connectionInfo,
                errorMessage = null,
                infoMessage = infoMessage,
            )
        }
    }

    fun updateConnectionInfo(connectionInfo: FtpConnectionInfo, infoMessage: String? = null) {
        _state.update { current ->
            current.copy(
                connectionInfo = connectionInfo,
                infoMessage = infoMessage ?: current.infoMessage,
            )
        }
    }

    fun setError(errorMessage: String) {
        _state.update { current ->
            current.copy(
                status = FtpServerStatus.ERROR,
                connectionInfo = null,
                errorMessage = errorMessage,
            )
        }
    }

    fun setStopped(infoMessage: String? = null, errorMessage: String? = null) {
        _state.update { current ->
            val targetStatus = if (errorMessage != null) FtpServerStatus.ERROR else FtpServerStatus.STOPPED
            current.copy(
                status = targetStatus,
                connectionInfo = null,
                infoMessage = infoMessage,
                errorMessage = errorMessage,
            )
        }
    }

    fun appendLog(
        originalFileName: String,
        savedFileName: String?,
        sizeBytes: Long,
        status: TransferStatus,
        detail: String?,
        contentUri: String?,
        timestampMillis: Long = System.currentTimeMillis(),
    ): FtpTransferLogEntry {
        val entry = FtpTransferLogEntry(
            id = nextLogId.getAndIncrement(),
            timestampMillis = timestampMillis,
            originalFileName = originalFileName,
            savedFileName = savedFileName,
            sizeBytes = sizeBytes,
            status = status,
            detail = detail,
            contentUri = contentUri,
        )
        _state.update { current ->
            val updatedLogs = (listOf(entry) + current.logs).take(MAX_LOG_ENTRIES)
            val updatedCount = if (status == TransferStatus.SUCCESS) {
                current.receivedCount + 1
            } else {
                current.receivedCount
            }
            current.copy(
                receivedCount = updatedCount,
                logs = updatedLogs,
            )
        }
        return entry
    }

    fun clearLogs() {
        _state.update { current ->
            current.copy(logs = emptyList())
        }
    }

    fun nextEntryId(): Long = nextLogId.getAndIncrement()
}
