/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp

import com.saschl.cameragps.ftp.state.FtpFolderOrganizationMode
import com.saschl.cameragps.ftp.state.FtpSettings
import com.saschl.cameragps.ftp.storage.FtpFileCategory
import com.saschl.cameragps.ftp.storage.FtpMediaOrganizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class FtpMediaOrganizerTest {

    private val fallbackDate = LocalDate.of(2026, 12, 29)

    @Test
    fun mapsRepresentativeSonyCodesToAliases() {
        assertEquals("A7R6", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "ILCE-7RM6", null))
        assertEquals("A7C2", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "ILCE-7CM2", null))
        assertEquals("A7M4", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "ILCE-7M4", null))
        assertEquals("A7M5", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "ILCE-7M5", null))
        assertEquals("A6000", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "ILCE-6000", null))
    }

    @Test
    fun handlesCaseSensitivityNullBytesAndOptionalSonyPrefix() {
        assertEquals("A7R6", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "  sony ilce-7rm6\u0000 ", null))
        assertEquals("A7C2", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.RAW, "SONY ILCE-7CM2", null))
        assertEquals("A7M4", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.VIDEO, null, "  Sony ilce-7m4  "))
        assertEquals("ZV-E1", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "SONY ZV-E1", null))
        assertEquals("FUJIFILM_X-T5", FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "FUJIFILM X-T5", null))
    }

    @Test
    fun sanitizeFolderSegmentBlocksInvalidCharsAndLimitsLength() {
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment(null))
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment(""))
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment("   \u0000  "))
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment("N/A"))
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment(" n/a\u0000 "))
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment("."))
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment(".."))
        assertNull(FtpMediaOrganizer.sanitizeFolderSegment("///:::**"))
        assertEquals("A_B_C", FtpMediaOrganizer.sanitizeFolderSegment("..A/\\:*?\"<>|\u0001\u001F   B   C--"))
        assertEquals("Sony_A7C_II", FtpMediaOrganizer.sanitizeFolderSegment("Sony   A7C  II"))

        val longName = "A".repeat(80)
        assertEquals(64, FtpMediaOrganizer.sanitizeFolderSegment(longName)?.length)
        assertEquals("A".repeat(63), FtpMediaOrganizer.sanitizeFolderSegment("A".repeat(63) + "___B"))
    }

    @Test
    fun resolvesCameraModelPriorityByCategory() {
        assertEquals(
            "A7R6",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "ILCE-7RM6", "ILCE-7CM2"),
        )
        assertEquals(
            "A7C2",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, "N/A", "ILCE-7CM2"),
        )
        assertEquals(
            "Unknown",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.IMAGE, null, "   "),
        )

        assertEquals(
            "A7M5",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.RAW, "ILCE-7M5", "ILCE-6000"),
        )
        assertEquals(
            "A6000",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.RAW, "", "ILCE-6000"),
        )
        assertEquals(
            "Unknown",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.RAW, "N/A", null),
        )

        assertEquals(
            "A7C2",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.VIDEO, "ILCE-7RM6", "ILCE-7CM2"),
        )
        assertEquals(
            "Unknown",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.VIDEO, "ILCE-7RM6", null),
        )
        assertEquals(
            "A7M4",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.OTHER, "ILCE-7RM6", "ILCE-7M4"),
        )
        assertEquals(
            "Unknown",
            FtpMediaOrganizer.resolveCameraModelFolder(FtpFileCategory.OTHER, "ILCE-7RM6", "N/A"),
        )
    }

    @Test
    fun parsesValidExifDatesAndRejectsInvalidOnes() {
        assertEquals(LocalDate.of(2026, 12, 28), FtpMediaOrganizer.parseExifDate("2026:12:28 14:30:59"))
        assertEquals(LocalDate.of(2026, 1, 2), FtpMediaOrganizer.parseExifDate("2026-01-02T03:04:05+09:00"))
        assertEquals(LocalDate.of(2025, 11, 30), FtpMediaOrganizer.parseExifDate("2025/11/30"))
        assertEquals(LocalDate.of(1970, 1, 1), FtpMediaOrganizer.parseExifDate("1970:01:01 00:00:00"))
        assertEquals(LocalDate.of(2100, 12, 31), FtpMediaOrganizer.parseExifDate("2100:12:31"))

        assertNull(FtpMediaOrganizer.parseExifDate(null))
        assertNull(FtpMediaOrganizer.parseExifDate(""))
        assertNull(FtpMediaOrganizer.parseExifDate("0000:00:00 00:00:00"))
        assertNull(FtpMediaOrganizer.parseExifDate("2026:02:30 12:00:00"))
        assertNull(FtpMediaOrganizer.parseExifDate("2026:13:01 00:00:00"))
        assertNull(FtpMediaOrganizer.parseExifDate("1969:12:31 23:59:59"))
        assertNull(FtpMediaOrganizer.parseExifDate("2101:01:01 00:00:00"))
        assertNull(FtpMediaOrganizer.parseExifDate("not-a-date"))
    }

    @Test
    fun resolvesDateFolderPriorityWithFallback() {
        assertEquals(
            "2026-05-01",
            FtpMediaOrganizer.resolveDateFolder(
                dateTimeOriginal = "2026:05:01 09:00:00",
                dateTimeDigitized = "2026:05:02 09:00:00",
                dateTime = "2026:05:03 09:00:00",
                fallbackDate = fallbackDate,
            ),
        )
        assertEquals(
            "2026-05-02",
            FtpMediaOrganizer.resolveDateFolder(
                dateTimeOriginal = "0000:00:00 00:00:00",
                dateTimeDigitized = "2026-05-02 09:00:00",
                dateTime = "2026:05:03 09:00:00",
                fallbackDate = fallbackDate,
            ),
        )
        assertEquals(
            "2026-05-03",
            FtpMediaOrganizer.resolveDateFolder(
                dateTimeOriginal = null,
                dateTimeDigitized = "2026:02:29",
                dateTime = "2026/05/03 10:00:00",
                fallbackDate = fallbackDate,
            ),
        )
        assertEquals(
            "2026-12-29",
            FtpMediaOrganizer.resolveDateFolder(
                dateTimeOriginal = null,
                dateTimeDigitized = "invalid",
                dateTime = "0000:00:00 00:00:00",
                fallbackDate = fallbackDate,
            ),
        )
    }

    @Test
    fun defaultFtpSettingsUsesModelDateFolderMode() {
        assertEquals(FtpFolderOrganizationMode.MODEL_DATE, FtpSettings().folderOrganizationMode)
    }

    @Test
    fun resolvesRelativePathForAllCategoriesAndOrganizationModes() {
        // SINGLE
        assertEquals(
            "DCIM/AlphaGPS",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.IMAGE,
                FtpFolderOrganizationMode.SINGLE,
                "A7R6",
                "2026-12-29",
            ),
        )
        assertEquals(
            "DCIM/AlphaGPS",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.VIDEO,
                FtpFolderOrganizationMode.SINGLE,
                "A7C2",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.RAW,
                FtpFolderOrganizationMode.SINGLE,
                "A7M4",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.OTHER,
                FtpFolderOrganizationMode.SINGLE,
                "Unknown",
                "2026-12-29",
            ),
        )

        // MODEL_SLASH_DATE
        assertEquals(
            "DCIM/AlphaGPS/A7R6/2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.IMAGE,
                FtpFolderOrganizationMode.MODEL_SLASH_DATE,
                "A7R6",
                "2026-12-29",
            ),
        )
        assertEquals(
            "DCIM/AlphaGPS/A7C2/2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.VIDEO,
                FtpFolderOrganizationMode.MODEL_SLASH_DATE,
                "A7C2",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW/A7M4/2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.RAW,
                FtpFolderOrganizationMode.MODEL_SLASH_DATE,
                "A7M4",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW/Unknown/2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.OTHER,
                FtpFolderOrganizationMode.MODEL_SLASH_DATE,
                "Unknown",
                "2026-12-29",
            ),
        )

        // MODEL_DATE
        assertEquals(
            "DCIM/AlphaGPS/A7R6_2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.IMAGE,
                FtpFolderOrganizationMode.MODEL_DATE,
                "A7R6",
                "2026-12-29",
            ),
        )
        assertEquals(
            "DCIM/AlphaGPS/A7C2_2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.VIDEO,
                FtpFolderOrganizationMode.MODEL_DATE,
                "A7C2",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW/A7M4_2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.RAW,
                FtpFolderOrganizationMode.MODEL_DATE,
                "A7M4",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW/Unknown_2026-12-29",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.OTHER,
                FtpFolderOrganizationMode.MODEL_DATE,
                "Unknown",
                "2026-12-29",
            ),
        )

        // DATE_MODEL
        assertEquals(
            "DCIM/AlphaGPS/2026-12-29_A7R6",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.IMAGE,
                FtpFolderOrganizationMode.DATE_MODEL,
                "A7R6",
                "2026-12-29",
            ),
        )
        assertEquals(
            "DCIM/AlphaGPS/2026-12-29_A7C2",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.VIDEO,
                FtpFolderOrganizationMode.DATE_MODEL,
                "A7C2",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW/2026-12-29_A7M4",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.RAW,
                FtpFolderOrganizationMode.DATE_MODEL,
                "A7M4",
                "2026-12-29",
            ),
        )
        assertEquals(
            "Download/AlphaGPS_RAW/2026-12-29_Unknown",
            FtpMediaOrganizer.resolveRelativePath(
                FtpFileCategory.OTHER,
                FtpFolderOrganizationMode.DATE_MODEL,
                "Unknown",
                "2026-12-29",
            ),
        )
    }
}
