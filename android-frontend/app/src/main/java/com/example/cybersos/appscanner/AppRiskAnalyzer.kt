package com.example.cybersos.appscanner

/**
 * Shared local, deterministic, explainable risk analyzer used by both
 * [InstalledAppScanner] and [ApkFileScanner].
 *
 * Key safety guarantees:
 * - Never classifies an incomplete or failed metadata extraction as [AppRiskLevel.SAFE].
 * - Never double-counts identical underlying indicators (each finding has a unique ID).
 * - Separates manifest-declared permissions from runtime permission grants.
 * - Never claims permission combinations prove malware, and never claims SAFE guarantees safety.
 * - Keeps all analysis strictly local on the device.
 */
class AppRiskAnalyzer(
    private val weights: AppRiskWeights = AppRiskWeights(),
    private val thresholds: AppRiskThresholds = AppRiskThresholds()
) {

    fun analyze(
        metadata: AppMetadata,
        nowMillis: Long = System.currentTimeMillis()
    ): AppScanResult {
        if (metadata.packageName.isBlank()) {
            return incompleteResult(
                metadata = metadata,
                reason = "Package name could not be extracted from this application or APK.",
                nowMillis = nowMillis,
                status = AppAnalysisStatus.FAILED
            )
        }

        if (!metadata.hasReliablePermissionMetadata) {
            return incompleteResult(
                metadata = metadata,
                reason = metadata.metadataNotes.firstOrNull()
                    ?: "Permission metadata could not be reliably inspected, so safety cannot be assessed.",
                nowMillis = nowMillis,
                status = AppAnalysisStatus.INCOMPLETE
            )
        }

        val summary = AppPermissionAnalyzer.analyze(metadata)
        val findingsById = linkedMapOf<String, AppFinding>()

        fun addFinding(finding: AppFinding) {
            // Deduplicate strictly by indicator ID so repeated indicators are never double-counted
            if (!findingsById.containsKey(finding.id)) {
                findingsById[finding.id] = finding
            }
        }

        // 1. Accessibility service declaration
        if (summary.hasAccessibilityService) {
            addFinding(
                AppFinding(
                    id = "accessibility_service",
                    title = "Accessibility service declared",
                    indicator = "BIND_ACCESSIBILITY_SERVICE",
                    explanation = "This app declares an accessibility service (${metadata.accessibilityServicesDeclared.size} service(s)). " +
                        "Accessibility can be legitimate for assistive tools, but may be abused to read screen content or tap controls. " +
                        "Declaration does not mean accessibility access is currently enabled.",
                    severity = FindingSeverity.HIGH,
                    recommendation = "Verify that the developer is trusted and that accessibility features are expected before enabling access.",
                    weight = weights.accessibilityService
                )
            )
        }

        // 2. Notification listener declaration
        if (summary.hasNotificationListener) {
            addFinding(
                AppFinding(
                    id = "notification_listener",
                    title = "Notification listener service declared",
                    indicator = "BIND_NOTIFICATION_LISTENER_SERVICE",
                    explanation = "This app declares a notification listener service (${metadata.notificationListenerServicesDeclared.size} service(s)), " +
                        "which can read incoming notifications if authorized by the user. Declaration alone does not mean access is currently granted.",
                    severity = FindingSeverity.MEDIUM,
                    recommendation = "Check Settings → Notification access and only allow trusted apps to read notifications.",
                    weight = weights.notificationListener
                )
            )
        }

        // 3. SMS capability (grouped once to prevent double-counting READ/RECEIVE/SEND_SMS)
        if (summary.hasSmsCapability) {
            val smsPermissions = metadata.declaredPermissions
                .filter { it in AppPermissionAnalyzer.SMS_PERMISSIONS }
                .map(AppPermissionAnalyzer::shortPermissionName)
                .sorted()
            val grantNote = when {
                metadata.scanType == AppScanType.IMPORTED_APK ->
                    "This APK is not installed, so no runtime SMS access is currently granted."
                summary.hasSmsGranted ->
                    "Runtime SMS access is currently GRANTED on this device."
                else ->
                    "SMS access is declared in the manifest but is not currently granted at runtime."
            }
            addFinding(
                AppFinding(
                    id = "sms_capability",
                    title = "Sensitive SMS permissions declared",
                    indicator = smsPermissions.joinToString(", "),
                    explanation = "Declares SMS capabilities that could access text messages or one-time passwords (OTPs). $grantNote",
                    severity = if (summary.hasSmsGranted) FindingSeverity.HIGH else FindingSeverity.MEDIUM,
                    recommendation = "Only grant SMS access to messaging or banking apps you explicitly trust.",
                    weight = weights.smsCapability
                )
            )
        }

        // 4. Overlay / Draw over other apps
        if (summary.hasOverlayPermission) {
            addFinding(
                AppFinding(
                    id = "overlay_permission",
                    title = "Display over other apps declared",
                    indicator = "SYSTEM_ALERT_WINDOW",
                    explanation = "Can draw overlays on top of other apps if granted. Sometimes used by chat bubbles or utilities, " +
                        "but also misused for fake login overlays.",
                    severity = FindingSeverity.MEDIUM,
                    recommendation = "Review 'Display over other apps' permission in Android Settings for unfamiliar apps.",
                    weight = weights.drawOverOtherApps
                )
            )
        }

        // 5. Install unknown packages
        if (summary.hasInstallPackages) {
            addFinding(
                AppFinding(
                    id = "install_packages",
                    title = "Package installation capability declared",
                    indicator = "REQUEST_INSTALL_PACKAGES",
                    explanation = "Requests the ability to prompt installation of other APK files. Normal for app stores or file managers, " +
                        "but risky in unexpected utility apps.",
                    severity = FindingSeverity.MEDIUM,
                    recommendation = "Allow 'Install unknown apps' only for official stores or trusted installers.",
                    weight = weights.installPackages
                )
            )
        }

        // 6. Broad file access
        if (summary.hasBroadFileAccess) {
            addFinding(
                AppFinding(
                    id = "broad_file_access",
                    title = "All-files storage access declared",
                    indicator = "MANAGE_EXTERNAL_STORAGE",
                    explanation = "Requests broad access to files across shared storage. Expected for file managers or backup tools, " +
                        "but unnecessary for most ordinary apps.",
                    severity = FindingSeverity.MEDIUM,
                    recommendation = "Confirm why this app needs full storage access before granting it.",
                    weight = weights.broadFileAccess
                )
            )
        }

        // 7. Background location
        if (summary.hasBackgroundLocation) {
            addFinding(
                AppFinding(
                    id = "background_location",
                    title = "Background location access declared",
                    indicator = "ACCESS_BACKGROUND_LOCATION",
                    explanation = "Declares permission to access location while the app is not actively open on screen.",
                    severity = FindingSeverity.MEDIUM,
                    recommendation = "Set location permission to 'Allow only while using the app' unless continuous tracking is needed.",
                    weight = weights.backgroundLocation
                )
            )
        }

        // 8. Contacts / Call Log (grouped to avoid double-counting)
        if (summary.hasContactsOrCallLog) {
            val perms = metadata.declaredPermissions
                .filter { it in AppPermissionAnalyzer.CONTACTS_OR_CALL_LOG_PERMISSIONS }
                .map(AppPermissionAnalyzer::shortPermissionName)
                .sorted()
            val grantNote = when {
                metadata.scanType == AppScanType.IMPORTED_APK ->
                    "Runtime grant status is unavailable because the APK is not installed."
                metadata.grantedPermissions?.any { it in AppPermissionAnalyzer.CONTACTS_OR_CALL_LOG_PERMISSIONS } == true ->
                    "At least one of these permissions is currently GRANTED."
                else ->
                    "Currently declared only; not granted at runtime."
            }
            addFinding(
                AppFinding(
                    id = "contacts_call_log",
                    title = "Contacts or call log access declared",
                    indicator = perms.joinToString(", "),
                    explanation = "Allows reading personal contacts or call history if granted. $grantNote",
                    severity = FindingSeverity.LOW,
                    recommendation = "Restrict contacts and call log access to dialer, messaging, or trusted apps.",
                    weight = weights.callLogOrContacts
                )
            )
        }

        // 9. Camera + Microphone combination (legitimate in chat/meeting apps; modest weight alone)
        if (summary.hasCamera && summary.hasMicrophone) {
            addFinding(
                AppFinding(
                    id = "camera_and_mic",
                    title = "Camera and microphone permissions declared",
                    indicator = "CAMERA + RECORD_AUDIO",
                    explanation = "Common for video calling, camera, and social apps, but worth reviewing on apps that do not need audio/video.",
                    severity = FindingSeverity.LOW,
                    recommendation = "Ensure camera and microphone permissions are only enabled for apps you expect to use them.",
                    weight = weights.cameraAndMicPair
                )
            )
        }

        // 10. Read phone state (low standalone risk)
        if (summary.hasPhoneState) {
            addFinding(
                AppFinding(
                    id = "phone_state",
                    title = "Phone state permission declared",
                    indicator = "READ_PHONE_STATE",
                    explanation = "Allows reading basic phone and call-state information. Widely used by legitimate apps, with low risk on its own.",
                    severity = FindingSeverity.INFO,
                    recommendation = "No immediate action required unless combined with other unexpected sensitive permissions.",
                    weight = weights.phoneState
                )
            )
        }

        // 11. Debuggable flag
        if (metadata.isDebuggable) {
            addFinding(
                AppFinding(
                    id = "debuggable_flag",
                    title = "Debuggable application build",
                    indicator = "FLAG_DEBUGGABLE",
                    explanation = "This build has debugging enabled, which is uncommon for official Play Store releases and weakens runtime protections.",
                    severity = FindingSeverity.LOW,
                    recommendation = "Install production releases from trusted app stores whenever possible.",
                    weight = weights.debuggableApp
                )
            )
        }

        // 12. Contextual high-risk combinations (avoids flagging ordinary single-purpose apps)
        val hasHighControlSurface = summary.hasAccessibilityService ||
            summary.hasNotificationListener ||
            summary.hasOverlayPermission

        if (summary.hasSmsCapability && hasHighControlSurface) {
            addFinding(
                AppFinding(
                    id = "combo_sms_control",
                    title = "SMS combined with high-control capability",
                    indicator = "SMS + (Accessibility / Notification Listener / Overlay)",
                    explanation = "Combining SMS access with accessibility, notification reading, or screen overlays is a common pattern " +
                        "used by OTP-stealing or banking-trojan apps. This alone does not confirm malware.",
                    severity = FindingSeverity.HIGH,
                    recommendation = "Only keep this app if you are certain it comes from an official, verified source.",
                    weight = weights.smsWithOverlayOrAccessibilityOrListener
                )
            )
        }

        if (summary.hasAccessibilityService &&
            (summary.hasOverlayPermission || summary.hasInstallPackages || summary.hasContactsOrCallLog)
        ) {
            addFinding(
                AppFinding(
                    id = "combo_accessibility_sensitive",
                    title = "Accessibility combined with sensitive capabilities",
                    indicator = "Accessibility + (Overlay / Installer / Contacts)",
                    explanation = "An accessibility service paired with screen overlays, package installation, or personal data access " +
                        "creates a wider risk surface if the app is untrusted.",
                    severity = FindingSeverity.HIGH,
                    recommendation = "Disable accessibility access for this app if you did not intentionally turn it on.",
                    weight = weights.accessibilityWithSensitiveData
                )
            )
        }

        if (summary.hasNotificationListener && (summary.hasSmsCapability || summary.hasOverlayPermission)) {
            addFinding(
                AppFinding(
                    id = "combo_listener_sensitive",
                    title = "Notification listener combined with SMS or overlay",
                    indicator = "Notification Listener + (SMS / Overlay)",
                    explanation = "Combining notification reading with SMS or overlay capabilities can expose one-time passcodes and sensitive alerts.",
                    severity = FindingSeverity.MEDIUM,
                    recommendation = "Double-check whether this app genuinely needs notification access.",
                    weight = weights.notificationListenerWithSmsOrOverlay
                )
            )
        }

        if (summary.sensitiveCapabilityCount >= 4) {
            addFinding(
                AppFinding(
                    id = "combo_many_capabilities",
                    title = "Broad mix of sensitive capabilities",
                    indicator = "${summary.sensitiveCapabilityCount} distinct sensitive capability groups",
                    explanation = "This app requests multiple distinct categories of sensitive access. Verify that each capability matches its stated purpose.",
                    severity = FindingSeverity.MEDIUM,
                    recommendation = "Revoke any permissions in Android Settings that are not essential to the app's function.",
                    weight = weights.multipleSensitiveCapabilitiesBonus
                )
            )
        }

        // Note service metadata incompleteness if applicable
        val analysisStatus = if (metadata.hasReliableServiceMetadata) {
            AppAnalysisStatus.COMPLETE
        } else {
            AppAnalysisStatus.INCOMPLETE
        }

        val findings = findingsById.values.toList()
        val rawScore = findings.sumOf { it.weight }.coerceIn(0, 100)

        val riskLevel = when {
            analysisStatus != AppAnalysisStatus.COMPLETE && rawScore < thresholds.suspiciousMinScore ->
                AppRiskLevel.UNKNOWN
            rawScore >= thresholds.highRiskMinScore ->
                AppRiskLevel.HIGH_RISK
            rawScore >= thresholds.suspiciousMinScore ->
                AppRiskLevel.SUSPICIOUS
            analysisStatus == AppAnalysisStatus.COMPLETE ->
                AppRiskLevel.SAFE
            else ->
                AppRiskLevel.UNKNOWN
        }

        val recommendations = buildRecommendations(findings, riskLevel, metadata.scanType)

        return AppScanResult(
            appName = metadata.appName.ifBlank { metadata.packageName },
            packageName = metadata.packageName,
            versionName = metadata.versionName,
            versionCode = metadata.versionCode,
            scanType = metadata.scanType,
            riskLevel = riskLevel,
            riskScore = rawScore,
            analysisStatus = analysisStatus,
            findings = findings,
            recommendations = recommendations,
            declaredSensitivePermissions = summary.declaredSensitivePermissions.sorted(),
            grantedSensitivePermissions = summary.grantedSensitivePermissions.sorted(),
            accessibilityServicesDeclared = metadata.accessibilityServicesDeclared,
            notificationListenerServicesDeclared = metadata.notificationListenerServicesDeclared,
            scannedAtMillis = nowMillis
        )
    }

    private fun incompleteResult(
        metadata: AppMetadata,
        reason: String,
        nowMillis: Long,
        status: AppAnalysisStatus
    ): AppScanResult = AppScanResult(
        appName = metadata.appName.ifBlank { metadata.packageName.ifBlank { "Unknown App" } },
        packageName = metadata.packageName.ifBlank { "Unavailable" },
        versionName = metadata.versionName,
        versionCode = metadata.versionCode,
        scanType = metadata.scanType,
        riskLevel = AppRiskLevel.UNKNOWN,
        riskScore = null,
        analysisStatus = status,
        findings = listOf(
            AppFinding(
                id = "analysis_incomplete",
                title = "Analysis incomplete",
                indicator = "Metadata unavailable",
                explanation = reason,
                severity = FindingSeverity.INFO,
                recommendation = "Retry the scan or verify the application directly from a trusted source before installing or using it."
            )
        ),
        recommendations = listOf(
            "Do not treat an incomplete scan as proof that this application is safe.",
            "Verify the developer and download source independently."
        ),
        scannedAtMillis = nowMillis
    )

    private fun buildRecommendations(
        findings: List<AppFinding>,
        riskLevel: AppRiskLevel,
        scanType: AppScanType
    ): List<String> {
        val recs = linkedSetOf<String>()
        if (riskLevel == AppRiskLevel.HIGH_RISK) {
            recs.add("Review this app carefully before trusting it with banking, OTPs, or personal accounts.")
        }
        findings
            .sortedByDescending { it.severity.ordinal }
            .forEach { recs.add(it.recommendation) }

        if (scanType == AppScanType.IMPORTED_APK) {
            recs.add("Runtime permissions are not shown because this APK is not installed. Only install APKs from sources you trust.")
        }
        if (recs.isEmpty()) {
            recs.add("No configured warning indicators were found. Still keep your apps updated and review permissions periodically.")
        }
        return recs.toList()
    }
}
