package com.example.cybersos.appscanner

enum class AppScanType(val displayLabel: String) {
    INSTALLED_APP("Installed App"),
    IMPORTED_APK("Imported APK")
}

enum class AppRiskLevel(val displayLabel: String) {
    SAFE("Safe"),
    SUSPICIOUS("Suspicious"),
    HIGH_RISK("High Risk"),
    UNKNOWN("Unknown")
}

enum class AppAnalysisStatus(val displayLabel: String) {
    COMPLETE("Complete"),
    INCOMPLETE("Incomplete"),
    FAILED("Failed")
}

enum class FindingSeverity(val displayLabel: String) {
    INFO("Info"),
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High")
}

data class AppFinding(
    val id: String,
    val title: String,
    val indicator: String,
    val explanation: String,
    val severity: FindingSeverity,
    val recommendation: String,
    val weight: Int = 0
)

/**
 * Extracted static metadata passed into the shared [AppRiskAnalyzer].
 *
 * Notice:
 * - [declaredPermissions] are permissions listed in the manifest (`requestedPermissions`).
 * - [grantedPermissions] are runtime-granted permissions for installed apps only (`null` for
 *   imported APKs or when grant status cannot be inspected).
 * - [hasReliablePermissionMetadata] MUST be false if permission extraction failed or was
 *   unavailable, ensuring incomplete scans never falsely return [AppRiskLevel.SAFE].
 */
data class AppMetadata(
    val appName: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long?,
    val scanType: AppScanType,
    val declaredPermissions: Set<String> = emptySet(),
    val grantedPermissions: Set<String>? = null,
    val accessibilityServicesDeclared: List<String> = emptyList(),
    val notificationListenerServicesDeclared: List<String> = emptyList(),
    val isSystemApp: Boolean = false,
    val isDebuggable: Boolean = false,
    val hasReliablePermissionMetadata: Boolean = true,
    val hasReliableServiceMetadata: Boolean = true,
    val metadataNotes: List<String> = emptyList()
)

data class AppScanResult(
    val appName: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long?,
    val scanType: AppScanType,
    val riskLevel: AppRiskLevel,
    val riskScore: Int?,
    val analysisStatus: AppAnalysisStatus,
    val findings: List<AppFinding>,
    val recommendations: List<String>,
    val declaredSensitivePermissions: List<String> = emptyList(),
    val grantedSensitivePermissions: List<String> = emptyList(),
    val accessibilityServicesDeclared: List<String> = emptyList(),
    val notificationListenerServicesDeclared: List<String> = emptyList(),
    val scannedAtMillis: Long = System.currentTimeMillis()
)

/** Lightweight display model for the launcher-visible installed app list. */
data class InstalledAppSummary(
    val appName: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long?,
    val isSystemApp: Boolean
)

/**
 * Configurable weights for deterministic, explainable static risk scoring.
 * These are engineering heuristics, NOT validated malware probabilities.
 */
data class AppRiskWeights(
    val smsCapability: Int = 15,
    val accessibilityService: Int = 20,
    val notificationListener: Int = 15,
    val backgroundLocation: Int = 10,
    val broadFileAccess: Int = 12,
    val callLogOrContacts: Int = 10,
    val phoneState: Int = 6,
    val cameraAndMicPair: Int = 10,
    val installPackages: Int = 15,
    val drawOverOtherApps: Int = 12,
    val debuggableApp: Int = 8,
    // Contextual combination bonuses (only applied when distinct capabilities co-occur)
    val smsWithOverlayOrAccessibilityOrListener: Int = 20,
    val accessibilityWithSensitiveData: Int = 15,
    val notificationListenerWithSmsOrOverlay: Int = 12,
    val multipleSensitiveCapabilitiesBonus: Int = 10
)

data class AppRiskThresholds(
    val suspiciousMinScore: Int = 15,
    val highRiskMinScore: Int = 50
)
