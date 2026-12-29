/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import com.saschl.cameragps.ftp.state.FtpFolderOrganizationMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.resume

data class SavedMediaResult(
    val savedFileName: String,
    val uriString: String,
    val sizeBytes: Long,
    val mimeType: String,
    val category: FtpFileCategory,
    val relativePath: String,
)

object FtpMediaStoreSaver {

    const val ALBUM_FOLDER_IMAGE = "AlphaGPS"
    const val ALBUM_FOLDER_RAW = "AlphaGPS_RAW"
    val IMAGE_RELATIVE_PATH = "${Environment.DIRECTORY_DCIM}/$ALBUM_FOLDER_IMAGE"
    val RAW_RELATIVE_PATH = "${Environment.DIRECTORY_DOWNLOADS}/$ALBUM_FOLDER_RAW"

    private const val INCOMING_DIR_NAME = "ftp_incoming"
    private const val MEDIA_SCAN_TIMEOUT_MS = 5_000L
    private const val COPY_BUFFER_SIZE = 64 * 1024

    private val saveMutex = Mutex()

    fun incomingDir(context: Context): File {
        val dir = File(context.cacheDir, INCOMING_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun createIncomingTempFile(context: Context): File {
        val dir = incomingDir(context)
        return File(dir, "${UUID.randomUUID()}.tmp")
    }

    fun cleanupTempFile(file: File?) {
        if (file == null) return
        try {
            if (file.exists() && !file.delete()) {
                Timber.w("Failed to delete temp file: %s", file.absolutePath)
            }
        } catch (e: Exception) {
            Timber.w(e, "Error deleting temp file: %s", file.absolutePath)
        }
    }

    fun clearIncomingDir(context: Context) {
        try {
            val dir = File(context.cacheDir, INCOMING_DIR_NAME)
            if (!dir.exists()) return
            dir.listFiles()?.forEach { child ->
                if (!child.delete()) {
                    Timber.w("Failed to remove stale incoming file: %s", child.name)
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "Error clearing incoming FTP directory")
        }
    }

    suspend fun save(
        context: Context,
        originalFileName: String,
        tempFile: File,
        saveRawEnabled: Boolean,
        folderOrganizationMode: FtpFolderOrganizationMode = FtpFolderOrganizationMode.MODEL_DATE,
        bleCameraNameProvider: (suspend () -> String?)? = null,
    ): SavedMediaResult = saveMutex.withLock {
        withContext(Dispatchers.IO) {
            val sanitizedOriginal = FtpFileNameResolver.sanitizeFileName(originalFileName)
            val category = FtpFileNameResolver.classify(sanitizedOriginal)
            if (category == FtpFileCategory.RAW && !saveRawEnabled) {
                throw IllegalStateException("RAW saving is disabled")
            }
            val mimeType = FtpFileNameResolver.mimeTypeFor(sanitizedOriginal)
            val sizeBytes = tempFile.length()
            val relativePath = resolveTargetRelativePath(
                category = category,
                sanitizedOriginal = sanitizedOriginal,
                tempFile = tempFile,
                folderOrganizationMode = folderOrganizationMode,
                bleCameraNameProvider = bleCameraNameProvider,
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveWithMediaStore(
                    context = context,
                    originalFileName = sanitizedOriginal,
                    tempFile = tempFile,
                    category = category,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    relativePath = relativePath,
                )
            } else {
                saveLegacyPublicDir(
                    context = context,
                    originalFileName = sanitizedOriginal,
                    tempFile = tempFile,
                    category = category,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    relativePath = relativePath,
                )
            }
        }
    }

    private suspend fun resolveTargetRelativePath(
        category: FtpFileCategory,
        sanitizedOriginal: String,
        tempFile: File,
        folderOrganizationMode: FtpFolderOrganizationMode,
        bleCameraNameProvider: (suspend () -> String?)?,
    ): String {
        if (folderOrganizationMode == FtpFolderOrganizationMode.SINGLE) {
            return FtpMediaOrganizer.resolveRelativePath(
                category = category,
                mode = FtpFolderOrganizationMode.SINGLE,
                modelFolder = "",
                dateFolder = "",
            )
        }

        val exif = if (category == FtpFileCategory.IMAGE || category == FtpFileCategory.RAW) {
            runCatching { ExifInterface(tempFile) }
                .onFailure {
                    Timber.d(it, "Unable to read EXIF metadata from %s", sanitizedOriginal)
                }
                .getOrNull()
        } else {
            null
        }

        val exifModel = exif?.getAttribute(ExifInterface.TAG_MODEL)
        val shouldQueryBle = category == FtpFileCategory.VIDEO ||
            category == FtpFileCategory.OTHER ||
            FtpMediaOrganizer.mapAndSanitizeModel(exifModel) == null
        val bleCameraName = if (shouldQueryBle) {
            runCatching { bleCameraNameProvider?.invoke() }
                .onFailure { Timber.d(it, "Unable to resolve connected BLE camera name") }
                .getOrNull()
        } else {
            null
        }

        val modelFolder = FtpMediaOrganizer.resolveCameraModelFolder(
            category = category,
            exifModel = exifModel,
            bleCameraName = bleCameraName,
        )
        val dateFolder = FtpMediaOrganizer.resolveDateFolder(
            dateTimeOriginal = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
            dateTimeDigitized = exif?.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED),
            dateTime = exif?.getAttribute(ExifInterface.TAG_DATETIME),
            fallbackDate = LocalDate.now(),
        )
        return FtpMediaOrganizer.resolveRelativePath(
            category = category,
            mode = folderOrganizationMode,
            modelFolder = modelFolder,
            dateFolder = dateFolder,
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveWithMediaStore(
        context: Context,
        originalFileName: String,
        tempFile: File,
        category: FtpFileCategory,
        mimeType: String,
        sizeBytes: Long,
        relativePath: String,
    ): SavedMediaResult {
        val resolver = context.contentResolver
        val collectionUri = when (category) {
            FtpFileCategory.IMAGE ->
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            FtpFileCategory.VIDEO ->
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            FtpFileCategory.RAW,
            FtpFileCategory.OTHER,
            -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relativePathWithSlash = "$relativePath/"

        val existingNames = queryExistingDisplayNames(resolver, collectionUri, relativePathWithSlash)
        val savedName = FtpFileNameResolver.resolveUniqueName(originalFileName, existingNames)

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, savedName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePathWithSlash)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(collectionUri, values)
            ?: throw IOException("MediaStore insert returned null for $savedName")

        try {
            val outputStream = resolver.openOutputStream(itemUri)
                ?: throw IOException("Failed to open output stream for $itemUri")
            outputStream.use { out ->
                tempFile.inputStream().use { input ->
                    input.copyTo(out, COPY_BUFFER_SIZE)
                }
                out.flush()
            }

            val finishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            val updated = resolver.update(itemUri, finishValues, null, null)
            if (updated <= 0) {
                throw IOException("Failed to clear IS_PENDING for $itemUri")
            }

            return SavedMediaResult(
                savedFileName = savedName,
                uriString = itemUri.toString(),
                sizeBytes = sizeBytes,
                mimeType = mimeType,
                category = category,
                relativePath = relativePath,
            )
        } catch (e: Exception) {
            try {
                resolver.delete(itemUri, null, null)
            } catch (deleteError: Exception) {
                Timber.w(deleteError, "Failed to delete incomplete MediaStore item %s", itemUri)
            }
            throw e
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryExistingDisplayNames(
        resolver: android.content.ContentResolver,
        collectionUri: Uri,
        relativePathWithSlash: String,
    ): Set<String> {
        val relativePathNoSlash = relativePathWithSlash.trimEnd('/')
        val names = mutableSetOf<String>()
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf(relativePathWithSlash, relativePathNoSlash)
        try {
            resolver.query(collectionUri, projection, selection, selectionArgs, null)?.use { cursor ->
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                if (nameCol >= 0) {
                    while (cursor.moveToNext()) {
                        cursor.getString(nameCol)?.let(names::add)
                    }
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to query existing MediaStore display names")
        }
        return names
    }

    @Suppress("DEPRECATION")
    private suspend fun saveLegacyPublicDir(
        context: Context,
        originalFileName: String,
        tempFile: File,
        category: FtpFileCategory,
        mimeType: String,
        sizeBytes: Long,
        relativePath: String,
    ): SavedMediaResult {
        val basePublicDir = when (category) {
            FtpFileCategory.IMAGE,
            FtpFileCategory.VIDEO,
            -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
            FtpFileCategory.RAW,
            FtpFileCategory.OTHER,
            -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        }
        val subPath = relativePath.substringAfter('/', missingDelimiterValue = "")
        val targetDir = if (subPath.isEmpty()) basePublicDir else File(basePublicDir, subPath)

        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IOException("Failed to create directory: ${targetDir.absolutePath}")
        }

        val existingNames = targetDir.list()?.toSet().orEmpty()
        val savedName = FtpFileNameResolver.resolveUniqueName(originalFileName, existingNames)
        val finalFile = File(targetDir, savedName)
        val pendingFile = File(targetDir, ".pending_${UUID.randomUUID()}_$savedName")

        try {
            tempFile.inputStream().use { input ->
                pendingFile.outputStream().use { output ->
                    input.copyTo(output, COPY_BUFFER_SIZE)
                    output.flush()
                }
            }
            if (!pendingFile.renameTo(finalFile)) {
                pendingFile.copyTo(finalFile, overwrite = true)
                pendingFile.delete()
            }
        } catch (e: Exception) {
            cleanupTempFile(pendingFile)
            throw e
        }

        val scannedUri = scanFile(context, finalFile.absolutePath, mimeType)
            ?: Uri.fromFile(finalFile)

        return SavedMediaResult(
            savedFileName = savedName,
            uriString = scannedUri.toString(),
            sizeBytes = sizeBytes,
            mimeType = mimeType,
            category = category,
            relativePath = relativePath,
        )
    }

    private suspend fun scanFile(context: Context, path: String, mimeType: String): Uri? {
        return withTimeoutOrNull(MEDIA_SCAN_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(path),
                    arrayOf(mimeType),
                ) { _, uri ->
                    if (cont.isActive) {
                        cont.resume(uri)
                    }
                }
            }
        }
    }
}
