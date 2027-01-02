package com.example.cybersos.browsermonitor

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramSocket
import java.util.Collections

class DnsQueryProcessorTest {

    @Test
    fun successfulForwardingWritesReconstructedResponseAndAnalyzesDomain() = runBlocking {
        val written = mutableListOf<ByteArray>()
        val observedDomains = mutableListOf<String>()
        val processor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = "8.8.8.8",
            upstreamTransport = { _, _, _ ->
                UpstreamDnsOutcome.Response(
                    DnsTestPackets.buildDnsResponsePayload(0x1010, "example.com")
                )
            },
            writeResponsePacket = { written.add(it) },
            onDomainObserved = { domain, _ -> observedDomains.add(domain) }
        )

        val query = DnsTestPackets.buildIpv4UdpDnsQuery("example.com", txId = 0x1010, srcPort = 40001)
        val stats = processor.processPacket(query)

        assertTrue(stats.accepted)
        assertTrue(stats.forwarded)
        assertTrue(stats.responseWritten)
        assertTrue(stats.domainAnalyzed)
        assertEquals(listOf("example.com"), observedDomains)
        assertEquals(1, written.size)
        assertEquals(40001, DnsPacketParser.readUInt16(written.first(), 22))
        assertEquals(0, processor.pendingCount)
    }

    @Test
    fun primaryTimeoutFallsBackToSecondaryResolver() = runBlocking {
        val resolversTried = mutableListOf<String>()
        val written = mutableListOf<ByteArray>()
        val processor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = "8.8.8.8",
            upstreamTransport = { _, resolver, _ ->
                resolversTried.add(resolver)
                if (resolver == "1.1.1.1") {
                    UpstreamDnsOutcome.Timeout
                } else {
                    UpstreamDnsOutcome.Response(
                        DnsTestPackets.buildDnsResponsePayload(0x2020, "example.org")
                    )
                }
            },
            writeResponsePacket = { written.add(it) }
        )

        val stats = processor.processPacket(
            DnsTestPackets.buildIpv4UdpDnsQuery("example.org", txId = 0x2020)
        )

        assertEquals(listOf("1.1.1.1", "8.8.8.8"), resolversTried)
        assertTrue(stats.responseWritten)
        assertEquals(1, written.size)
        assertEquals(0, processor.pendingCount)
    }

    @Test
    fun timeoutOnAllResolversFailsSafelyWithoutWritingFakeResponse() = runBlocking {
        val written = mutableListOf<ByteArray>()
        val errors = mutableListOf<String>()
        val processor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = null,
            upstreamTransport = { _, _, _ -> UpstreamDnsOutcome.Timeout },
            writeResponsePacket = { written.add(it) },
            onForwardingError = { errors.add(it) }
        )

        val stats = processor.processPacket(
            DnsTestPackets.buildIpv4UdpDnsQuery("slow.example", txId = 0x3030)
        )

        assertTrue(stats.accepted)
        assertFalse(stats.responseWritten)
        assertTrue(written.isEmpty())
        assertEquals(1, errors.size)
        assertEquals(0, processor.pendingCount)
    }

    @Test
    fun invalidMismatchedUpstreamResponsesAreRejected() = runBlocking {
        val written = mutableListOf<ByteArray>()
        val txMismatchProcessor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = null,
            upstreamTransport = { _, _, _ ->
                UpstreamDnsOutcome.Response(
                    DnsTestPackets.buildDnsResponsePayload(0x9999, "example.com")
                )
            },
            writeResponsePacket = { written.add(it) }
        )
        val txStats = txMismatchProcessor.processPacket(
            DnsTestPackets.buildIpv4UdpDnsQuery("example.com", txId = 0x4040)
        )
        assertFalse(txStats.responseWritten)
        assertTrue(written.isEmpty())

        val questionMismatchProcessor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = null,
            upstreamTransport = { _, _, _ ->
                UpstreamDnsOutcome.Response(
                    DnsTestPackets.buildDnsResponsePayload(0x4040, "evil.example")
                )
            },
            writeResponsePacket = { written.add(it) }
        )
        val qStats = questionMismatchProcessor.processPacket(
            DnsTestPackets.buildIpv4UdpDnsQuery("example.com", txId = 0x4040)
        )
        assertFalse(qStats.responseWritten)
        assertTrue(written.isEmpty())

        val malformedProcessor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = null,
            upstreamTransport = { _, _, _ -> UpstreamDnsOutcome.Response(byteArrayOf(1, 2, 3)) },
            writeResponsePacket = { written.add(it) }
        )
        val mStats = malformedProcessor.processPacket(
            DnsTestPackets.buildIpv4UdpDnsQuery("example.com", txId = 0x4040)
        )
        assertFalse(mStats.responseWritten)
        assertTrue(written.isEmpty())
    }

    @Test
    fun concurrentQueriesWithCollidingTxIdDoNotMixResponses() = runBlocking {
        val written = Collections.synchronizedList(mutableListOf<ByteArray>())
        val processor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = null,
            upstreamTransport = { payload, _, _ ->
                val txId = DnsPacketParser.readUInt16(payload, 0)
                val q = (DnsPacketParser.parseQuestion(payload, payload.size, 12)
                    as DnsPacketParser.QuestionParseResult.Ok).question
                // Reverse latency so second query finishes first
                if (q.domain == "first.example") delay(40) else delay(5)
                UpstreamDnsOutcome.Response(
                    DnsTestPackets.buildDnsResponsePayload(txId, q.domain)
                )
            },
            writeResponsePacket = { written.add(it) }
        )

        val packet1 = DnsTestPackets.buildIpv4UdpDnsQuery("first.example", txId = 0x5555, srcPort = 41001)
        val packet2 = DnsTestPackets.buildIpv4UdpDnsQuery("second.example", txId = 0x5555, srcPort = 41002)

        val job1 = async { processor.processPacket(packet1) }
        val job2 = async { processor.processPacket(packet2) }
        assertTrue(job1.await().responseWritten)
        assertTrue(job2.await().responseWritten)
        assertEquals(2, written.size)
        assertEquals(0, processor.pendingCount)

        // Verify each destination port received its matching domain response
        val portToDomain = written.associate { resp ->
            val dstPort = DnsPacketParser.readUInt16(resp, 22)
            val q = (DnsPacketParser.parseQuestion(resp, resp.size, 28 + 12)
                as DnsPacketParser.QuestionParseResult.Ok).question
            dstPort to q.domain
        }
        assertEquals("first.example", portToDomain[41001])
        assertEquals("second.example", portToDomain[41002])
    }

    @Test
    fun httpsQueryIsForwardedWithoutTriggeringDomainThreatAnalysis() = runBlocking {
        val observed = mutableListOf<String>()
        val written = mutableListOf<ByteArray>()
        val processor = DnsQueryProcessor(
            primaryResolver = "1.1.1.1",
            secondaryResolver = null,
            upstreamTransport = { _, _, _ ->
                UpstreamDnsOutcome.Response(
                    DnsTestPackets.buildDnsResponsePayload(
                        txId = 0x7777,
                        domain = "example.com",
                        qType = BrowserMonitorConfig.DNS_TYPE_HTTPS
                    )
                )
            },
            writeResponsePacket = { written.add(it) },
            onDomainObserved = { d, _ -> observed.add(d) }
        )

        val stats = processor.processPacket(
            DnsTestPackets.buildIpv4UdpDnsQuery(
                domain = "example.com",
                txId = 0x7777,
                qType = BrowserMonitorConfig.DNS_TYPE_HTTPS
            )
        )
        assertTrue(stats.responseWritten)
        assertFalse(stats.domainAnalyzed)
        assertTrue(observed.isEmpty())
    }

    @Test
    fun protectedTransportFailsWhenSocketCannotBeProtected() = runBlocking {
        var protectCalled = false
        val transport = ProtectedUdpDnsTransport(
            protectSocket = {
                protectCalled = true
                false
            },
            socketFactory = { DatagramSocket() }
        )

        val outcome = transport.forward(
            dnsPayload = DnsTestPackets.buildDnsQueryPayload("example.com"),
            resolverIp = "1.1.1.1",
            timeoutMs = 500
        )

        assertTrue(protectCalled)
        assertTrue(outcome is UpstreamDnsOutcome.Failure)
    }
}
