package com.example.cybersos.appscanner

/**
 * Pure Kotlin analyzer that inspects manifest-declared permissions, granted runtime permissions
 * (when available for installed apps), and special service declarations.
 *
 * Declared permissions and granted permissions are ALWAYS tracked separately so the analyzer
 * never claims an uninstalled APK or ungranted manifest entry has active runtime access.
 */
data class PermissionAnalysisSummary(
    val declaredSensitivePermissions: Set<String>,
    val grantedSensitivePermissions: Set<String>,
    val hasSmsCapability: Boolean,
    val hasSmsGranted: Boolean,
    val hasContactsOrCallLog: Boolean,
    val hasPhoneState: Boolean,
    val hasCamera: Boolean,
    val hasMicrophone: Boolean,
    val hasFineOrCoarseLocation: Boolean,
    val hasBackgroundLocation: Boolean,
    val hasBroadFileAccess: Boolean,
    val hasInstallPackages: Boolean,
    val hasOverlayPermission: Boolean,
    val hasAccessibilityService: Boolean,
    val hasNotificationListener: Boolean,
    val sensitiveCapabilityCount: Int
)

object AppPermissionAnalyzer {

    const val PERM_READ_SMS = "android.permission.READ_SMS"
    const val PERM_RECEIVE_SMS = "android.permission.RECEIVE_SMS"
    const val PERM_SEND_SMS = "android.permission.SEND_SMS"
    const val PERM_READ_CONTACTS = "android.permission.READ_CONTACTS"
    const val PERM_READ_CALL_LOG = "android.permission.READ_CALL_LOG"
    const val PERM_READ_PHONE_STATE = "android.permission.READ_PHONE_STATE"
    const val PERM_RECORD_AUDIO = "android.permission.RECORD_AUDIO"
    const val PERM_CAMERA = "android.permission.CAMERA"
    const val PERM_FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
    const val PERM_COARSE_LOCATION = "android.permission.ACCESS_COARSE_LOCATION"
    const val PERM_BACKGROUND_LOCATION = "android.permission.ACCESS_BACKGROUND_LOCATION"
    const val PERM_READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val PERM_MANAGE_EXTERNAL_STORAGE = "android.permission.MANAGE_EXTERNAL_STORAGE"
    const val PERM_REQUEST_INSTALL_PACKAGES = "android.permission.REQUEST_INSTALL_PACKAGES"
    const val PERM_SYSTEM_ALERT_WINDOW = "android.permission.SYSTEM_ALERT_WINDOW"

    val SMS_PERMISSIONS: Set<String> = setOf(PERM_READ_SMS, PERM_RECEIVE_SMS, PERM_SEND_SMS)
    val CONTACTS_OR_CALL_LOG_PERMISSIONS: Set<String> = setOf(PERM_READ_CONTACTS, PERM_READ_CALL_LOG)
    val LOCATION_PERMISSIONS: Set<String> = setOf(PERM_FINE_LOCATION, PERM_COARSE_LOCATION)
    val BROAD_FILE_ACCESS_PERMISSIONS: Set<String> = setOf(PERM_MANAGE_EXTERNAL_STORAGE)

    val TRACKED_SENSITIVE_PERMISSIONS: Set<String> = setOf(
        PERM_READ_SMS,
        PERM_RECEIVE_SMS,
        PERM_SEND_SMS,
        PERM_READ_CONTACTS,
        PERM_READ_CALL_LOG,
        PERM_READ_PHONE_STATE,
        PERM_RECORD_AUDIO,
        PERM_CAMERA,
        PERM_FINE_LOCATION,
        PERM_COARSE_LOCATION,
        PERM_BACKGROUND_LOCATION,
        PERM_READ_EXTERNAL_STORAGE,
        PERM_MANAGE_EXTERNAL_STORAGE,
        PERM_REQUEST_INSTALL_PACKAGES,
        PERM_SYSTEM_ALERT_WINDOW
    )

    fun analyze(metadata: AppMetadata): PermissionAnalysisSummary {
        val declared = metadata.declaredPermissions
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()

        val granted = metadata.grantedPermissions
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.intersect(declared)
            ?: emptySet()

        val declaredSensitive = declared.intersect(TRACKED_SENSITIVE_PERMISSIONS)
        val grantedSensitive = granted.intersect(TRACKED_SENSITIVE_PERMISSIONS)

        val hasSms = declared.any { it in SMS_PERMISSIONS }
        val hasSmsGranted = granted.any { it in SMS_PERMISSIONS }
        val hasContactsOrCallLog = declared.any { it in CONTACTS_OR_CALL_LOG_PERMISSIONS }
        val hasPhoneState = PERM_READ_PHONE_STATE in declared
        val hasCamera = PERM_CAMERA in declared
        val hasMicrophone = PERM_RECORD_AUDIO in declared
        val hasLocation = declared.any { it in LOCATION_PERMISSIONS }
        val hasBackgroundLocation = PERM_BACKGROUND_LOCATION in declared
        val hasBroadFileAccess = declared.any { it in BROAD_FILE_ACCESS_PERMISSIONS }
        val hasInstallPackages = PERM_REQUEST_INSTALL_PACKAGES in declared
        val hasOverlay = PERM_SYSTEM_ALERT_WINDOW in declared
        val hasAccessibility = metadata.accessibilityServicesDeclared.isNotEmpty()
        val hasNotificationListener = metadata.notificationListenerServicesDeclared.isNotEmpty()

        // Count distinct sensitive capability categories (prevents double counting related permissions)
        val capabilityCount = listOf(
            hasSms,
            hasContactsOrCallLog,
            hasBackgroundLocation,
            hasBroadFileAccess,
            hasInstallPackages,
            hasOverlay,
            hasAccessibility,
            hasNotificationListener,
            hasCamera && hasMicrophone
        ).count { it }

        return PermissionAnalysisSummary(
            declaredSensitivePermissions = declaredSensitive,
            grantedSensitivePermissions = grantedSensitive,
            hasSmsCapability = hasSms,
            hasSmsGranted = hasSmsGranted,
            hasContactsOrCallLog = hasContactsOrCallLog,
            hasPhoneState = hasPhoneState,
            hasCamera = hasCamera,
            hasMicrophone = hasMicrophone,
            hasFineOrCoarseLocation = hasLocation,
            hasBackgroundLocation = hasBackgroundLocation,
            hasBroadFileAccess = hasBroadFileAccess,
            hasInstallPackages = hasInstallPackages,
            hasOverlayPermission = hasOverlay,
            hasAccessibilityService = hasAccessibility,
            hasNotificationListener = hasNotificationListener,
            sensitiveCapabilityCount = capabilityCount
        )
    }

    fun shortPermissionName(permission: String): String =
        permission.substringAfterLast('.')
}
