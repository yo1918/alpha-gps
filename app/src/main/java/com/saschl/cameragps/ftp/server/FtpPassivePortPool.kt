/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.server

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

class FtpPassivePortPool(
    private val startPort: Int,
    private val endPort: Int,
) {
    private val lock = Any()
    private val rangeSize: Int
    private var nextOffset = 0
    private val activeSockets = mutableSetOf<ServerSocket>()
    private var closed = false

    init {
        require(startPort in 1..65535 && endPort in startPort..65535) {
            "Invalid passive port range: $startPort..$endPort"
        }
        rangeSize = (endPort - startPort) + 1
    }

    @Throws(IOException::class)
    fun openDataSocket(bindAddress: InetAddress, timeoutMs: Int = 30_000): ServerSocket {
        val initialOffset: Int
        synchronized(lock) {
            if (closed) {
                throw IOException("Passive port pool is closed")
            }
            initialOffset = nextOffset
        }

        var lastError: IOException? = null
        for (attempt in 0 until rangeSize) {
            val offset = (initialOffset + attempt) % rangeSize
            val port = startPort + offset
            var socket: ServerSocket? = null
            try {
                socket = ServerSocket()
                socket.reuseAddress = true
                socket.soTimeout = timeoutMs
                socket.bind(InetSocketAddress(bindAddress, port), 4)
                synchronized(lock) {
                    if (closed) {
                        closeQuietly(socket)
                        throw IOException("Passive port pool is closed")
                    }
                    activeSockets.add(socket)
                    nextOffset = (offset + 1) % rangeSize
                }
                return socket
            } catch (e: IOException) {
                closeQuietly(socket)
                lastError = e
            }
        }
        throw lastError ?: IOException("No available passive ports in range $startPort..$endPort")
    }

    fun release(socket: ServerSocket?) {
        if (socket == null) return
        synchronized(lock) {
            activeSockets.remove(socket)
        }
        closeQuietly(socket)
    }

    fun closeAll() {
        val toClose: List<ServerSocket>
        synchronized(lock) {
            closed = true
            toClose = activeSockets.toList()
            activeSockets.clear()
        }
        for (socket in toClose) {
            closeQuietly(socket)
        }
    }

    private fun closeQuietly(socket: ServerSocket?) {
        if (socket == null) return
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }
}
