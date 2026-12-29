/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.storage

import com.saschl.cameragps.ftp.state.FtpFolderOrganizationMode
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object FtpMediaOrganizer {

    const val BASE_MEDIA_ROOT = "DCIM/AlphaGPS"
    const val BASE_RAW_ROOT = "Download/AlphaGPS_RAW"
    const val UNKNOWN_MODEL_FOLDER = "Unknown"

    private const val MAX_SEGMENT_LENGTH = 64
    private const val MIN_VALID_YEAR = 1970
    private const val MAX_VALID_YEAR = 2100
    private const val SONY_PREFIX = "SONY "

    private val SONY_MODEL_ALIASES: Map<String, String> = mapOf(
        "ILCE-7RM6" to "A7R6",
        "ILCE-7CM2" to "A7C2",
        "ILCE-7M4" to "A7M4",
        "ILCE-7M5" to "A7M5",
        "ILCE-6000" to "A6000",
    )

    private val FORBIDDEN_FOLDER_CHARS: Set<Char> = setOf(
        '/', '\\', ':', '*', '?', '"', '<', '>', '|',
    )

    private val EXIF_DATE_REGEX = Regex("^(\\d{4})[:\\-/](\\d{2})[:\\-/](\\d{2})")
    private val CONSECUTIVE_UNDERSCORES_REGEX = Regex("_+")

    fun sanitizeFolderSegment(raw: String?): String? {
        val trimmed = raw?.trim { it.isWhitespace() || it == '\u0000' } ?: return null
        if (trimmed.isEmpty() || trimmed.equals("N/A", ignoreCase = true)) {
            return null
        }

        val replaced = buildString(trimmed.length) {
            for (ch in trimmed) {
                if (ch in FORBIDDEN_FOLDER_CHARS || ch.code in 0x00..0x1F || ch.isWhitespace()) {
                    append('_')
                } else {
                    append(ch)
                }
            }
        }

        val collapsed = CONSECUTIVE_UNDERSCORES_REGEX.replace(replaced, "_")
        val stripped = collapsed.trim('.', '_', '-')
        if (stripped.isEmpty() || stripped == "." || stripped == "..") {
            return null
        }

        val limited = stripped.take(MAX_SEGMENT_LENGTH).trim('.', '_', '-')
        return if (limited.isEmpty() || limited == "." || limited == "..") {
            null
        } else {
            limited
        }
    }

    internal fun mapAndSanitizeModel(raw: String?): String? {
        val trimmed = raw?.trim { it.isWhitespace() || it == '\u0000' } ?: return null
        if (trimmed.isEmpty() || trimmed.equals("N/A", ignoreCase = true)) {
            return null
        }

        val withoutSonyPrefix = if (trimmed.startsWith(SONY_PREFIX, ignoreCase = true)) {
            trimmed.substring(SONY_PREFIX.length).trim { it.isWhitespace() || it == '\u0000' }
        } else {
            trimmed
        }
        if (withoutSonyPrefix.isEmpty() || withoutSonyPrefix.equals("N/A", ignoreCase = true)) {
            return null
        }

        val alias = SONY_MODEL_ALIASES[withoutSonyPrefix.uppercase(Locale.US)]
        if (alias != null) {
            return alias
        }

        return sanitizeFolderSegment(withoutSonyPrefix)
    }

    fun resolveCameraModelFolder(
        category: FtpFileCategory,
        exifModel: String?,
        bleCameraName: String?,
    ): String {
        return when (category) {
            FtpFileCategory.IMAGE,
            FtpFileCategory.RAW,
            -> mapAndSanitizeModel(exifModel)
                ?: mapAndSanitizeModel(bleCameraName)
                ?: UNKNOWN_MODEL_FOLDER

            FtpFileCategory.VIDEO,
            FtpFileCategory.OTHER,
            -> mapAndSanitizeModel(bleCameraName) ?: UNKNOWN_MODEL_FOLDER
        }
    }

    fun parseExifDate(rawValue: String?): LocalDate? {
        val trimmed = rawValue?.trim { it.isWhitespace() || it == '\u0000' } ?: return null
        if (trimmed.isEmpty()) {
            return null
        }
        val match = EXIF_DATE_REGEX.find(trimmed) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (year !in MIN_VALID_YEAR..MAX_VALID_YEAR) {
            return null
        }
        return try {
            LocalDate.of(year, month, day)
        } catch (_: DateTimeException) {
            null
        }
    }

    fun resolveDateFolder(
        dateTimeOriginal: String?,
        dateTimeDigitized: String?,
        dateTime: String?,
        fallbackDate: LocalDate,
    ): String {
        val date = parseExifDate(dateTimeOriginal)
            ?: parseExifDate(dateTimeDigitized)
            ?: parseExifDate(dateTime)
            ?: fallbackDate
        return date.format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    fun resolveRelativePath(
        category: FtpFileCategory,
        mode: FtpFolderOrganizationMode,
        modelFolder: String,
        dateFolder: String,
    ): String {
        val baseRoot = when (category) {
            FtpFileCategory.IMAGE,
            FtpFileCategory.VIDEO,
            -> BASE_MEDIA_ROOT

            FtpFileCategory.RAW,
            FtpFileCategory.OTHER,
            -> BASE_RAW_ROOT
        }
        return when (mode) {
            FtpFolderOrganizationMode.SINGLE -> baseRoot
            FtpFolderOrganizationMode.MODEL_SLASH_DATE -> "$baseRoot/$modelFolder/$dateFolder"
            FtpFolderOrganizationMode.MODEL_DATE -> "$baseRoot/${modelFolder}_${dateFolder}"
            FtpFolderOrganizationMode.DATE_MODEL -> "$baseRoot/${dateFolder}_${modelFolder}"
        }
    }
}
