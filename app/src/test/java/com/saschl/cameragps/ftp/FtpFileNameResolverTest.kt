/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp

import com.saschl.cameragps.ftp.storage.FtpFileCategory
import com.saschl.cameragps.ftp.storage.FtpFileNameResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class FtpFileNameResolverTest {

    private val fixedZone = ZoneOffset.UTC
    private val fixedTimestamp = LocalDateTime.of(2026, 12, 28, 13, 45, 59)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()

    @Test
    fun sanitizeRemovesPathTraversalAndControlCharacters() {
        assertEquals("DSC00001.JPG", FtpFileNameResolver.sanitizeFileName("/DCIM/100MSDCF/DSC00001.JPG"))
        assertEquals("evil.jpg", FtpFileNameResolver.sanitizeFileName("..\\..\\evil.jpg"))
        assertEquals("badname.jpg", FtpFileNameResolver.sanitizeFileName("bad\u0000\u001fname.jpg"))
        assertEquals("a_b_c.JPG", FtpFileNameResolver.sanitizeFileName("a:b*c.JPG"))
        assertEquals("upload", FtpFileNameResolver.sanitizeFileName(".."))
        assertEquals("upload", FtpFileNameResolver.sanitizeFileName("   ///   "))
    }

    @Test
    fun classifiesImageRawAndOtherExtensions() {
        assertEquals(FtpFileCategory.IMAGE, FtpFileNameResolver.classify("DSC00001.JPG"))
        assertEquals(FtpFileCategory.IMAGE, FtpFileNameResolver.classify("photo.jpeg"))
        assertEquals(FtpFileCategory.IMAGE, FtpFileNameResolver.classify("photo.HIF"))
        assertEquals(FtpFileCategory.IMAGE, FtpFileNameResolver.classify("photo.heif"))
        assertEquals(FtpFileCategory.IMAGE, FtpFileNameResolver.classify("photo.HEIC"))

        assertEquals(FtpFileCategory.RAW, FtpFileNameResolver.classify("DSC00001.ARW"))
        assertEquals(FtpFileCategory.RAW, FtpFileNameResolver.classify("shot.dng"))
        assertEquals(FtpFileCategory.RAW, FtpFileNameResolver.classify("shot.RAW"))
        assertEquals(FtpFileCategory.RAW, FtpFileNameResolver.classify("shot.cr2"))
        assertEquals(FtpFileCategory.RAW, FtpFileNameResolver.classify("shot.cr3"))
        assertEquals(FtpFileCategory.RAW, FtpFileNameResolver.classify("shot.nef"))

        assertEquals(FtpFileCategory.VIDEO, FtpFileNameResolver.classify("C0001.MP4"))
        assertEquals(FtpFileCategory.VIDEO, FtpFileNameResolver.classify("clip.mp4"))
        assertEquals(FtpFileCategory.VIDEO, FtpFileNameResolver.classify("clip.MOV"))
        assertEquals(FtpFileCategory.VIDEO, FtpFileNameResolver.classify("clip.mov"))
        assertEquals("video/mp4", FtpFileNameResolver.mimeTypeFor("C0001.MP4"))
        assertEquals("video/quicktime", FtpFileNameResolver.mimeTypeFor("clip.mov"))

        assertEquals(FtpFileCategory.OTHER, FtpFileNameResolver.classify("sidecar.xmp"))
        assertTrue(FtpFileNameResolver.isRaw("DSC00001.ARW"))
        assertFalse(FtpFileNameResolver.isRaw("DSC00001.JPG"))
    }

    @Test
    fun resolvesDuplicateDsc00001WithoutOverwriting() {
        val existing = mutableSetOf<String>()

        val first = FtpFileNameResolver.resolveUniqueName("DSC00001.JPG", existing, fixedTimestamp, fixedZone)
        assertEquals("DSC00001.JPG", first)
        existing.add(first)

        // Second shot from another camera (e.g., A7R6 / A7C II) with lowercase/uppercase collision
        val second = FtpFileNameResolver.resolveUniqueName("dsc00001.jpg", existing, fixedTimestamp, fixedZone)
        assertEquals("dsc00001_20261228_134559.jpg", second)
        existing.add(second)

        val third = FtpFileNameResolver.resolveUniqueName("DSC00001.JPG", existing, fixedTimestamp, fixedZone)
        assertEquals("DSC00001_20261228_134559_01.JPG", third)
        existing.add(third)

        val fourth = FtpFileNameResolver.resolveUniqueName("DSC00001.JPG", existing, fixedTimestamp, fixedZone)
        assertEquals("DSC00001_20261228_134559_02.JPG", fourth)
    }
}
