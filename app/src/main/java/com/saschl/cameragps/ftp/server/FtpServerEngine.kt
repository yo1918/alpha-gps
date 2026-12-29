/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.server

import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class FtpServerEngine(
    @Volatile private var config: FtpServerConfig,
    private val callbacks: FtpServerCallbacks,
) {
    private val running = AtomicBoolean(false)
    private val sessionCounter = AtomicInteger(1)
    private val sessionsLock = Any()
    private val activeSessions = mutableSetOf<FtpSessionHandler>()
    private val sessionThreads = mutableSetOf<Thread>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var passivePortPool: FtpPassivePortPool? = null

    @Volatile
    private var acceptThread: Thread? = null

    val isRunning: Boolean
        get() = running.get()

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    val boundAddress: InetAddress
        get() = serverSocket?.inetAddress ?: config.bindAddress

    fun updateSaveRawEnabled(enabled: Boolean) {
        config = config.copy(saveRawEnabled = enabled)
    }

    @Throws(FtpStartException::class)
    fun start() {
        if (!running.compareAndSet(false, true)) {
            return
        }

        val currentConfig = config
        if (!currentConfig.incomingDir.exists() && !currentConfig.incomingDir.mkdirs()) {
            running.set(false)
            throw FtpStartException.IoError("Failed to create incoming dir: ${currentConfig.incomingDir.absolutePath}")
        }

        val pool = try {
            FtpPassivePortPool(currentConfig.passivePortStart, currentConfig.passivePortEnd)
        } catch (e: IllegalArgumentException) {
            running.set(false)
            throw FtpStartException.IoError(e.message ?: "Invalid passive port range", e)
        }

        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(currentConfig.bindAddress, currentConfig.port), 16)
            }
        } catch (e: BindException) {
            pool.closeAll()
            running.set(false)
            throw FtpStartException.PortInUse(currentConfig.port, e)
        } catch (e: SocketException) {
            pool.closeAll()
            running.set(false)
            val msg = e.message.orEmpty()
            if (msg.contains("EADDRINUSE", ignoreCase = true) ||
                msg.contains("Address already in use", ignoreCase = true)
            ) {
                throw FtpStartException.PortInUse(currentConfig.port, e)
            }
            throw FtpStartException.InvalidBindAddress(currentConfig.bindAddress.hostAddress, e)
        } catch (e: IOException) {
            pool.closeAll()
            running.set(false)
            throw FtpStartException.IoError(e.message ?: "Failed to bind server socket", e)
        }

        passivePortPool = pool
        serverSocket = socket

        val thread = Thread({ acceptLoop(socket, pool) }, "AlphaGPS-FTP-Accept").apply {
            isDaemon = true
        }
        acceptThread = thread
        thread.start()
    }

    private fun acceptLoop(socket: ServerSocket, pool: FtpPassivePortPool) {
        while (running.get() && !socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                if (!running.get() || socket.isClosed) break
                continue
            }

            lateinit var handler: FtpSessionHandler
            lateinit var thread: Thread
            handler = FtpSessionHandler(
                controlSocket = client,
                configProvider = { config },
                passivePortPool = pool,
                callbacks = callbacks,
                onFinished = { finished ->
                    synchronized(sessionsLock) {
                        activeSessions.remove(finished)
                        sessionThreads.remove(thread)
                    }
                },
            )
            thread = Thread(handler, "AlphaGPS-FTP-Session-${sessionCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
            synchronized(sessionsLock) {
                if (!running.get()) {
                    handler.close()
                    return
                }
                activeSessions.add(handler)
                sessionThreads.add(thread)
            }
            thread.start()
        }
    }

    fun stop() {
        val wasRunning = running.getAndSet(false)
        val socket = serverSocket
        serverSocket = null
        try {
            socket?.close()
        } catch (_: IOException) {
        }

        val pool = passivePortPool
        passivePortPool = null
        pool?.closeAll()

        val sessionsToClose: List<FtpSessionHandler>
        val threadsToJoin: List<Thread>
        synchronized(sessionsLock) {
            sessionsToClose = activeSessions.toList()
            threadsToJoin = sessionThreads.toList()
            activeSessions.clear()
            sessionThreads.clear()
        }
        for (session in sessionsToClose) {
            session.close()
        }

        val acceptor = acceptThread
        acceptThread = null
        if (wasRunning && acceptor != null && acceptor !== Thread.currentThread()) {
            try {
                acceptor.join(ACCEPT_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        val deadline = System.currentTimeMillis() + SESSIONS_JOIN_TIMEOUT_MS
        for (t in threadsToJoin) {
            if (t === Thread.currentThread()) continue
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            try {
                t.join(remaining)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
    }

    companion object {
        private const val ACCEPT_JOIN_TIMEOUT_MS = 1_500L
        private const val SESSIONS_JOIN_TIMEOUT_MS = 1_000L
    }
}
