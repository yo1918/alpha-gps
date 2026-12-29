/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.server

import com.saschl.cameragps.ftp.state.FtpRuntimeState
import com.saschl.cameragps.ftp.state.FtpTransferLogEntry
import com.saschl.cameragps.ftp.state.TransferStatus
import com.saschl.cameragps.ftp.storage.FtpFileNameResolver
import com.saschl.cameragps.ftp.storage.FtpFileValidator
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.UUID

class FtpSessionHandler(
    private val controlSocket: Socket,
    private val configProvider: () -> FtpServerConfig,
    private val passivePortPool: FtpPassivePortPool,
    private val callbacks: FtpServerCallbacks,
    private val onFinished: (FtpSessionHandler) -> Unit,
) : Runnable {

    private val config: FtpServerConfig
        get() = configProvider()

    private var writer: BufferedWriter? = null
    private var pendingUser: String? = null
    private var authenticated = false
    private var currentDir = "/"
    private var pendingRenameFrom: String? = null

    @Volatile
    private var closed = false

    @Volatile
    private var activePassiveSocket: ServerSocket? = null

    @Volatile
    private var activeDataSocket: Socket? = null

    override fun run() {
        try {
            controlSocket.soTimeout = config.controlTimeoutMs
            val reader = BufferedReader(InputStreamReader(controlSocket.getInputStream(), Charsets.UTF_8))
            writer = BufferedWriter(OutputStreamWriter(controlSocket.getOutputStream(), Charsets.UTF_8))

            sendReply(220, "AlphaGPS FTP Receiver ready")

            while (!closed) {
                val line = try {
                    reader.readLine()
                } catch (_: IOException) {
                    null
                } ?: break

                val cmd = FtpCommandParser.parse(line) ?: continue
                if (!handleCommand(cmd)) {
                    break
                }
            }
        } catch (_: IOException) {
            // Client disconnected or server shut down.
        } finally {
            close()
            onFinished(this)
        }
    }

    private fun handleCommand(cmd: FtpCommand): Boolean {
        return when (cmd.name) {
            "USER" -> {
                pendingUser = cmd.argument.trim()
                authenticated = false
                sendReply(331, "Password required for ${pendingUser.orEmpty()}")
                true
            }

            "PASS" -> {
                handlePass(cmd.argument)
                true
            }

            "SYST" -> {
                sendReply(215, "UNIX Type: L8")
                true
            }

            "FEAT" -> {
                sendMultiLine(
                    211,
                    "Features:",
                    listOf("UTF8", "SIZE", "PASV", "EPSV"),
                    "End",
                )
                true
            }

            "OPTS" -> {
                val normalized = cmd.argument.trim().uppercase(Locale.US)
                if (normalized == "UTF8 ON" || normalized == "UTF8") {
                    sendReply(200, "UTF8 mode enabled")
                } else {
                    sendReply(501, "Option not supported")
                }
                true
            }

            "PWD", "XPWD" -> {
                if (requireAuth()) {
                    sendReply(257, "\"$currentDir\" is the current directory")
                }
                true
            }

            "CWD" -> {
                if (requireAuth()) {
                    currentDir = normalizeVirtualPath(currentDir, cmd.argument)
                    sendReply(250, "Directory successfully changed")
                }
                true
            }

            "CDUP" -> {
                if (requireAuth()) {
                    currentDir = parentVirtualPath(currentDir)
                    sendReply(250, "Directory successfully changed")
                }
                true
            }

            "MKD", "XMKD" -> {
                if (requireAuth()) {
                    val path = normalizeVirtualPath(currentDir, cmd.argument)
                    sendReply(257, "\"$path\" created")
                }
                true
            }

            "TYPE" -> {
                val typeArg = cmd.argument.trim().uppercase(Locale.US)
                if (typeArg.startsWith("I") || typeArg.startsWith("A") || typeArg.startsWith("L")) {
                    sendReply(200, "Type set to ${typeArg.first()}")
                } else {
                    sendReply(504, "Type not implemented")
                }
                true
            }

            "PASV" -> {
                if (requireAuth()) {
                    handlePasv()
                }
                true
            }

            "EPSV" -> {
                if (requireAuth()) {
                    handleEpsv()
                }
                true
            }

            "SIZE" -> {
                if (requireAuth()) {
                    sendReply(550, "File not found")
                }
                true
            }

            "STOR" -> {
                if (requireAuth()) {
                    handleStor(cmd.argument)
                }
                true
            }

            "RNFR" -> {
                if (requireAuth()) {
                    pendingRenameFrom = cmd.argument.trim()
                    sendReply(350, "Ready for RNTO")
                }
                true
            }

            "RNTO" -> {
                if (requireAuth()) {
                    pendingRenameFrom = null
                    sendReply(250, "Rename successful")
                }
                true
            }

            "DELE" -> {
                if (requireAuth()) {
                    sendReply(250, "Delete operation successful")
                }
                true
            }

            "LIST", "NLST" -> {
                if (requireAuth()) {
                    handleEmptyListing()
                }
                true
            }

            "NOOP" -> {
                sendReply(200, "NOOP ok")
                true
            }

            "ABOR" -> {
                closeActiveDataSockets()
                sendReply(226, "Abort successful")
                true
            }

            "QUIT" -> {
                sendReply(221, "Goodbye")
                false
            }

            else -> {
                sendReply(502, "Command not implemented")
                true
            }
        }
    }

    private fun handlePass(passwordArg: String) {
        val user = pendingUser
        if (user.isNullOrEmpty()) {
            sendReply(503, "Login with USER first")
            return
        }

        val isAnonymousUser = user.equals("anonymous", ignoreCase = true) ||
            user.equals("ftp", ignoreCase = true)

        val ok = when {
            isAnonymousUser -> config.allowAnonymous
            else -> user == config.username && passwordArg == config.password
        }

        if (ok) {
            authenticated = true
            sendReply(230, "Login successful")
        } else {
            authenticated = false
            pendingUser = null
            sendReply(530, "Login incorrect")
        }
    }

    private fun requireAuth(): Boolean {
        if (!authenticated) {
            sendReply(530, "Please login with USER and PASS")
            return false
        }
        return true
    }

    private fun handlePasv() {
        closeActiveDataSockets()
        val bindAddress = config.bindAddress as? Inet4Address
        if (bindAddress == null) {
            sendReply(425, "IPv4 passive mode unavailable")
            return
        }

        val passiveSocket = try {
            passivePortPool.openDataSocket(bindAddress, config.dataTimeoutMs)
        } catch (_: IOException) {
            sendReply(425, "Cannot open passive connection")
            return
        }
        activePassiveSocket = passiveSocket

        val ipBytes = bindAddress.address
        val p1 = (passiveSocket.localPort ushr 8) and 0xFF
        val p2 = passiveSocket.localPort and 0xFF
        val response = String.format(
            Locale.US,
            "Entering Passive Mode (%d,%d,%d,%d,%d,%d)",
            ipBytes[0].toInt() and 0xFF,
            ipBytes[1].toInt() and 0xFF,
            ipBytes[2].toInt() and 0xFF,
            ipBytes[3].toInt() and 0xFF,
            p1,
            p2,
        )
        sendReply(227, response)
    }

    private fun handleEpsv() {
        closeActiveDataSockets()
        val passiveSocket = try {
            passivePortPool.openDataSocket(config.bindAddress, config.dataTimeoutMs)
        } catch (_: IOException) {
            sendReply(425, "Cannot open passive connection")
            return
        }
        activePassiveSocket = passiveSocket
        sendReply(229, "Entering Extended Passive Mode (|||${passiveSocket.localPort}|)")
    }

    private fun handleEmptyListing() {
        val passiveSocket = activePassiveSocket
        if (passiveSocket == null) {
            sendReply(425, "Use PASV or EPSV first")
            return
        }

        sendReply(150, "Opening data connection for directory list")
        var dataSocket: Socket? = null
        try {
            dataSocket = passiveSocket.accept()
            activeDataSocket = dataSocket
            dataSocket.soTimeout = config.dataTimeoutMs
            dataSocket.getOutputStream().flush()
            sendReply(226, "Directory send OK")
        } catch (_: IOException) {
            sendReply(426, "Connection closed; transfer aborted")
        } finally {
            closeSocketQuietly(dataSocket)
            activeDataSocket = null
            releasePassiveSocket(passiveSocket)
        }
    }

    private fun handleStor(rawArgument: String) {
        val passiveSocket = activePassiveSocket
        if (passiveSocket == null) {
            sendReply(425, "Use PASV or EPSV first")
            return
        }

        val currentConfig = config
        val sanitizedFileName = FtpFileNameResolver.sanitizeFileName(rawArgument)
        val isIgnoredRaw = FtpFileNameResolver.isRaw(sanitizedFileName) && !currentConfig.saveRawEnabled

        callbacks.onTransferActivity()
        sendReply(150, "Opening BINARY mode data connection for $sanitizedFileName")

        var dataSocket: Socket? = null
        var tempFile: File? = null
        var totalBytes = 0L

        try {
            dataSocket = passiveSocket.accept()
            activeDataSocket = dataSocket
            dataSocket.soTimeout = config.dataTimeoutMs

            val input = dataSocket.getInputStream()
            val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
            var lastActivityNotify = System.currentTimeMillis()

            if (isIgnoredRaw) {
                while (!closed) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    totalBytes += read
                    val now = System.currentTimeMillis()
                    if (now - lastActivityNotify >= ACTIVITY_NOTIFY_INTERVAL_MS) {
                        callbacks.onTransferActivity()
                        lastActivityNotify = now
                    }
                }
                if (closed) {
                    throw IOException("Session closed during transfer")
                }
                callbacks.onTransferActivity()
                emitLog(
                    originalFileName = sanitizedFileName,
                    savedFileName = null,
                    sizeBytes = totalBytes,
                    status = TransferStatus.IGNORED_RAW,
                    detail = "RAW saving disabled; acknowledged and ignored",
                    contentUri = null,
                )
                sendReply(226, "Transfer complete")
                return
            }

            if (!config.incomingDir.exists()) {
                config.incomingDir.mkdirs()
            }
            tempFile = File(config.incomingDir, "${UUID.randomUUID()}.tmp")

            tempFile.outputStream().use { out ->
                while (!closed) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    totalBytes += read
                    val now = System.currentTimeMillis()
                    if (now - lastActivityNotify >= ACTIVITY_NOTIFY_INTERVAL_MS) {
                        callbacks.onTransferActivity()
                        lastActivityNotify = now
                    }
                }
                out.flush()
            }

            if (closed) {
                throw IOException("Session closed during transfer")
            }

            closeSocketQuietly(dataSocket)
            dataSocket = null
            activeDataSocket = null

            when (val validation = FtpFileValidator.validate(tempFile, sanitizedFileName)) {
                is FtpFileValidator.ValidationResult.Invalid -> {
                    deleteQuietly(tempFile)
                    tempFile = null
                    callbacks.onTransferActivity()
                    emitLog(
                        originalFileName = sanitizedFileName,
                        savedFileName = null,
                        sizeBytes = totalBytes,
                        status = TransferStatus.FAILED,
                        detail = "Invalid file: ${validation.reason}",
                        contentUri = null,
                    )
                    sendReply(426, "Connection closed; transfer aborted")
                }

                is FtpFileValidator.ValidationResult.Valid -> {
                    val commit = try {
                        callbacks.onFileReady(sanitizedFileName, tempFile, totalBytes)
                    } catch (e: Exception) {
                        FtpCommitResult.Failed(e.message ?: "Save failed")
                    }
                    callbacks.onTransferActivity()
                    when (commit) {
                        is FtpCommitResult.Saved -> {
                            emitLog(
                                originalFileName = sanitizedFileName,
                                savedFileName = commit.savedFileName,
                                sizeBytes = totalBytes,
                                status = TransferStatus.SUCCESS,
                                detail = commit.detail,
                                contentUri = commit.uriString,
                            )
                            sendReply(226, "Transfer complete")
                        }

                        is FtpCommitResult.Failed -> {
                            emitLog(
                                originalFileName = sanitizedFileName,
                                savedFileName = null,
                                sizeBytes = totalBytes,
                                status = TransferStatus.FAILED,
                                detail = commit.detail,
                                contentUri = null,
                            )
                            sendReply(451, "Requested action aborted: local error")
                        }
                    }
                }
            }
        } catch (e: IOException) {
            deleteQuietly(tempFile)
            tempFile = null
            callbacks.onTransferActivity()
            emitLog(
                originalFileName = sanitizedFileName,
                savedFileName = null,
                sizeBytes = totalBytes,
                status = TransferStatus.FAILED,
                detail = e.message ?: "Transfer aborted",
                contentUri = null,
            )
            sendReplyQuietly(426, "Connection closed; transfer aborted")
        } finally {
            deleteQuietly(tempFile)
            closeSocketQuietly(dataSocket)
            activeDataSocket = null
            releasePassiveSocket(passiveSocket)
        }
    }

    private fun emitLog(
        originalFileName: String,
        savedFileName: String?,
        sizeBytes: Long,
        status: TransferStatus,
        detail: String?,
        contentUri: String?,
    ) {
        callbacks.onTransferLog(
            FtpTransferLogEntry(
                id = FtpRuntimeState.nextEntryId(),
                timestampMillis = System.currentTimeMillis(),
                originalFileName = originalFileName,
                savedFileName = savedFileName,
                sizeBytes = sizeBytes,
                status = status,
                detail = detail,
                contentUri = contentUri,
            ),
        )
    }

    private fun sendReply(code: Int, message: String) {
        val out = writer ?: return
        synchronized(out) {
            out.write("$code $message\r\n")
            out.flush()
        }
    }

    private fun sendReplyQuietly(code: Int, message: String) {
        try {
            sendReply(code, message)
        } catch (_: IOException) {
        }
    }

    private fun sendMultiLine(code: Int, firstLine: String, items: List<String>, lastLine: String) {
        val out = writer ?: return
        synchronized(out) {
            out.write("$code-$firstLine\r\n")
            for (item in items) {
                out.write(" $item\r\n")
            }
            out.write("$code $lastLine\r\n")
            out.flush()
        }
    }

    private fun normalizeVirtualPath(current: String, target: String): String {
        val raw = target.trim().replace('\\', '/')
        if (raw.isEmpty()) return current
        val combined = if (raw.startsWith("/")) raw else "$current/$raw"
        val segments = mutableListOf<String>()
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments.add(part)
            }
        }
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
    }

    private fun parentVirtualPath(current: String): String {
        if (current == "/") return "/"
        val idx = current.lastIndexOf('/')
        return if (idx <= 0) "/" else current.substring(0, idx)
    }

    private fun releasePassiveSocket(socket: ServerSocket) {
        if (activePassiveSocket === socket) {
            activePassiveSocket = null
        }
        passivePortPool.release(socket)
    }

    private fun closeActiveDataSockets() {
        val data = activeDataSocket
        activeDataSocket = null
        closeSocketQuietly(data)

        val passive = activePassiveSocket
        activePassiveSocket = null
        passivePortPool.release(passive)
    }

    fun close() {
        if (closed) return
        closed = true
        closeActiveDataSockets()
        closeSocketQuietly(controlSocket)
    }

    private fun closeSocketQuietly(socket: Socket?) {
        if (socket == null) return
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    private fun deleteQuietly(file: File?) {
        if (file == null) return
        try {
            if (file.exists()) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TRANSFER_BUFFER_SIZE = 64 * 1024
        private const val ACTIVITY_NOTIFY_INTERVAL_MS = 1_000L
    }
}
