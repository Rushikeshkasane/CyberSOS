package com.example.cybersos.browsermonitor

/**
 * Central configuration for the CYBERTRINETRA 360 Browser Threat Monitor.
 *
 * V1 uses a narrow IPv4 DNS-only VPN tunnel:
 * - Virtual client interface address: [VPN_ADDRESS]/32
 * - Virtual DNS server & sole routed address: [VPN_DNS_ADDRESS]/32
 *
 * Only IPv4 UDP DNS queries directed to [VPN_DNS_ADDRESS]:53 are routed into the TUN interface.
 * Normal HTTP/HTTPS traffic is NOT routed through this VPN.
 *
 * Upstream forwarding uses standard unencrypted UDP DNS (port 53) to the configured resolver.
 * DNS-over-HTTPS (DoH) and DNS-over-TLS (DoT) upstream forwarding are not implemented in V1.
 *
 * Privacy note: Queries forwarded to a third-party resolver (default: 1.1.1.1) are visible to
 * that resolver over UDP port 53. Users are informed in the monitoring screen before enabling.
 */
object BrowserMonitorConfig {
    const val VPN_SESSION_NAME = "CYBERTRINETRA Browser Threat Monitor"
    const val VPN_ADDRESS = "10.0.0.2"
    const val VPN_ADDRESS_PREFIX = 32
    const val VPN_DNS_ADDRESS = "10.0.0.1"
    const val VPN_DNS_PREFIX = 32
    const val VPN_MTU = 1500

    const val DNS_PORT = 53
    const val DEFAULT_PRIMARY_UPSTREAM_DNS = "1.1.1.1"
    const val DEFAULT_SECONDARY_UPSTREAM_DNS = "8.8.8.8"
    const val UPSTREAM_TIMEOUT_MS = 2500
    const val MAX_PACKET_SIZE_BYTES = 4096
    const val MAX_DNS_PAYLOAD_BYTES = 4096
    const val MAX_CONCURRENT_QUERIES = 128

    const val DNS_TYPE_A = 1
    const val DNS_TYPE_AAAA = 28
    const val DNS_TYPE_HTTPS = 65
    const val DNS_TYPE_SVCB = 64
    const val DNS_CLASS_IN = 1

    const val ACTION_START = "com.example.cybersos.browsermonitor.ACTION_START"
    const val ACTION_STOP = "com.example.cybersos.browsermonitor.ACTION_STOP"

    const val NOTIFICATION_CHANNEL_SERVICE = "browser_monitor_service"
    const val NOTIFICATION_CHANNEL_ALERTS = "browser_threat_alerts"
    const val SERVICE_NOTIFICATION_ID = 3601
    const val ALERT_DEDUP_WINDOW_MS = 10 * 60 * 1000L // 10 minutes per domain

    const val PREFS_NAME = "browser_monitor_prefs"
    const val KEY_UPSTREAM_DNS = "upstream_dns"

    const val EXTRA_THREAT_ID = "extra_browser_threat_id"
    const val EXTRA_DOMAIN = "extra_browser_domain"
}
