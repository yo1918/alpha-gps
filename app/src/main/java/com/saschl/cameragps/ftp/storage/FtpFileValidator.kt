/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.storage

import java.io.File
import java.io.RandomAccessFile

object FtpFileValidator {

    private const val JPEG_SOI_0 = 0xFF.toByte()
    private const val JPEG_SOI_1 = 0xD8.toByte()
    private const val JPEG_EOI_0 = 0xFF.toByte()
    private const val JPEG_EOI_1 = 0xD9.toByte()
    private const val JPEG_EOI_TAIL_BYTES = 16
    private const val HEIF_MIN_BYTES = 12L
    private val FTYP_BYTES = byteArrayOf('f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())

    sealed class ValidationResult {
        data object Valid : ValidationResult()
        data class Invalid(val reason: String) : ValidationResult()
    }

    fun validate(file: File, fileName: String): ValidationResult {
        if (!file.exists() || !file.isFile) {
            return ValidationResult.Invalid("file_missing")
        }
        val length = file.length()
        if (length == 0L) {
            return ValidationResult.Invalid("empty_file")
        }

        return when {
            FtpFileNameResolver.isJpeg(fileName) -> validateJpeg(file, length)
            FtpFileNameResolver.isHeif(fileName) -> validateHeif(file, length)
            else -> ValidationResult.Valid
        }
    }

    private fun validateJpeg(file: File, length: Long): ValidationResult {
        if (length < 4L) {
            return ValidationResult.Invalid("jpeg_too_short")
        }
        return RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(2)
            raf.seek(0)
            if (raf.read(header) != 2 || header[0] != JPEG_SOI_0 || header[1] != JPEG_SOI_1) {
                return@use ValidationResult.Invalid("jpeg_missing_soi")
            }

            val tailSize = minOf(length, JPEG_EOI_TAIL_BYTES.toLong()).toInt()
            val tail = ByteArray(tailSize)
            raf.seek(length - tailSize)
            val read = raf.read(tail)
            if (read < 2 || !containsEoi(tail, read)) {
                return@use ValidationResult.Invalid("jpeg_missing_eoi")
            }
            ValidationResult.Valid
        }
    }

    private fun validateHeif(file: File, length: Long): ValidationResult {
        if (length < HEIF_MIN_BYTES) {
            return ValidationResult.Invalid("heif_too_short")
        }
        return RandomAccessFile(file, "r").use { raf ->
            val brandHeader = ByteArray(4)
            raf.seek(4L)
            val read = raf.read(brandHeader)
            if (read != 4 || !brandHeader.contentEquals(FTYP_BYTES)) {
                return@use ValidationResult.Invalid("heif_missing_ftyp")
            }
            ValidationResult.Valid
        }
    }

    private fun containsEoi(bytes: ByteArray, length: Int): Boolean {
        for (i in 0 until length - 1) {
            if (bytes[i] == JPEG_EOI_0 && bytes[i + 1] == JPEG_EOI_1) {
                return true
            }
        }
        return false
    }
}
