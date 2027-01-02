package com.example.cybersos.browsermonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserMonitorLifecycleControllerTest {

    @Test
    fun startWithConsentStartsForegroundEstablishesTunnelAndRunsLoop() {
        val statuses = mutableListOf<BrowserMonitorStatus>()
        var fgStarted = 0
        var tunnelEstablished = 0
        var loopStarted = 0

        val controller = BrowserMonitorLifecycleController(
            isConsentGranted = { true },
            establishTunnel = {
                tunnelEstablished++
                true
            },
            startForegroundSession = { fgStarted++ },
            startPacketLoop = { loopStarted++ },
            stopPacketLoopAndCloseTunnel = {},
            stopForegroundSession = {},
            onStatusChanged = { status, _ -> statuses.add(status) }
        )

        assertTrue(controller.onStartRequested("1.1.1.1"))
        assertTrue(controller.isRunning)
        assertEquals(1, fgStarted)
        assertEquals(1, tunnelEstablished)
        assertEquals(1, loopStarted)
        assertEquals(listOf(BrowserMonitorStatus.STARTING, BrowserMonitorStatus.ACTIVE), statuses)
    }

    @Test
    fun startWithoutConsentNeverStartsForegroundOrTunnel() {
        val statuses = mutableListOf<BrowserMonitorStatus>()
        var sideEffects = 0

        val controller = BrowserMonitorLifecycleController(
            isConsentGranted = { false },
            establishTunnel = { sideEffects++; true },
            startForegroundSession = { sideEffects++ },
            startPacketLoop = { sideEffects++ },
            stopPacketLoopAndCloseTunnel = {},
            stopForegroundSession = {},
            onStatusChanged = { status, _ -> statuses.add(status) }
        )

        assertFalse(controller.onStartRequested("1.1.1.1"))
        assertFalse(controller.isRunning)
        assertEquals(0, sideEffects)
        assertEquals(listOf(BrowserMonitorStatus.STOPPED), statuses)
    }

    @Test
    fun duplicateStartRequestsAreIgnored() {
        var tunnelCalls = 0
        val controller = BrowserMonitorLifecycleController(
            isConsentGranted = { true },
            establishTunnel = { tunnelCalls++; true },
            startForegroundSession = {},
            startPacketLoop = {},
            stopPacketLoopAndCloseTunnel = {},
            stopForegroundSession = {}
        )

        assertTrue(controller.onStartRequested("1.1.1.1"))
        assertFalse(controller.onStartRequested("1.1.1.1"))
        assertEquals(1, tunnelCalls)
    }

    @Test
    fun failedTunnelEstablishmentCleansUpAndNeverReportsActive() {
        val statuses = mutableListOf<BrowserMonitorStatus>()
        var cleanedUp = 0
        var fgStopped = 0

        val controller = BrowserMonitorLifecycleController(
            isConsentGranted = { true },
            establishTunnel = { false },
            startForegroundSession = {},
            startPacketLoop = {},
            stopPacketLoopAndCloseTunnel = { cleanedUp++ },
            stopForegroundSession = { fgStopped++ },
            onStatusChanged = { status, _ -> statuses.add(status) }
        )

        assertFalse(controller.onStartRequested("1.1.1.1"))
        assertFalse(controller.isRunning)
        assertEquals(1, cleanedUp)
        assertEquals(1, fgStopped)
        assertFalse(statuses.contains(BrowserMonitorStatus.ACTIVE))
        assertEquals(BrowserMonitorStatus.ERROR, statuses.last())
    }

    @Test
    fun stopRevokeAndDestroyCleanUpResources() {
        val statuses = mutableListOf<BrowserMonitorStatus>()
        var tunnelCloses = 0
        var fgStops = 0

        val controller = BrowserMonitorLifecycleController(
            isConsentGranted = { true },
            establishTunnel = { true },
            startForegroundSession = {},
            startPacketLoop = {},
            stopPacketLoopAndCloseTunnel = { tunnelCloses++ },
            stopForegroundSession = { fgStops++ },
            onStatusChanged = { status, _ -> statuses.add(status) }
        )

        controller.onStartRequested("1.1.1.1")
        controller.onStopRequested()
        assertFalse(controller.isRunning)
        assertEquals(BrowserMonitorStatus.STOPPED, statuses.last())
        assertEquals(1, tunnelCloses)
        assertEquals(1, fgStops)

        controller.onStartRequested("1.1.1.1")
        controller.onRevoked()
        assertFalse(controller.isRunning)
        assertEquals(BrowserMonitorStatus.REVOKED, statuses.last())
        assertEquals(2, tunnelCloses)
        assertEquals(2, fgStops)

        controller.onDestroyed()
        assertEquals(3, tunnelCloses)
        assertEquals(3, fgStops)
    }

    @Test
    fun highRiskAlertDeduplicationSuppressesRepeatsWithinWindow() {
        BrowserThreatNotifier.clearDedupCache()
        assertTrue(BrowserThreatNotifier.shouldSendAlert("phish.example", 1_000L))
        assertFalse(BrowserThreatNotifier.shouldSendAlert("phish.example", 60_000L))
        assertTrue(BrowserThreatNotifier.shouldSendAlert("other-phish.example", 60_000L))
        assertTrue(
            BrowserThreatNotifier.shouldSendAlert(
                "phish.example",
                1_000L + BrowserMonitorConfig.ALERT_DEDUP_WINDOW_MS + 1L
            )
        )
    }
}
