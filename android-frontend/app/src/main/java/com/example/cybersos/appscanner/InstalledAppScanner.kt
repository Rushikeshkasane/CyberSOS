package com.example.cybersos.appscanner

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build

/**
 * Local-only scanner for launcher-visible installed applications using [PackageManager].
 *
 * Package visibility:
 * - Queries `ACTION_MAIN` / `CATEGORY_LAUNCHER` via `<queries>` in AndroidManifest.xml.
 * - Intentionally avoids `QUERY_ALL_PACKAGES`.
 * - Non-launcher, hidden, or work-profile packages may not appear on Android 11+ (API 30+).
 */
class InstalledAppScanner(
    private val context: Context,
    private val riskAnalyzer: AppRiskAnalyzer = AppRiskAnalyzer()
) {
    private val packageManager: PackageManager = context.packageManager

    fun loadVisibleApps(): List<InstalledAppSummary> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        val seenPackages = mutableSetOf<String>()
        val results = mutableListOf<InstalledAppSummary>()

        for (resolveInfo in resolveInfos) {
            val pkg = resolveInfo.activityInfo?.packageName ?: continue
            if (!seenPackages.add(pkg)) continue

            try {
                val appInfo = resolveInfo.activityInfo.applicationInfo
                val pkgInfo = getPackageInfo(pkg, 0L)
                val label = try {
                    resolveInfo.loadLabel(packageManager)?.toString().orEmpty()
                } catch (_: Exception) {
                    ""
                }.ifBlank { pkg }

                val isSystem = appInfo != null &&
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

                results.add(
                    InstalledAppSummary(
                        appName = label,
                        packageName = pkg,
                        versionName = pkgInfo?.versionName,
                        versionCode = pkgInfo?.let(::extractVersionCode),
                        isSystemApp = isSystem
                    )
                )
            } catch (_: PackageManager.NameNotFoundException) {
                // App was uninstalled during listing; safely skip
            } catch (_: Exception) {
                // Skip unreadable entry without crashing the list
            }
        }

        return results.sortedBy { it.appName.lowercase() }
    }

    fun loadAppIcon(packageName: String): Drawable? = try {
        packageManager.getApplicationIcon(packageName)
    } catch (_: Exception) {
        null
    }

    fun scanPackage(packageName: String): AppScanResult {
        val metadata = extractMetadata(packageName)
        return riskAnalyzer.analyze(metadata)
    }

    fun extractMetadata(packageName: String): AppMetadata {
        val flags = PackageManager.GET_PERMISSIONS.toLong() or
            PackageManager.GET_SERVICES.toLong()

        val pkgInfo = try {
            getPackageInfo(packageName, flags)
        } catch (_: PackageManager.NameNotFoundException) {
            return AppMetadata(
                appName = packageName,
                packageName = packageName,
                versionName = null,
                versionCode = null,
                scanType = AppScanType.INSTALLED_APP,
                hasReliablePermissionMetadata = false,
                hasReliableServiceMetadata = false,
                metadataNotes = listOf("This application is no longer installed or accessible.")
            )
        } catch (error: Exception) {
            return AppMetadata(
                appName = packageName,
                packageName = packageName,
                versionName = null,
                versionCode = null,
                scanType = AppScanType.INSTALLED_APP,
                hasReliablePermissionMetadata = false,
                hasReliableServiceMetadata = false,
                metadataNotes = listOf("Could not read package metadata: ${error.message ?: "unknown error"}.")
            )
        }

        if (pkgInfo == null) {
            return AppMetadata(
                appName = packageName,
                packageName = packageName,
                versionName = null,
                versionCode = null,
                scanType = AppScanType.INSTALLED_APP,
                hasReliablePermissionMetadata = false,
                hasReliableServiceMetadata = false,
                metadataNotes = listOf("Package metadata returned null.")
            )
        }

        val appInfo = pkgInfo.applicationInfo
        val appName = try {
            if (appInfo != null) {
                packageManager.getApplicationLabel(appInfo).toString()
            } else {
                packageName
            }
        } catch (_: Exception) {
            packageName
        }.ifBlank { packageName }

        val declared = mutableSetOf<String>()
        val granted = mutableSetOf<String>()
        val reqPerms = pkgInfo.requestedPermissions
        val reqFlags = pkgInfo.requestedPermissionsFlags
        var permissionsReliable = true

        if (reqPerms != null) {
            for (i in reqPerms.indices) {
                val perm = reqPerms[i] ?: continue
                declared.add(perm)
                if (reqFlags != null && i < reqFlags.size) {
                    val isGranted = (reqFlags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                    if (isGranted) granted.add(perm)
                }
            }
        } else {
            // requestedPermissions can be null legitimately for zero-permission apps OR on failure;
            // we still treat it as reliable only when applicationInfo is present.
            permissionsReliable = appInfo != null
        }

        val accessibilityServices = mutableListOf<String>()
        val notificationServices = mutableListOf<String>()
        var servicesReliable = true
        val services = pkgInfo.services
        if (services != null) {
            for (service in services) {
                val perm = service.permission ?: continue
                val name = service.name ?: continue
                when (perm) {
                    BIND_ACCESSIBILITY_SERVICE -> accessibilityServices.add(name)
                    BIND_NOTIFICATION_LISTENER_SERVICE -> notificationServices.add(name)
                }
            }
        } else {
            servicesReliable = appInfo != null
        }

        val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isDebuggable = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        return AppMetadata(
            appName = appName,
            packageName = packageName,
            versionName = pkgInfo.versionName,
            versionCode = extractVersionCode(pkgInfo),
            scanType = AppScanType.INSTALLED_APP,
            declaredPermissions = declared,
            grantedPermissions = granted,
            accessibilityServicesDeclared = accessibilityServices.distinct(),
            notificationListenerServicesDeclared = notificationServices.distinct(),
            isSystemApp = isSystem,
            isDebuggable = isDebuggable,
            hasReliablePermissionMetadata = permissionsReliable,
            hasReliableServiceMetadata = servicesReliable
        )
    }

    private fun getPackageInfo(packageName: String, flags: Long): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, flags.toInt())
        }

    companion object {
        internal const val BIND_ACCESSIBILITY_SERVICE = "android.permission.BIND_ACCESSIBILITY_SERVICE"
        internal const val BIND_NOTIFICATION_LISTENER_SERVICE =
            "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"

        internal fun extractVersionCode(pkgInfo: PackageInfo): Long =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
    }
}
