package com.example.cybersos.browsermonitor

/**
 * Pure Kotlin lifecycle coordinator for [BrowserThreatVpnService].
 *
 * Ensures:
 * - Monitoring never starts without explicit consent ([isConsentGranted] == true).
 * - Duplicate start requests are safely ignored while active or starting.
 * - Stop, revoke, and destroy always release resources cleanly and only once.
 * - State never reports ACTIVE unless tunnel establishment succeeds.
 */
class BrowserMonitorLifecycleController(
    private val isConsentGranted: () -> Boolean,
    private val establishTunnel: (upstreamDns: String) -> Boolean,
    private val startForegroundSession: (upstreamDns: String) -> Unit,
    private val startPacketLoop: (upstreamDns: String) -> Unit,
    private val stopPacketLoopAndCloseTunnel: () -> Unit,
    private val stopForegroundSession: () -> Unit,
    private val onStatusChanged: (BrowserMonitorStatus, String?) -> Unit = { _, _ -> }
) {
    @Volatile
    var isRunning: Boolean = false
        private set

    @Synchronized
    fun onStartRequested(upstreamDns: String): Boolean {
        if (isRunning) {
            return false // Prevent duplicate VPN instances
        }
        if (!isConsentGranted()) {
            onStatusChanged(
                BrowserMonitorStatus.STOPPED,
                "VPN permission consent has not been granted."
            )
            return false
        }

        onStatusChanged(BrowserMonitorStatus.STARTING, null)
        startForegroundSession(upstreamDns)

        val established = try {
            establishTunnel(upstreamDns)
        } catch (_: Exception) {
            false
        }

        if (!established) {
            stopPacketLoopAndCloseTunnel()
            stopForegroundSession()
            onStatusChanged(
                BrowserMonitorStatus.ERROR,
                "Failed to establish the DNS monitoring VPN interface."
            )
            return false
        }

        isRunning = true
        onStatusChanged(BrowserMonitorStatus.ACTIVE, null)
        startPacketLoop(upstreamDns)
        return true
    }

    @Synchronized
    fun onStopRequested() {
        cleanup(BrowserMonitorStatus.STOPPED, null)
    }

    @Synchronized
    fun onRevoked() {
        cleanup(
            BrowserMonitorStatus.REVOKED,
            "VPN permission was revoked by the system or user."
        )
    }

    @Synchronized
    fun onDestroyed() {
        if (isRunning) {
            cleanup(BrowserMonitorStatus.STOPPED, null)
        } else {
            stopPacketLoopAndCloseTunnel()
            stopForegroundSession()
        }
    }

    private fun cleanup(finalStatus: BrowserMonitorStatus, reason: String?) {
        if (isRunning) {
            onStatusChanged(BrowserMonitorStatus.STOPPING, null)
        }
        isRunning = false
        stopPacketLoopAndCloseTunnel()
        stopForegroundSession()
        onStatusChanged(finalStatus, reason)
    }
}
