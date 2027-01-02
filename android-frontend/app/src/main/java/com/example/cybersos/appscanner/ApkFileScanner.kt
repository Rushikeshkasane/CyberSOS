package com.example.cybersos.appscanner

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Local-only static APK metadata scanner using Android Storage Access Framework (`content://`).
 *
 * Security guarantees:
 * - Never installs, executes, or loads code from the selected APK.
 * - Never requests `REQUEST_INSTALL_PACKAGES` or `MANAGE_EXTERNAL_STORAGE`.
 * - Copies to a private temporary file in `cacheDir` only during parsing and ALWAYS deletes it
 *   in `finally`.
 * - Enforces a maximum file size limit ([MAX_APK_SIZE_BYTES]) to prevent storage exhaustion.
 * - Reports manifest-declared permissions only (`grantedPermissions = null` because an imported
 *   APK is not installed and has no runtime grants).
 */
class ApkFileScanner(
    private val context: Context,
    private val riskAnalyzer: AppRiskAnalyzer = AppRiskAnalyzer()
) {
    private val packageManager: PackageManager = context.packageManager

    fun scanApkUri(uri: Uri): AppScanResult {
        val displayName = queryDisplayName(uri) ?: "Selected APK"
        val sizeBytes = queryFileSize(uri)
        if (sizeBytes != null && sizeBytes > MAX_APK_SIZE_BYTES) {
            return riskAnalyzer.analyze(
                AppMetadata(
                    appName = displayName,
                    packageName = "",
                    versionName = null,
                    versionCode = null,
                    scanType = AppScanType.IMPORTED_APK,
                    hasReliablePermissionMetadata = false,
                    hasReliableServiceMetadata = false,
                    metadataNotes = listOf("The selected APK exceeds the ${MAX_APK_SIZE_MB} MB safety limit for local static inspection.")
                )
            )
        }

        val tempFile = File.createTempFile("cybersos_scan_", ".apk", context.cacheDir)
        try {
            val copiedBytes = copyUriToTempFile(uri, tempFile)
            if (copiedBytes <= 0L) {
                return incompleteApkResult(displayName, "The selected file is empty or could not be read.")
            }
            if (copiedBytes > MAX_APK_SIZE_BYTES) {
                return incompleteApkResult(
                    displayName,
                    "The selected APK exceeds the ${MAX_APK_SIZE_MB} MB safety limit."
                )
            }

            val flags = PackageManager.GET_PERMISSIONS.toLong() or
                PackageManager.GET_SERVICES.toLong()
            val archiveInfo = getPackageArchiveInfo(tempFile.absolutePath, flags)
                ?: return incompleteApkResult(
                    displayName,
                    "The selected file is not a valid or supported Android APK archive."
                )

            val metadata = extractArchiveMetadata(archiveInfo, tempFile.absolutePath, displayName)
            return riskAnalyzer.analyze(metadata)
        } catch (_: SecurityException) {
            return incompleteApkResult(displayName, "Permission to read the selected document was denied.")
        } catch (error: IOException) {
            return incompleteApkResult(displayName, "Could not read the selected file: ${error.message ?: "I/O error"}.")
        } catch (error: Exception) {
            return incompleteApkResult(displayName, "APK parsing failed: ${error.message ?: "unsupported format"}.")
        } finally {
            try {
                if (tempFile.exists()) tempFile.delete()
            } catch (_: Exception) {
                // Best-effort cleanup of temp cache file
            }
        }
    }

    private fun extractArchiveMetadata(
        pkgInfo: PackageInfo,
        archivePath: String,
        fallbackName: String
    ): AppMetadata {
        val packageName = pkgInfo.packageName.orEmpty()
        val appInfo = pkgInfo.applicationInfo
        val appName = try {
            if (appInfo != null) {
                appInfo.sourceDir = archivePath
                appInfo.publicSourceDir = archivePath
                packageManager.getApplicationLabel(appInfo).toString()
            } else {
                fallbackName
            }
        } catch (_: Exception) {
            fallbackName
        }.ifBlank { fallbackName }

        val declared = pkgInfo.requestedPermissions
            ?.filterNotNull()
            ?.toSet()
            ?: emptySet()

        val accessibilityServices = mutableListOf<String>()
        val notificationServices = mutableListOf<String>()
        val services = pkgInfo.services
        if (services != null) {
            for (service in services) {
                val perm = service.permission ?: continue
                val name = service.name ?: continue
                when (perm) {
                    InstalledAppScanner.BIND_ACCESSIBILITY_SERVICE -> accessibilityServices.add(name)
                    InstalledAppScanner.BIND_NOTIFICATION_LISTENER_SERVICE -> notificationServices.add(name)
                }
            }
        }

        val isDebuggable = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        return AppMetadata(
            appName = appName,
            packageName = packageName,
            versionName = pkgInfo.versionName,
            versionCode = InstalledAppScanner.extractVersionCode(pkgInfo),
            scanType = AppScanType.IMPORTED_APK,
            declaredPermissions = declared,
            // Imported APK is NOT installed; never fabricate runtime permission grants.
            grantedPermissions = null,
            accessibilityServicesDeclared = accessibilityServices.distinct(),
            notificationListenerServicesDeclared = notificationServices.distinct(),
            isSystemApp = false,
            isDebuggable = isDebuggable,
            hasReliablePermissionMetadata = packageName.isNotBlank(),
            hasReliableServiceMetadata = packageName.isNotBlank(),
            metadataNotes = if (packageName.isBlank()) {
                listOf("The APK manifest did not contain a valid package name.")
            } else {
                emptyList()
            }
        )
    }

    private fun incompleteApkResult(displayName: String, reason: String): AppScanResult =
        riskAnalyzer.analyze(
            AppMetadata(
                appName = displayName,
                packageName = "",
                versionName = null,
                versionCode = null,
                scanType = AppScanType.IMPORTED_APK,
                hasReliablePermissionMetadata = false,
                hasReliableServiceMetadata = false,
                metadataNotes = listOf(reason)
            )
        )

    private fun getPackageArchiveInfo(archivePath: String, flags: Long): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageArchiveInfo(archivePath, PackageManager.PackageInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageArchiveInfo(archivePath, flags.toInt())
        }

    private fun copyUriToTempFile(uri: Uri, target: File): Long {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open input stream for selected document.")
        var totalBytes = 0L
        val buffer = ByteArray(8192)
        inputStream.use { input ->
            FileOutputStream(target).use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    totalBytes += read
                    if (totalBytes > MAX_APK_SIZE_BYTES) {
                        return totalBytes
                    }
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
        return totalBytes
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    } catch (_: Exception) {
        null
    }

    private fun queryFileSize(uri: Uri): Long? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val MAX_APK_SIZE_MB = 250L
        const val MAX_APK_SIZE_BYTES = MAX_APK_SIZE_MB * 1024L * 1024L
    }
}
