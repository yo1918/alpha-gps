/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp

import com.saschl.cameragps.ftp.server.FtpCommitResult
import com.saschl.cameragps.ftp.server.FtpServerCallbacks
import com.saschl.cameragps.ftp.server.FtpServerConfig
import com.saschl.cameragps.ftp.server.FtpServerEngine
import com.saschl.cameragps.ftp.server.FtpStartException
import com.saschl.cameragps.ftp.state.FtpTransferLogEntry
import com.saschl.cameragps.ftp.state.TransferStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class FtpServerEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")

    private fun makeValidJpeg(tag: Int): ByteArray {
        val payload = ByteArray(1024) { (tag + it).toByte() }
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) +
            payload +
            byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    }

    private fun allocateFreePort(): Int {
        return ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(loopback, 0))
            socket.localPort
        }
    }

    private fun allocateFreePassiveRange(count: Int = 11): IntRange {
        for (start in 50100..52000 step 20) {
            val opened = mutableListOf<ServerSocket>()
            try {
                for (port in start until start + count) {
                    val s = ServerSocket()
                    s.reuseAddress = true
                    s.bind(InetSocketAddress(loopback, port))
                    opened.add(s)
                }
                return start until start + count
            } catch (_: Exception) {
                // try next block
            } finally {
                opened.forEach { s -> try { s.close() } catch (_: Exception) {} }
            }
        }
        throw IllegalStateException("Could not find free passive port range")
    }

    private class TestFtpClient(host: String, port: Int) : AutoCloseable {
        private val socket = Socket()
        private val reader: BufferedReader
        private val writer: BufferedWriter

        init {
            socket.soTimeout = 5_000
            socket.connect(InetSocketAddress(host, port), 5_000)
            reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
        }

        fun readResponse(): String {
            val firstLine = reader.readLine() ?: throw IllegalStateException("Unexpected EOF")
            if (firstLine.length >= 4 && firstLine[3] == '-') {
                val codePrefix = firstLine.substring(0, 3) + " "
                val builder = StringBuilder(firstLine)
                while (true) {
                    val next = reader.readLine() ?: throw IllegalStateException("Unexpected EOF in multiline reply")
                    builder.append('\n').append(next)
                    if (next.startsWith(codePrefix)) {
                        break
                    }
                }
                return builder.toString()
            }
            return firstLine
        }

        fun command(cmd: String): String {
            writer.write("$cmd\r\n")
            writer.flush()
            return readResponse()
        }

        fun parsePasvEndpoint(reply: String): Pair<String, Int> {
            val match = Regex("""\((\d+),(\d+),(\d+),(\d+),(\d+),(\d+)\)""").find(reply)
                ?: throw AssertionError("Invalid PASV reply: $reply")
            val (a, b, c, d, p1, p2) = match.destructured
            return "$a.$b.$c.$d" to (p1.toInt() * 256 + p2.toInt())
        }

        override fun close() {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private class RecordingCallbacks : FtpServerCallbacks {
        val activityCount = AtomicInteger(0)
        val readyCount = AtomicInteger(0)
        val receivedFiles = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        val logs = CopyOnWriteArrayList<FtpTransferLogEntry>()

        override fun onTransferActivity() {
            activityCount.incrementAndGet()
        }

        override fun onFileReady(originalFileName: String, tempFile: File, sizeBytes: Long): FtpCommitResult {
            readyCount.incrementAndGet()
            receivedFiles.add(originalFileName to tempFile.readBytes())
            return FtpCommitResult.Saved(originalFileName, "content://test/$originalFileName", "saved")
        }

        override fun onTransferLog(entry: FtpTransferLogEntry) {
            logs.add(entry)
        }
    }

    @Test
    fun sonyCommandSequenceAndTenConsecutiveJpegsSucceed() {
        val incomingDir = tempFolder.newFolder("incoming_seq")
        val controlPort = allocateFreePort()
        val passiveRange = allocateFreePassiveRange(11)
        val callbacks = RecordingCallbacks()

        val engine = FtpServerEngine(
            config = FtpServerConfig(
                bindAddress = loopback,
                port = controlPort,
                passivePortStart = passiveRange.first,
                passivePortEnd = passiveRange.last,
                username = "sony",
                password = "Secret42",
                allowAnonymous = false,
                saveRawEnabled = false,
                incomingDir = incomingDir,
            ),
            callbacks = callbacks,
        )

        engine.start()
        try {
            TestFtpClient("127.0.0.1", controlPort).use { client ->
                assertTrue(client.readResponse().startsWith("220 "))
                assertTrue(client.command("USER sony").startsWith("331 "))
                assertTrue(client.command("PASS Secret42").startsWith("230 "))
                assertTrue(client.command("SYST").startsWith("215 "))
                val feat = client.command("FEAT")
                assertTrue(feat.startsWith("211-"))
                assertTrue(feat.contains("UTF8"))
                assertTrue(client.command("OPTS UTF8 ON").startsWith("200 "))
                assertTrue(client.command("MKD /DCIM/100MSDCF").startsWith("257 "))
                assertTrue(client.command("CWD /DCIM/100MSDCF").startsWith("250 "))
                assertTrue(client.command("TYPE I").startsWith("200 "))
                assertTrue(client.command("SIZE DSC00001.JPG").startsWith("550 "))

                for (i in 1..10) {
                    val fileName = String.format("DSC%05d.JPG", i)
                    val jpeg = makeValidJpeg(i)
                    val pasvReply = client.command("PASV")
                    assertTrue(pasvReply.startsWith("227 "))
                    val (ip, dataPort) = client.parsePasvEndpoint(pasvReply)
                    assertEquals("127.0.0.1", ip)
                    assertTrue("Passive port $dataPort outside $passiveRange", dataPort in passiveRange)

                    val storReply = client.command("STOR $fileName")
                    assertTrue(storReply.startsWith("150 "))

                    Socket().use { dataSocket ->
                        dataSocket.connect(InetSocketAddress(ip, dataPort), 5_000)
                        dataSocket.getOutputStream().write(jpeg)
                        dataSocket.getOutputStream().flush()
                    }

                    val doneReply = client.readResponse()
                    assertTrue("Expected 226 for $fileName, got $doneReply", doneReply.startsWith("226 "))
                }

                assertTrue(client.command("QUIT").startsWith("221 "))
            }

            assertEquals(10, callbacks.readyCount.get())
            assertEquals(10, callbacks.receivedFiles.size)
            assertTrue(callbacks.activityCount.get() >= 20)
            assertEquals(0, incomingDir.listFiles()?.size ?: 0)
            assertTrue(callbacks.logs.all { it.status == TransferStatus.SUCCESS })
        } finally {
            engine.stop()
        }
    }

    @Test
    fun rejectsAnonymousAndWrongPassword() {
        val incomingDir = tempFolder.newFolder("incoming_auth")
        val controlPort = allocateFreePort()
        val passiveRange = allocateFreePassiveRange(11)
        val callbacks = RecordingCallbacks()

        val engine = FtpServerEngine(
            config = FtpServerConfig(
                bindAddress = loopback,
                port = controlPort,
                passivePortStart = passiveRange.first,
                passivePortEnd = passiveRange.last,
                username = "sony",
                password = "CorrectPass9",
                allowAnonymous = false,
                saveRawEnabled = false,
                incomingDir = incomingDir,
            ),
            callbacks = callbacks,
        )

        engine.start()
        try {
            TestFtpClient("127.0.0.1", controlPort).use { client ->
                assertTrue(client.readResponse().startsWith("220 "))
                assertTrue(client.command("USER anonymous").startsWith("331 "))
                assertTrue(client.command("PASS camera@sony").startsWith("530 "))

                assertTrue(client.command("USER sony").startsWith("331 "))
                assertTrue(client.command("PASS WrongPass").startsWith("530 "))
                assertTrue(client.command("QUIT").startsWith("221 "))
            }
        } finally {
            engine.stop()
        }
    }

    @Test
    fun discardsTruncatedJpegAndLeavesNoTempFiles() {
        val incomingDir = tempFolder.newFolder("incoming_corrupt")
        val controlPort = allocateFreePort()
        val passiveRange = allocateFreePassiveRange(11)
        val callbacks = RecordingCallbacks()

        val engine = FtpServerEngine(
            config = FtpServerConfig(
                bindAddress = loopback,
                port = controlPort,
                passivePortStart = passiveRange.first,
                passivePortEnd = passiveRange.last,
                username = "sony",
                password = "pw",
                allowAnonymous = false,
                saveRawEnabled = false,
                incomingDir = incomingDir,
            ),
            callbacks = callbacks,
        )

        engine.start()
        try {
            TestFtpClient("127.0.0.1", controlPort).use { client ->
                client.readResponse()
                client.command("USER sony")
                client.command("PASS pw")
                client.command("TYPE I")

                val pasv = client.command("PASV")
                val (ip, dataPort) = client.parsePasvEndpoint(pasv)
                assertTrue(client.command("STOR BROKEN.JPG").startsWith("150 "))

                // Truncated JPEG missing EOI (FF D9)
                Socket().use { dataSocket ->
                    dataSocket.connect(InetSocketAddress(ip, dataPort), 5_000)
                    dataSocket.getOutputStream().write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x01, 0x02))
                    dataSocket.getOutputStream().flush()
                }

                val reply = client.readResponse()
                assertTrue("Expected 426 for broken JPEG, got $reply", reply.startsWith("426 "))
                client.command("QUIT")
            }

            assertEquals(0, callbacks.readyCount.get())
            assertEquals(0, incomingDir.listFiles()?.size ?: 0)
            assertEquals(TransferStatus.FAILED, callbacks.logs.firstOrNull()?.status)
        } finally {
            engine.stop()
        }
    }

    @Test
    fun midTransferAbruptResetDiscardsPartialTempFile() {
        val incomingDir = tempFolder.newFolder("incoming_reset")
        val controlPort = allocateFreePort()
        val passiveRange = allocateFreePassiveRange(11)
        val callbacks = RecordingCallbacks()

        val engine = FtpServerEngine(
            config = FtpServerConfig(
                bindAddress = loopback,
                port = controlPort,
                passivePortStart = passiveRange.first,
                passivePortEnd = passiveRange.last,
                username = "sony",
                password = "pw",
                allowAnonymous = false,
                saveRawEnabled = false,
                incomingDir = incomingDir,
            ),
            callbacks = callbacks,
        )

        engine.start()
        try {
            TestFtpClient("127.0.0.1", controlPort).use { client ->
                client.readResponse()
                client.command("USER sony")
                client.command("PASS pw")
                client.command("TYPE I")

                val (ip, dataPort) = client.parsePasvEndpoint(client.command("PASV"))
                assertTrue(client.command("STOR INTERRUPTED.JPG").startsWith("150 "))

                // Send only header bytes and force TCP RST via SO_LINGER(true, 0).
                Socket().use { dataSocket ->
                    dataSocket.setSoLinger(true, 0)
                    dataSocket.connect(InetSocketAddress(ip, dataPort), 5_000)
                    dataSocket.getOutputStream().write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x10, 0x20))
                    dataSocket.getOutputStream().flush()
                }

                val reply = client.readResponse()
                assertTrue("Expected 426 for aborted transfer, got $reply", reply.startsWith("426 "))
                client.command("QUIT")
            }

            assertEquals(0, callbacks.readyCount.get())
            assertEquals(0, incomingDir.listFiles()?.size ?: 0)
            assertEquals(TransferStatus.FAILED, callbacks.logs.firstOrNull()?.status)
        } finally {
            engine.stop()
        }
    }

    @Test
    fun ignoresRawWhenDisabledAndSavesWhenEnabled() {
        val incomingDir = tempFolder.newFolder("incoming_raw")
        val controlPort = allocateFreePort()
        val passiveRange = allocateFreePassiveRange(11)
        val callbacks = RecordingCallbacks()
        val rawPayload = ByteArray(512) { 0x42 }

        val engine = FtpServerEngine(
            config = FtpServerConfig(
                bindAddress = loopback,
                port = controlPort,
                passivePortStart = passiveRange.first,
                passivePortEnd = passiveRange.last,
                username = "sony",
                password = "pw",
                allowAnonymous = false,
                saveRawEnabled = false,
                incomingDir = incomingDir,
            ),
            callbacks = callbacks,
        )

        engine.start()
        try {
            TestFtpClient("127.0.0.1", controlPort).use { client ->
                client.readResponse()
                client.command("USER sony")
                client.command("PASS pw")
                client.command("TYPE I")

                val (ip1, port1) = client.parsePasvEndpoint(client.command("PASV"))
                assertTrue(client.command("STOR DSC00001.ARW").startsWith("150 "))
                Socket().use { dataSocket ->
                    dataSocket.connect(InetSocketAddress(ip1, port1), 5_000)
                    dataSocket.getOutputStream().write(rawPayload)
                    dataSocket.getOutputStream().flush()
                }
                assertTrue(client.readResponse().startsWith("226 "))
                assertEquals(0, callbacks.readyCount.get())
                assertEquals(TransferStatus.IGNORED_RAW, callbacks.logs.last().status)

                engine.updateSaveRawEnabled(true)

                val (ip2, port2) = client.parsePasvEndpoint(client.command("PASV"))
                assertTrue(client.command("STOR DSC00002.ARW").startsWith("150 "))
                Socket().use { dataSocket ->
                    dataSocket.connect(InetSocketAddress(ip2, port2), 5_000)
                    dataSocket.getOutputStream().write(rawPayload)
                    dataSocket.getOutputStream().flush()
                }
                assertTrue(client.readResponse().startsWith("226 "))
                assertEquals(1, callbacks.readyCount.get())
                assertEquals(TransferStatus.SUCCESS, callbacks.logs.last().status)
                client.command("QUIT")
            }

            assertEquals(0, incomingDir.listFiles()?.size ?: 0)
        } finally {
            engine.stop()
        }
    }

    @Test
    fun throwsPortInUseAndRebindsImmediatelyAfterStop() {
        val incomingDir = tempFolder.newFolder("incoming_port")
        val controlPort = allocateFreePort()
        val passiveRange = allocateFreePassiveRange(11)
        val callbacks = RecordingCallbacks()

        val config = FtpServerConfig(
            bindAddress = loopback,
            port = controlPort,
            passivePortStart = passiveRange.first,
            passivePortEnd = passiveRange.last,
            username = "sony",
            password = "pw",
            allowAnonymous = false,
            saveRawEnabled = false,
            incomingDir = incomingDir,
        )

        val first = FtpServerEngine(config, callbacks)
        val second = FtpServerEngine(config, callbacks)
        first.start()
        try {
            try {
                second.start()
                fail("Expected FtpStartException.PortInUse")
            } catch (expected: FtpStartException.PortInUse) {
                assertEquals(controlPort, expected.port)
            }
        } finally {
            first.stop()
        }

        // Must rebind immediately after stop().
        val restarted = FtpServerEngine(config, callbacks)
        restarted.start()
        try {
            assertTrue(restarted.isRunning)
            assertEquals(controlPort, restarted.boundPort)
        } finally {
            restarted.stop()
        }
    }
}
