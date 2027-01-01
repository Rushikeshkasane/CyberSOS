package com.example.cybersos.evidencevault.utils

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.cybersos.evidencevault.model.EvidenceFileType
import com.example.cybersos.evidencevault.model.SelectedFileInfo
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

object EvidenceHashUtils {

    private const val BUFFER_SIZE = 8192
    private const val VAULT_ORIGINALS_DIR = "evidence_vault/originals"

    fun hashesMatch(recordedHash: String, calculatedHash: String?): Boolean {
        return calculatedHash?.equals(recordedHash, ignoreCase = true) == true
    }

    fun computeSha256(inputStream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var bytesRead = inputStream.read(buffer)
        while (bytesRead != -1) {
            digest.update(buffer, 0, bytesRead)
            bytesRead = inputStream.read(buffer)
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    fun computeSha256(file: File): String? {
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        return try {
            FileInputStream(file).use { stream -> computeSha256(stream) }
        } catch (_: Exception) {
            null
        }
    }

    fun computeSha256(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                computeSha256(stream)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun computeStringSha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { byte -> "%02x".format(byte) }
    }

    /**
     * Copies exact raw bytes from the user-selected SAF URI into app-private internal storage.
     * Does not modify, compress, resize, or alter the source file in any way.
     */
    fun copyOriginalBytesSafely(
        context: Context,
        sourceUri: Uri,
        evidenceId: String,
        extension: String
    ): Pair<File, String>? {
        val originalsDir = File(context.filesDir, VAULT_ORIGINALS_DIR)
        if (!originalsDir.exists() && !originalsDir.mkdirs()) {
            return null
        }

        val sanitizedExt = extension
            .lowercase(Locale.US)
            .filter { it.isLetterOrDigit() }
            .take(10)
        val fileName = if (sanitizedExt.isNotEmpty()) {
            "$evidenceId.$sanitizedExt"
        } else {
            "$evidenceId.bin"
        }
        val destinationFile = File(originalsDir, fileName)
        val tempFile = File(originalsDir, "$fileName.tmp")

        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = context.contentResolver.openInputStream(sourceUri) ?: return null
            input.use { inputStream ->
                FileOutputStream(tempFile).use { outputStream ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var bytesRead = inputStream.read(buffer)
                    while (bytesRead != -1) {
                        digest.update(buffer, 0, bytesRead)
                        outputStream.write(buffer, 0, bytesRead)
                        bytesRead = inputStream.read(buffer)
                    }
                    outputStream.fd.sync()
                }
            }
            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            val hash = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
            Pair(destinationFile, hash)
        } catch (_: Exception) {
            tempFile.delete()
            null
        }
    }

    fun inspectSelectedUri(context: Context, uri: Uri): SelectedFileInfo {
        val resolver = context.contentResolver
        val mimeType = resolver.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
        var displayName = ""
        var sizeBytes = -1L

        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex).orEmpty()
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to URI segment if provider does not expose columns
        }

        if (displayName.isBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "selected_file" }
                ?: "selected_file"
        }

        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        val resolvedSize = if (sizeBytes >= 0L) {
            sizeBytes
        } else {
            try {
                resolver.openInputStream(uri)?.use { stream ->
                    var total = 0L
                    val buffer = ByteArray(BUFFER_SIZE)
                    var read = stream.read(buffer)
                    while (read != -1) {
                        total += read
                        read = stream.read(buffer)
                    }
                    total
                } ?: 0L
            } catch (_: Exception) {
                0L
            }
        }

        return SelectedFileInfo(
            uriString = uri.toString(),
            displayName = displayName,
            mimeType = mimeType,
            fileType = EvidenceFileType.fromMimeOrExtension(mimeType, displayName),
            sizeBytes = resolvedSize,
            extension = extension
        )
    }

    fun generateEvidenceId(nowMillis: Long = System.currentTimeMillis()): String {
        val datePart = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMillis))
        val suffix = UUID.randomUUID().toString().replace("-", "").uppercase(Locale.US)
        return "EVD-$datePart-$suffix"
    }

    fun generateIncidentId(nowMillis: Long = System.currentTimeMillis()): String {
        val datePart = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMillis))
        val suffix = UUID.randomUUID().toString().replace("-", "").take(4).uppercase(Locale.US)
        return "INC-$datePart-$suffix"
    }

    fun generateEventId(): String {
        return "EVT-${UUID.randomUUID().toString().replace("-", "").take(10).uppercase(Locale.US)}"
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 0L) return "Unknown size"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun formatTimestamp(millis: Long): String {
        return SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(millis))
    }

    fun formatDateOnly(millis: Long): String {
        return SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(millis))
    }

    fun startOfDayMillis(millis: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun endOfDayMillis(millis: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        return cal.timeInMillis
    }
}
