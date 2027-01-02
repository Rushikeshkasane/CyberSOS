package com.example.cybersos.browsermonitor

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Narrow DNS-only Android [VpnService] for Browser Threat Monitor.
 *
 * - Establishes a TUN interface routing ONLY 10.0.0.1/32 (the virtual DNS server) so ordinary
 *   HTTP/HTTPS traffic bypasses the VPN completely.
 * - Does NOT perform TLS interception, install CA certificates, or inspect page content.
 * - Forwards valid UDP DNS queries over protected sockets ([protect]) to the configured upstream
 *   resolver (default: 1.1.1.1, secondary: 8.8.8.8) using standard unencrypted UDP DNS.
 * - Analyzes supported A and AAAA query domains asynchronously and persists results in Room.
 */
class BrowserThreatVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var outputStream: FileOutputStream? = null
    private var serviceScope: CoroutineScope? = null
    private var readerJob: Job? = null
    private val isLoopActive = AtomicBoolean(false)

    private lateinit var repository: BrowserThreatRepository
    private lateinit var lifecycleController: BrowserMonitorLifecycleController

    override fun onCreate() {
        super.onCreate()
        repository = BrowserThreatRepository.getInstance(applicationContext)
        BrowserThreatNotifier.ensureChannels(this)

        lifecycleController = BrowserMonitorLifecycleController(
            isConsentGranted = { VpnService.prepare(this) == null },
            establishTunnel = ::establishVpnInterface,
            startForegroundSession = ::enterForeground,
            startPacketLoop = ::beginPacketLoop,
            stopPacketLoopAndCloseTunnel = ::teardownTunnel,
            stopForegroundSession = ::exitForeground,
            onStatusChanged = { status, error ->
                when (status) {
                    BrowserMonitorStatus.STARTING ->
                        BrowserMonitorState.setStarting(configuredUpstreamDns())
                    BrowserMonitorStatus.ACTIVE ->
                        BrowserMonitorState.setActive(configuredUpstreamDns())
                    BrowserMonitorStatus.STOPPING ->
                        BrowserMonitorState.setStopping()
                    BrowserMonitorStatus.STOPPED ->
                        BrowserMonitorState.setStopped()
                    BrowserMonitorStatus.REVOKED ->
                        BrowserMonitorState.setRevoked()
                    BrowserMonitorStatus.ERROR ->
                        BrowserMonitorState.setError(error ?: "Unknown VPN error.")
                }
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            BrowserMonitorConfig.ACTION_STOP -> {
                Log.i(TAG, "Stop action received.")
                lifecycleController.onStopRequested()
                stopSelf()
                return Service.START_NOT_STICKY
            }

            BrowserMonitorConfig.ACTION_START -> {
                val upstream = intent.getStringExtra(BrowserMonitorConfig.KEY_UPSTREAM_DNS)
                    ?.takeIf { DnsPacketParser.parseIpv4Address(it) != null }
                    ?: configuredUpstreamDns()
                saveUpstreamDns(upstream)

                val started = lifecycleController.onStartRequested(upstream)
                if (!started && !lifecycleController.isRunning) {
                    stopSelf()
                    return Service.START_NOT_STICKY
                }
                return Service.START_REDELIVER_INTENT
            }

            else -> {
                // Never start monitoring silently without an explicit ACTION_START intent.
                if (!lifecycleController.isRunning) {
                    stopSelf()
                }
                return Service.START_NOT_STICKY
            }
        }
    }

    override fun onRevoke() {
        Log.w(TAG, "VPN permission revoked.")
        lifecycleController.onRevoked()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        Log.i(TAG, "BrowserThreatVpnService destroyed.")
        lifecycleController.onDestroyed()
        super.onDestroy()
    }

    private fun enterForeground(upstreamDns: String) {
        val notification = BrowserThreatNotifier.buildForegroundNotification(this, upstreamDns)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                BrowserMonitorConfig.SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(BrowserMonitorConfig.SERVICE_NOTIFICATION_ID, notification)
        }
    }

    private fun exitForeground() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
            // Safe if service was never promoted to foreground
        }
    }

    private fun establishVpnInterface(upstreamDns: String): Boolean {
        val builder = Builder()
            .setSession(BrowserMonitorConfig.VPN_SESSION_NAME)
            .setMtu(BrowserMonitorConfig.VPN_MTU)
            .addAddress(BrowserMonitorConfig.VPN_ADDRESS, BrowserMonitorConfig.VPN_ADDRESS_PREFIX)
            .addRoute(BrowserMonitorConfig.VPN_DNS_ADDRESS, BrowserMonitorConfig.VPN_DNS_PREFIX)
            .addDnsServer(BrowserMonitorConfig.VPN_DNS_ADDRESS)
            .setBlocking(true)

        // Ensure our own backend requests do not loop through this VPN interface.
        try {
            builder.addDisallowedApplication(packageName)
        } catch (error: Exception) {
            Log.w(TAG, "Could not exclude own package from VPN interface", error)
        }

        val pfd = builder.establish() ?: run {
            Log.e(TAG, "VpnService.Builder.establish() returned null.")
            return false
        }

        vpnInterface = pfd
        outputStream = FileOutputStream(pfd.fileDescriptor)
        Log.i(TAG, "VPN TUN established. DNS=${BrowserMonitorConfig.VPN_DNS_ADDRESS}, upstream=$upstreamDns")
        return true
    }

    private fun beginPacketLoop(upstreamDns: String) {
        val pfd = vpnInterface ?: return
        val out = outputStream ?: return

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope
        isLoopActive.set(true)

        val secondary = if (upstreamDns == BrowserMonitorConfig.DEFAULT_PRIMARY_UPSTREAM_DNS) {
            BrowserMonitorConfig.DEFAULT_SECONDARY_UPSTREAM_DNS
        } else {
            BrowserMonitorConfig.DEFAULT_PRIMARY_UPSTREAM_DNS
        }

        val transport = ProtectedUdpDnsTransport(
            protectSocket = { socket -> protect(socket) },
            ioDispatcher = Dispatchers.IO
        )

        val processor = DnsQueryProcessor(
            primaryResolver = upstreamDns,
            secondaryResolver = secondary,
            upstreamTransport = transport,
            writeResponsePacket = { responsePacket ->
                if (isLoopActive.get()) {
                    try {
                        out.write(responsePacket)
                        out.flush()
                    } catch (error: IOException) {
                        if (isLoopActive.get()) {
                            Log.w(TAG, "Failed writing DNS response to TUN: ${error.message}")
                        }
                    }
                }
            },
            onDomainObserved = { domain, queryType ->
                scope.launch {
                    handleObservedDomain(domain, queryType)
                }
            },
            onQueryForwarded = { BrowserMonitorState.incrementQueriesForwarded() },
            onForwardingError = { message ->
                BrowserMonitorState.incrementForwardingErrors()
                Log.w(TAG, "DNS forwarding error: $message")
            }
        )

        readerJob = scope.launch {
            val inputStream = FileInputStream(pfd.fileDescriptor)
            val buffer = ByteArray(BrowserMonitorConfig.MAX_PACKET_SIZE_BYTES)

            while (isLoopActive.get()) {
                val bytesRead = try {
                    inputStream.read(buffer)
                } catch (error: IOException) {
                    if (isLoopActive.get()) {
                        Log.w(TAG, "TUN read ended: ${error.message}")
                    }
                    break
                }

                if (bytesRead <= 0) {
                    continue
                }

                BrowserMonitorState.incrementPacketsObserved()
                val packetCopy = buffer.copyOf(bytesRead)
                processor.submitPacket(scope, packetCopy, bytesRead)
            }
        }
    }

    private suspend fun handleObservedDomain(domain: String, queryType: Int) {
        val result = DomainThreatAnalyzer.analyze(domain, queryType = queryType)
        BrowserMonitorState.incrementDomainsAnalyzed()
        val stored = repository.recordAnalysis(result)
        if (stored != null && result.riskLevel == DomainRiskLevel.HIGH_RISK) {
            BrowserThreatNotifier.notifyHighRiskDomain(applicationContext, stored, result)
        }
    }

    private fun teardownTunnel() {
        isLoopActive.set(false)
        readerJob?.cancel()
        readerJob = null
        serviceScope?.cancel()
        serviceScope = null

        try {
            outputStream?.close()
        } catch (_: IOException) {
            // Ignore close errors
        }
        outputStream = null

        try {
            vpnInterface?.close()
        } catch (_: IOException) {
            // Ignore close errors
        }
        vpnInterface = null
    }

    private fun configuredUpstreamDns(): String {
        val prefs = getSharedPreferences(BrowserMonitorConfig.PREFS_NAME, MODE_PRIVATE)
        return prefs.getString(
            BrowserMonitorConfig.KEY_UPSTREAM_DNS,
            BrowserMonitorConfig.DEFAULT_PRIMARY_UPSTREAM_DNS
        )?.takeIf { DnsPacketParser.parseIpv4Address(it) != null }
            ?: BrowserMonitorConfig.DEFAULT_PRIMARY_UPSTREAM_DNS
    }

    private fun saveUpstreamDns(ip: String) {
        getSharedPreferences(BrowserMonitorConfig.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(BrowserMonitorConfig.KEY_UPSTREAM_DNS, ip)
            .apply()
    }

    companion object {
        private const val TAG = "BrowserThreatVpnService"
    }
}
