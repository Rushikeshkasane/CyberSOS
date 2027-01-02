package com.example.cybersos.browsermonitor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

/**
 * Uniquely identifies an in-flight DNS query across concurrent clients so transaction ID
 * collisions cannot mix up responses.
 */
data class PendingDnsKey(
    val clientIp: String,
    val clientPort: Int,
    val transactionId: Int,
    val domain: String,
    val queryType: Int
) {
    companion object {
        fun from(query: DnsQueryPacket): PendingDnsKey = PendingDnsKey(
            clientIp = query.sourceIpString,
            clientPort = query.sourcePort,
            transactionId = query.transactionId,
            domain = query.domain,
            queryType = query.queryType
        )
    }
}

sealed class UpstreamDnsOutcome {
    data class Response(val payload: ByteArray, val length: Int = payload.size) : UpstreamDnsOutcome()
    data object Timeout : UpstreamDnsOutcome()
    data class Failure(val reason: String) : UpstreamDnsOutcome()
}

/** Abstraction over upstream UDP DNS forwarding for real sockets and deterministic unit tests. */
fun interface DnsUpstreamTransport {
    suspend fun forward(
        dnsPayload: ByteArray,
        resolverIp: String,
        timeoutMs: Int
    ): UpstreamDnsOutcome
}

/**
 * Real UDP DNS forwarding transport. Always invokes [protectSocket] before sending traffic
 * so the upstream socket bypasses the VPN TUN interface and cannot create a routing loop.
 */
class ProtectedUdpDnsTransport(
    private val protectSocket: (DatagramSocket) -> Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val socketFactory: () -> DatagramSocket = { DatagramSocket() }
) : DnsUpstreamTransport {

    override suspend fun forward(
        dnsPayload: ByteArray,
        resolverIp: String,
        timeoutMs: Int
    ): UpstreamDnsOutcome = withContext(ioDispatcher) {
        var socket: DatagramSocket? = null
        try {
            val createdSocket = socketFactory()
            socket = createdSocket
            createdSocket.soTimeout = timeoutMs

            if (!protectSocket(createdSocket)) {
                return@withContext UpstreamDnsOutcome.Failure("Failed to protect upstream DNS socket.")
            }

            val resolverAddress = InetAddress.getByName(resolverIp)
            val requestPacket = DatagramPacket(
                dnsPayload,
                dnsPayload.size,
                resolverAddress,
                BrowserMonitorConfig.DNS_PORT
            )
            createdSocket.send(requestPacket)

            val responseBuffer = ByteArray(BrowserMonitorConfig.MAX_DNS_PAYLOAD_BYTES)
            val responsePacket = DatagramPacket(responseBuffer, responseBuffer.size)
            createdSocket.receive(responsePacket)

            val receivedLength = responsePacket.length
            if (receivedLength <= 0 || receivedLength > responseBuffer.size) {
                return@withContext UpstreamDnsOutcome.Failure("Empty or invalid upstream response length.")
            }

            UpstreamDnsOutcome.Response(
                payload = responseBuffer.copyOf(receivedLength),
                length = receivedLength
            )
        } catch (_: SocketTimeoutException) {
            UpstreamDnsOutcome.Timeout
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            UpstreamDnsOutcome.Failure(error.message ?: "Upstream DNS I/O failure.")
        } catch (error: SecurityException) {
            UpstreamDnsOutcome.Failure(error.message ?: "Upstream DNS socket denied.")
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
                // Ignore close failures during cleanup
            }
        }
    }
}

data class DnsProcessingStats(
    val accepted: Boolean,
    val rejectedReason: DnsRejectReason? = null,
    val forwarded: Boolean = false,
    val responseWritten: Boolean = false,
    val domainAnalyzed: Boolean = false,
    val error: String? = null
)

/**
 * Coordinates parsing, concurrent upstream DNS forwarding, strict response matching,
 * IPv4/UDP packet reconstruction, TUN response writing, and async domain observation.
 *
 * Notice:
 * - Domain analysis callback ([onDomainObserved]) is invoked for supported A and AAAA queries
 *   without blocking DNS response delivery to the client.
 * - Pending transactions are tracked using [PendingDnsKey] (client endpoint + txID + domain + type),
 *   preventing cross-client or colliding-ID response mix-ups.
 */
class DnsQueryProcessor(
    private val primaryResolver: String = BrowserMonitorConfig.DEFAULT_PRIMARY_UPSTREAM_DNS,
    private val secondaryResolver: String? = BrowserMonitorConfig.DEFAULT_SECONDARY_UPSTREAM_DNS,
    private val expectedDestinationIp: ByteArray? = DnsPacketParser.parseIpv4Address(
        BrowserMonitorConfig.VPN_DNS_ADDRESS
    ),
    private val upstreamTransport: DnsUpstreamTransport,
    private val writeResponsePacket: (ByteArray) -> Unit,
    private val onDomainObserved: (String, Int) -> Unit = { _, _ -> },
    private val onQueryForwarded: () -> Unit = {},
    private val onForwardingError: (String) -> Unit = {},
    private val timeoutMs: Int = BrowserMonitorConfig.UPSTREAM_TIMEOUT_MS,
    private val maxConcurrentQueries: Int = BrowserMonitorConfig.MAX_CONCURRENT_QUERIES
) {
    private val pendingQueries = ConcurrentHashMap<PendingDnsKey, Long>()
    private val concurrencyPermits = Semaphore(maxConcurrentQueries)
    private val tunWriteLock = Any()

    val pendingCount: Int
        get() = pendingQueries.size

    fun submitPacket(
        scope: CoroutineScope,
        rawPacket: ByteArray,
        length: Int = rawPacket.size
    ) {
        val parseResult = DnsPacketParser.parseQuery(
            rawPacket = rawPacket,
            length = length,
            expectedDestinationIp = expectedDestinationIp,
            allowedQueryTypes = DnsPacketParser.FORWARDABLE_QUERY_TYPES
        )

        val query = when (parseResult) {
            is DnsParseResult.Rejected -> return
            is DnsParseResult.Success -> parseResult.packet
        }

        if (!concurrencyPermits.tryAcquire()) {
            onForwardingError("Dropped DNS query: concurrent limit reached.")
            return
        }

        scope.launch {
            try {
                processParsedQuery(query)
            } finally {
                concurrencyPermits.release()
            }
        }
    }

    suspend fun processPacket(
        rawPacket: ByteArray,
        length: Int = rawPacket.size
    ): DnsProcessingStats {
        val parseResult = DnsPacketParser.parseQuery(
            rawPacket = rawPacket,
            length = length,
            expectedDestinationIp = expectedDestinationIp,
            allowedQueryTypes = DnsPacketParser.FORWARDABLE_QUERY_TYPES
        )

        val query = when (parseResult) {
            is DnsParseResult.Rejected -> {
                return DnsProcessingStats(accepted = false, rejectedReason = parseResult.reason)
            }
            is DnsParseResult.Success -> parseResult.packet
        }

        return processParsedQuery(query)
    }

    private suspend fun processParsedQuery(query: DnsQueryPacket): DnsProcessingStats {
        val key = PendingDnsKey.from(query)
        val startedAt = System.currentTimeMillis()
        pendingQueries[key] = startedAt

        val analyzed = if (query.isSupportedForThreatAnalysis) {
            try {
                onDomainObserved(query.domain, query.queryType)
                true
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }

        try {
            val resolvers = listOfNotNull(
                primaryResolver.takeIf { it.isNotBlank() },
                secondaryResolver?.takeIf { it.isNotBlank() && it != primaryResolver }
            )
            if (resolvers.isEmpty()) {
                onForwardingError("No upstream DNS resolver configured.")
                return DnsProcessingStats(
                    accepted = true,
                    domainAnalyzed = analyzed,
                    error = "No upstream DNS resolver configured."
                )
            }

            var lastError: String? = null
            for (resolver in resolvers) {
                onQueryForwarded()
                when (val outcome = upstreamTransport.forward(query.dnsPayload, resolver, timeoutMs)) {
                    is UpstreamDnsOutcome.Response -> {
                        if (!DnsPacketParser.validateUpstreamResponse(query, outcome.payload, outcome.length)) {
                            lastError = "Upstream response failed transaction ID or question validation."
                            continue
                        }
                        val reconstructed = DnsPacketBuilder.buildIpv4UdpResponsePacket(
                            query = query,
                            dnsResponsePayload = outcome.payload,
                            responseLength = outcome.length
                        )
                        if (reconstructed == null) {
                            lastError = "Failed to reconstruct IPv4/UDP DNS response packet."
                            continue
                        }
                        synchronized(tunWriteLock) {
                            writeResponsePacket(reconstructed)
                        }
                        return DnsProcessingStats(
                            accepted = true,
                            forwarded = true,
                            responseWritten = true,
                            domainAnalyzed = analyzed
                        )
                    }
                    is UpstreamDnsOutcome.Timeout -> {
                        lastError = "Upstream DNS timeout from $resolver."
                    }
                    is UpstreamDnsOutcome.Failure -> {
                        lastError = outcome.reason
                    }
                }
            }

            val errorMsg = lastError ?: "Upstream DNS forwarding failed."
            onForwardingError(errorMsg)
            return DnsProcessingStats(
                accepted = true,
                forwarded = true,
                responseWritten = false,
                domainAnalyzed = analyzed,
                error = errorMsg
            )
        } finally {
            pendingQueries.remove(key, startedAt)
        }
    }
}
