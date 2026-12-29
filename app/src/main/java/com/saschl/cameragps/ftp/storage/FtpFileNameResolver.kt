/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.storage

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class FtpFileCategory {
    IMAGE,
    VIDEO,
    RAW,
    OTHER,
}

object FtpFileNameResolver {

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "hif", "heif", "heic")
    private val VIDEO_EXTENSIONS = setOf("mp4", "mov")
    private val RAW_EXTENSIONS = setOf("arw", "dng", "raw", "cr2", "cr3", "nef")
    private val FORBIDDEN_CHARS = setOf(':', '*', '?', '"', '<', '>', '|')
    private val TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    fun sanitizeFileName(rawName: String): String {
        val noControl = buildString(rawName.length) {
            for (ch in rawName) {
                if (ch.code >= 0x20 && ch.code != 0x7F) {
                    append(ch)
                }
            }
        }
        val normalizedSlashes = noControl.replace('\\', '/')
        val baseName = normalizedSlashes.substringAfterLast('/')
        val withoutTraversal = baseName.replace("..", "")
        val cleaned = buildString(withoutTraversal.length) {
            for (ch in withoutTraversal) {
                if (ch == '/' || ch == '\\') continue
                if (ch in FORBIDDEN_CHARS) {
                    append('_')
                } else {
                    append(ch)
                }
            }
        }.trim().trimStart('.').trim()

        return if (cleaned.isEmpty()) "upload" else cleaned
    }

    fun extensionOf(fileName: String): String {
        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == fileName.length - 1) {
            return ""
        }
        return fileName.substring(dotIndex + 1).lowercase(Locale.US)
    }

    fun classify(fileName: String): FtpFileCategory {
        val ext = extensionOf(fileName)
        return when {
            ext in IMAGE_EXTENSIONS -> FtpFileCategory.IMAGE
            ext in VIDEO_EXTENSIONS -> FtpFileCategory.VIDEO
            ext in RAW_EXTENSIONS -> FtpFileCategory.RAW
            else -> FtpFileCategory.OTHER
        }
    }

    fun isImage(fileName: String): Boolean = classify(fileName) == FtpFileCategory.IMAGE

    fun isRaw(fileName: String): Boolean = classify(fileName) == FtpFileCategory.RAW

    fun isJpeg(fileName: String): Boolean {
        val ext = extensionOf(fileName)
        return ext == "jpg" || ext == "jpeg"
    }

    fun isHeif(fileName: String): Boolean {
        val ext = extensionOf(fileName)
        return ext == "hif" || ext == "heif" || ext == "heic"
    }

    fun mimeTypeFor(fileName: String): String {
        return when (extensionOf(fileName)) {
            "jpg", "jpeg" -> "image/jpeg"
            "hif", "heif" -> "image/heif"
            "heic" -> "image/heic"
            "mp4" -> "video/mp4"
            "mov" -> "video/quicktime"
            "arw" -> "image/x-sony-arw"
            "dng" -> "image/x-adobe-dng"
            "cr2" -> "image/x-canon-cr2"
            "cr3" -> "image/x-canon-cr3"
            "nef" -> "image/x-nikon-nef"
            "raw" -> "application/octet-stream"
            else -> "application/octet-stream"
        }
    }

    fun resolveUniqueName(
        rawName: String,
        existingNames: Set<String>,
        timestampMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val sanitized = sanitizeFileName(rawName)
        val existingLower = existingNames.map { it.lowercase(Locale.US) }.toSet()
        if (sanitized.lowercase(Locale.US) !in existingLower) {
            return sanitized
        }

        val dotIndex = sanitized.lastIndexOf('.')
        val (stem, ext) = if (dotIndex > 0) {
            sanitized.substring(0, dotIndex) to sanitized.substring(dotIndex)
        } else {
            sanitized to ""
        }

        val timestamp = Instant.ofEpochMilli(timestampMillis)
            .atZone(zoneId)
            .format(TIMESTAMP_FORMATTER)

        val timestampCandidate = "${stem}_${timestamp}${ext}"
        if (timestampCandidate.lowercase(Locale.US) !in existingLower) {
            return timestampCandidate
        }

        var seq = 1
        while (true) {
            val suffix = String.format(Locale.US, "%02d", seq)
            val candidate = "${stem}_${timestamp}_${suffix}${ext}"
            if (candidate.lowercase(Locale.US) !in existingLower) {
                return candidate
            }
            seq++
        }
    }
}
