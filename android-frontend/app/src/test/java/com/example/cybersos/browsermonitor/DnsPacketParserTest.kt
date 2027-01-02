package com.example.cybersos.browsermonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsPacketParserTest {

    @Test
    fun parsesValidIpv4UdpDnsAQueryAndKeepsDomainOnly() {
        val packet = DnsTestPackets.buildIpv4UdpDnsQuery(
            domain = "accounts-google-security.example",
            txId = 0x1234,
            qType = BrowserMonitorConfig.DNS_TYPE_A,
            srcIp = "10.0.0.2",
            dstIp = "10.0.0.1",
            srcPort = 54321
        )

        val result = DnsPacketParser.parseQuery(
            rawPacket = packet,
            expectedDestinationIp = DnsPacketParser.parseIpv4Address("10.0.0.1")
        )

        assertTrue(result is DnsParseResult.Success)
        val parsed = (result as DnsParseResult.Success).packet
        assertEquals(0x1234, parsed.transactionId)
        assertEquals("accounts-google-security.example", parsed.domain)
        assertFalse(parsed.domain.contains("://"))
        assertEquals(BrowserMonitorConfig.DNS_TYPE_A, parsed.queryType)
        assertEquals(BrowserMonitorConfig.DNS_CLASS_IN, parsed.queryClass)
        assertEquals("10.0.0.2", parsed.sourceIpString)
        assertEquals("10.0.0.1", parsed.destinationIpString)
        assertEquals(54321, parsed.sourcePort)
        assertEquals(53, parsed.destinationPort)
        assertTrue(parsed.isSupportedForThreatAnalysis)
    }

    @Test
    fun parsesValidAaaaQuery() {
        val packet = DnsTestPackets.buildIpv4UdpDnsQuery(
            domain = "Example.COM",
            txId = 0xABCD,
            qType = BrowserMonitorConfig.DNS_TYPE_AAAA
        )

        val result = DnsPacketParser.parseQuery(packet)
        assertTrue(result is DnsParseResult.Success)
        val parsed = (result as DnsParseResult.Success).packet
        assertEquals("example.com", parsed.domain)
        assertEquals(BrowserMonitorConfig.DNS_TYPE_AAAA, parsed.queryType)
        assertTrue(parsed.isSupportedForThreatAnalysis)
    }

    @Test
    fun rejectsEmptyAndOversizedPackets() {
        assertEquals(
            DnsRejectReason.EMPTY_PACKET,
            (DnsPacketParser.parseQuery(ByteArray(0)) as DnsParseResult.Rejected).reason
        )
        val oversized = ByteArray(BrowserMonitorConfig.MAX_PACKET_SIZE_BYTES + 1)
        assertEquals(
            DnsRejectReason.OVERSIZED_PACKET,
            (DnsPacketParser.parseQuery(oversized) as DnsParseResult.Rejected).reason
        )
    }

    @Test
    fun rejectsInvalidIpv4VersionAndInvalidIhlAndFragmentedPacket() {
        val ipv6Like = DnsTestPackets.buildIpv4UdpDnsQuery("example.com")
        ipv6Like[0] = 0x60.toByte()
        assertEquals(
            DnsRejectReason.INVALID_IPV4_VERSION,
            (DnsPacketParser.parseQuery(ipv6Like) as DnsParseResult.Rejected).reason
        )

        val badIhl = DnsTestPackets.buildIpv4UdpDnsQuery("example.com")
        badIhl[0] = 0x43.toByte() // Version 4, IHL 3 (12 bytes < 20)
        assertEquals(
            DnsRejectReason.INVALID_IP_HEADER_LENGTH,
            (DnsPacketParser.parseQuery(badIhl) as DnsParseResult.Rejected).reason
        )

        val fragmented = DnsTestPackets.buildIpv4UdpDnsQuery("example.com")
        DnsPacketParser.writeUInt16(fragmented, 6, 0x2000) // MF flag set
        assertEquals(
            DnsRejectReason.FRAGMENTED_IPV4_PACKET,
            (DnsPacketParser.parseQuery(fragmented) as DnsParseResult.Rejected).reason
        )
    }

    @Test
    fun rejectsNonUdpAndNonDnsPortAndUnexpectedDestination() {
        val tcpPacket = DnsTestPackets.buildIpv4UdpDnsQuery("example.com")
        tcpPacket[9] = 6.toByte() // TCP
        assertEquals(
            DnsRejectReason.NOT_UDP,
            (DnsPacketParser.parseQuery(tcpPacket) as DnsParseResult.Rejected).reason
        )

        val wrongPort = DnsTestPackets.buildIpv4UdpDnsQuery("example.com", dstPort = 8080)
        assertEquals(
            DnsRejectReason.NOT_DNS_PORT,
            (DnsPacketParser.parseQuery(wrongPort) as DnsParseResult.Rejected).reason
        )

        val wrongDst = DnsTestPackets.buildIpv4UdpDnsQuery("example.com", dstIp = "8.8.8.8")
        assertEquals(
            DnsRejectReason.UNEXPECTED_DESTINATION_IP,
            (DnsPacketParser.parseQuery(
                wrongDst,
                expectedDestinationIp = DnsPacketParser.parseIpv4Address("10.0.0.1")
            ) as DnsParseResult.Rejected).reason
        )
    }

    @Test
    fun rejectsTruncatedDnsMessageAndMalformedPackets() {
        val valid = DnsTestPackets.buildIpv4UdpDnsQuery("example.com")
        val truncated = valid.copyOf(20 + 8 + 6)
        DnsPacketParser.writeUInt16(truncated, 2, truncated.size)
        DnsPacketParser.writeUInt16(truncated, 24, truncated.size - 20)
        assertEquals(
            DnsRejectReason.TRUNCATED_DNS_HEADER,
            (DnsPacketParser.parseQuery(truncated) as DnsParseResult.Rejected).reason
        )

        val truncatedPayload = valid.copyOf(valid.size - 3)
        assertEquals(
            DnsRejectReason.TRUNCATED_IP_HEADER,
            (DnsPacketParser.parseQuery(truncatedPayload) as DnsParseResult.Rejected).reason
        )

        val badUdpLen = valid.copyOf()
        DnsPacketParser.writeUInt16(badUdpLen, 24, 4) // UDP length < 8
        assertEquals(
            DnsRejectReason.INVALID_UDP_LENGTH,
            (DnsPacketParser.parseQuery(badUdpLen) as DnsParseResult.Rejected).reason
        )
    }

    @Test
    fun rejectsDnsResponsePacketAsQuery() {
        val response = DnsTestPackets.buildIpv4UdpDnsQuery("example.com", flags = 0x8180)
        assertEquals(
            DnsRejectReason.NOT_A_QUERY,
            (DnsPacketParser.parseQuery(response) as DnsParseResult.Rejected).reason
        )
    }

    @Test
    fun rejectsMultipleQuestionsAndUnsupportedQueryTypes() {
        val multiQ = DnsTestPackets.buildIpv4UdpDnsQuery("example.com", qdCount = 2)
        assertEquals(
            DnsRejectReason.MULTIPLE_QUESTIONS,
            (DnsPacketParser.parseQuery(multiQ) as DnsParseResult.Rejected).reason
        )

        val txtQuery = DnsTestPackets.buildIpv4UdpDnsQuery("example.com", qType = 16)
        assertEquals(
            DnsRejectReason.UNSUPPORTED_QUERY_TYPE,
            (DnsPacketParser.parseQuery(txtQuery) as DnsParseResult.Rejected).reason
        )

        val httpsQuery = DnsTestPackets.buildIpv4UdpDnsQuery(
            "example.com",
            qType = BrowserMonitorConfig.DNS_TYPE_HTTPS
        )
        assertEquals(
            DnsRejectReason.UNSUPPORTED_QUERY_TYPE,
            (DnsPacketParser.parseQuery(httpsQuery) as DnsParseResult.Rejected).reason
        )
        val allowedForward = DnsPacketParser.parseQuery(
            httpsQuery,
            allowedQueryTypes = DnsPacketParser.FORWARDABLE_QUERY_TYPES
        )
        assertTrue(allowedForward is DnsParseResult.Success)
        assertFalse((allowedForward as DnsParseResult.Success).packet.isSupportedForThreatAnalysis)
    }

    @Test
    fun rejectsInvalidDnsLabels() {
        // Invalid space character inside label
        val badCharDns = byteArrayOf(
            0x01, 0x02, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x03, 'a'.code.toByte(), ' '.code.toByte(), 'b'.code.toByte(),
            0x03, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0x00, 0x00, 0x01, 0x00, 0x01
        )
        val badPacket = DnsTestPackets.wrapIpv4Udp(badCharDns)
        assertEquals(
            DnsRejectReason.INVALID_DNS_LABEL,
            (DnsPacketParser.parseQuery(badPacket) as DnsParseResult.Rejected).reason
        )

        // Label length > 63 (reserved bit pattern 01xxxxxx)
        val oversizedLabel = byteArrayOf(
            0x01, 0x02, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x45, 'a'.code.toByte(), 0x00, 0x00, 0x01, 0x00, 0x01
        )
        val badLenPacket = DnsTestPackets.wrapIpv4Udp(oversizedLabel)
        assertEquals(
            DnsRejectReason.INVALID_DNS_LABEL,
            (DnsPacketParser.parseQuery(badLenPacket) as DnsParseResult.Rejected).reason
        )
    }

    @Test
    fun handlesValidCompressionPointerAndRejectsLoop() {
        // Domain "www.example.com" stored at offset 12, second name at offset 29 points to offset 16 ("example.com")
        val dns = ByteArray(33)
        DnsPacketParser.writeUInt16(dns, 0, 0x0102)
        DnsPacketParser.writeUInt16(dns, 2, 0x0100)
        DnsPacketParser.writeUInt16(dns, 4, 1)
        val firstName = byteArrayOf(
            3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
            7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
            'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0
        )
        System.arraycopy(firstName, 0, dns, 12, firstName.size)
        // Pointer at 29: "sub" + pointer to offset 16 (example.com)
        dns[29] = 1
        dns[30] = 'a'.code.toByte()
        dns[31] = 0xC0.toByte()
        dns[32] = 16.toByte()

        val nameResult = DnsPacketParser.parseDomainName(dns, dns.size, 29)
        assertTrue(nameResult is DnsPacketParser.NameParseResult.Ok)
        assertEquals("a.example.com", (nameResult as DnsPacketParser.NameParseResult.Ok).name)
        assertEquals(33, nameResult.nextOffset)

        // Compression loop: pointer at offset 12 points to offset 12 (self) and mutual loop 12 -> 14 -> 12
        val loopDns = ByteArray(20)
        loopDns[12] = 0xC0.toByte()
        loopDns[13] = 14.toByte()
        loopDns[14] = 0xC0.toByte()
        loopDns[15] = 12.toByte()
        val loopResult = DnsPacketParser.parseDomainName(loopDns, loopDns.size, 12)
        assertTrue(loopResult is DnsPacketParser.NameParseResult.Error)
        assertEquals(
            DnsRejectReason.COMPRESSION_LOOP,
            (loopResult as DnsPacketParser.NameParseResult.Error).reason
        )
    }

    @Test
    fun buildsValidResponsePacketWithCorrectChecksums() {
        val rawQuery = DnsTestPackets.buildIpv4UdpDnsQuery(
            domain = "example.com",
            txId = 0x4567,
            srcIp = "10.0.0.2",
            dstIp = "10.0.0.1",
            srcPort = 49152
        )
        val query = (DnsPacketParser.parseQuery(rawQuery) as DnsParseResult.Success).packet
        val dnsResponse = DnsTestPackets.buildDnsResponsePayload(
            txId = 0x4567,
            domain = "example.com",
            qType = BrowserMonitorConfig.DNS_TYPE_A,
            answerIp = "93.184.216.34"
        )

        assertTrue(DnsPacketParser.validateUpstreamResponse(query, dnsResponse))
        val responsePacket = DnsPacketBuilder.buildIpv4UdpResponsePacket(query, dnsResponse)
        assertNotNull(responsePacket)
        responsePacket!!

        // Verify IPv4 header checksum validates to 0
        assertEquals(0, DnsPacketBuilder.computeIpv4HeaderChecksum(responsePacket, 0, 20))
        // Verify swapped endpoints
        assertEquals("10.0.0.1", DnsPacketParser.formatIpv4(responsePacket.copyOfRange(12, 16)))
        assertEquals("10.0.0.2", DnsPacketParser.formatIpv4(responsePacket.copyOfRange(16, 20)))
        assertEquals(53, DnsPacketParser.readUInt16(responsePacket, 20))
        assertEquals(49152, DnsPacketParser.readUInt16(responsePacket, 22))
        // Verify IPv4 total length & UDP length
        assertEquals(responsePacket.size, DnsPacketParser.readUInt16(responsePacket, 2))
        assertEquals(responsePacket.size - 20, DnsPacketParser.readUInt16(responsePacket, 24))
        // Verify UDP pseudo-header checksum verifies cleanly (ones-complement sum == 0 or 0xFFFF)
        val verifyUdp = DnsPacketBuilder.computeUdpChecksumIpv4(
            packet = responsePacket,
            srcIpOffset = 12,
            dstIpOffset = 16,
            udpOffset = 20,
            udpLength = responsePacket.size - 20
        )
        assertEquals(0xFFFF, verifyUdp)
    }

    @Test
    fun responseValidationRejectsTxIdMismatchAndQuestionMismatch() {
        val rawQuery = DnsTestPackets.buildIpv4UdpDnsQuery("example.com", txId = 0x1111)
        val query = (DnsPacketParser.parseQuery(rawQuery) as DnsParseResult.Success).packet

        val wrongTxId = DnsTestPackets.buildDnsResponsePayload(0x2222, "example.com")
        assertFalse(DnsPacketParser.validateUpstreamResponse(query, wrongTxId))

        val wrongDomain = DnsTestPackets.buildDnsResponsePayload(0x1111, "other.com")
        assertFalse(DnsPacketParser.validateUpstreamResponse(query, wrongDomain))

        val wrongType = DnsTestPackets.buildDnsResponsePayload(0x1111, "example.com", qType = 28)
        assertFalse(DnsPacketParser.validateUpstreamResponse(query, wrongType))
    }
}

object DnsTestPackets {
    fun encodeDomain(domain: String): ByteArray {
        val out = mutableListOf<Byte>()
        domain.split('.').forEach { label ->
            out.add(label.length.toByte())
            label.forEach { out.add(it.code.toByte()) }
        }
        out.add(0)
        return out.toByteArray()
    }

    fun buildDnsQueryPayload(
        domain: String,
        txId: Int = 0x1234,
        qType: Int = BrowserMonitorConfig.DNS_TYPE_A,
        qClass: Int = BrowserMonitorConfig.DNS_CLASS_IN,
        flags: Int = 0x0100,
        qdCount: Int = 1
    ): ByteArray {
        val nameBytes = encodeDomain(domain)
        val payload = ByteArray(12 + nameBytes.size + 4)
        DnsPacketParser.writeUInt16(payload, 0, txId)
        DnsPacketParser.writeUInt16(payload, 2, flags)
        DnsPacketParser.writeUInt16(payload, 4, qdCount)
        System.arraycopy(nameBytes, 0, payload, 12, nameBytes.size)
        val tail = 12 + nameBytes.size
        DnsPacketParser.writeUInt16(payload, tail, qType)
        DnsPacketParser.writeUInt16(payload, tail + 2, qClass)
        return payload
    }

    fun buildDnsResponsePayload(
        txId: Int,
        domain: String,
        qType: Int = BrowserMonitorConfig.DNS_TYPE_A,
        qClass: Int = BrowserMonitorConfig.DNS_CLASS_IN,
        answerIp: String = "93.184.216.34"
    ): ByteArray {
        val nameBytes = encodeDomain(domain)
        val ipBytes = DnsPacketParser.parseIpv4Address(answerIp)!!
        val payload = ByteArray(12 + nameBytes.size + 4 + 16)
        DnsPacketParser.writeUInt16(payload, 0, txId)
        DnsPacketParser.writeUInt16(payload, 2, 0x8180) // QR=1, RD=1, RA=1
        DnsPacketParser.writeUInt16(payload, 4, 1) // QDCOUNT=1
        DnsPacketParser.writeUInt16(payload, 6, 1) // ANCOUNT=1
        System.arraycopy(nameBytes, 0, payload, 12, nameBytes.size)
        var offset = 12 + nameBytes.size
        DnsPacketParser.writeUInt16(payload, offset, qType)
        DnsPacketParser.writeUInt16(payload, offset + 2, qClass)
        offset += 4
        // Answer section using compression pointer to offset 12
        payload[offset] = 0xC0.toByte()
        payload[offset + 1] = 12.toByte()
        DnsPacketParser.writeUInt16(payload, offset + 2, qType)
        DnsPacketParser.writeUInt16(payload, offset + 4, qClass)
        // TTL = 60
        payload[offset + 9] = 60.toByte()
        DnsPacketParser.writeUInt16(payload, offset + 10, 4)
        System.arraycopy(ipBytes, 0, payload, offset + 12, 4)
        return payload
    }

    fun wrapIpv4Udp(
        dnsPayload: ByteArray,
        srcIp: String = "10.0.0.2",
        dstIp: String = "10.0.0.1",
        srcPort: Int = 51000,
        dstPort: Int = 53
    ): ByteArray {
        val udpLen = 8 + dnsPayload.size
        val totalLen = 20 + udpLen
        val packet = ByteArray(totalLen)
        packet[0] = 0x45.toByte()
        DnsPacketParser.writeUInt16(packet, 2, totalLen)
        packet[8] = 64.toByte()
        packet[9] = 17.toByte()
        System.arraycopy(DnsPacketParser.parseIpv4Address(srcIp)!!, 0, packet, 12, 4)
        System.arraycopy(DnsPacketParser.parseIpv4Address(dstIp)!!, 0, packet, 16, 4)
        DnsPacketParser.writeUInt16(packet, 10, DnsPacketBuilder.computeIpv4HeaderChecksum(packet, 0, 20))
        DnsPacketParser.writeUInt16(packet, 20, srcPort)
        DnsPacketParser.writeUInt16(packet, 22, dstPort)
        DnsPacketParser.writeUInt16(packet, 24, udpLen)
        System.arraycopy(dnsPayload, 0, packet, 28, dnsPayload.size)
        return packet
    }

    fun buildIpv4UdpDnsQuery(
        domain: String,
        txId: Int = 0x1234,
        qType: Int = BrowserMonitorConfig.DNS_TYPE_A,
        srcIp: String = "10.0.0.2",
        dstIp: String = "10.0.0.1",
        srcPort: Int = 51000,
        dstPort: Int = 53,
        flags: Int = 0x0100,
        qdCount: Int = 1
    ): ByteArray {
        val dns = buildDnsQueryPayload(domain, txId, qType, flags = flags, qdCount = qdCount)
        return wrapIpv4Udp(dns, srcIp, dstIp, srcPort, dstPort)
    }
}
