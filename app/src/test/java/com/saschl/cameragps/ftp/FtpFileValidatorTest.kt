/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp

import com.saschl.cameragps.ftp.storage.FtpFileValidator
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FtpFileValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun acceptsValidJpegWithSoiAndEoi() {
        val file = tempFolder.newFile("valid.jpg")
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0xFF.toByte(), 0xD9.toByte())
        file.writeBytes(bytes)

        assertTrue(FtpFileValidator.validate(file, "DSC00001.JPG") is FtpFileValidator.ValidationResult.Valid)
    }

    @Test
    fun acceptsValidJpegWithTrailingPaddingAfterEoiWithin16Bytes() {
        val file = tempFolder.newFile("padded.jpg")
        val bytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02,
            0xFF.toByte(), 0xD9.toByte(), 0x00, 0x00, 0x00,
        )
        file.writeBytes(bytes)

        assertTrue(FtpFileValidator.validate(file, "padded.jpeg") is FtpFileValidator.ValidationResult.Valid)
    }

    @Test
    fun rejectsJpegMissingEoi() {
        val file = tempFolder.newFile("truncated.jpg")
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x11, 0x22, 0x33)
        file.writeBytes(bytes)

        assertTrue(FtpFileValidator.validate(file, "truncated.JPG") is FtpFileValidator.ValidationResult.Invalid)
    }

    @Test
    fun rejectsJpegMissingSoi() {
        val file = tempFolder.newFile("nosoi.jpg")
        val bytes = byteArrayOf(0x00, 0x01, 0x02, 0x03, 0xFF.toByte(), 0xD9.toByte())
        file.writeBytes(bytes)

        assertTrue(FtpFileValidator.validate(file, "nosoi.jpg") is FtpFileValidator.ValidationResult.Invalid)
    }

    @Test
    fun rejectsEmptyFile() {
        val file = tempFolder.newFile("empty.jpg")
        assertTrue(FtpFileValidator.validate(file, "empty.jpg") is FtpFileValidator.ValidationResult.Invalid)
    }

    @Test
    fun acceptsValidHeifWithFtypBox() {
        val file = tempFolder.newFile("valid.hif")
        val bytes = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte(),
            0x00, 0x00, 0x00, 0x00,
        )
        file.writeBytes(bytes)

        assertTrue(FtpFileValidator.validate(file, "DSC00001.HIF") is FtpFileValidator.ValidationResult.Valid)
        assertTrue(FtpFileValidator.validate(file, "DSC00001.HEIC") is FtpFileValidator.ValidationResult.Valid)
    }

    @Test
    fun rejectsCorruptedHeif() {
        val shortFile = tempFolder.newFile("short.hif")
        shortFile.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))
        assertTrue(FtpFileValidator.validate(shortFile, "short.hif") is FtpFileValidator.ValidationResult.Invalid)

        val badBrand = tempFolder.newFile("bad.heif")
        badBrand.writeBytes(ByteArray(16) { 0x41 })
        assertTrue(FtpFileValidator.validate(badBrand, "bad.heif") is FtpFileValidator.ValidationResult.Invalid)
    }
}
