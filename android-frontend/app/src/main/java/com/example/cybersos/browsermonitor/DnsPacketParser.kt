package com.example.cybersos.browsermonitor

import java.util.Locale

enum class DnsRejectReason {
    EMPTY_PACKET,
    OVERSIZED_PACKET,
    INVALID_IPV4_VERSION,
    INVALID_IP_HEADER_LENGTH,
    TRUNCATED_IP_HEADER,
    FRAGMENTED_IPV4_PACKET,
    NOT_UDP,
    UNEXPECTED_DESTINATION_IP,
    TRUNCATED_UDP_HEADER,
    INVALID_UDP_LENGTH,
    NOT_DNS_PORT,
    TRUNCATED_DNS_HEADER,
    NOT_A_QUERY,
    UNSUPPORTED_OPCODE,
    NO_QUESTIONS,
    MULTIPLE_QUESTIONS,
    TRUNCATED_DNS_QUESTION,
    INVALID_DNS_LABEL,
    COMPRESSION_LOOP,
    INVALID_COMPRESSION_POINTER,
    DOMAIN_TOO_LONG,
    UNSUPPORTED_QUERY_TYPE,
    UNSUPPORTED_QUERY_CLASS
}

data class DnsQuestion(
    val domain: String,
    val queryType: Int,
    val queryClass: Int,
    val nextOffset: Int
)

data class DnsQueryPacket(
    val sourceIp: ByteArray,
    val destinationIp: ByteArray,
    val sourcePort: Int,
    val destinationPort: Int,
    val ipHeaderLength: Int,
    val transactionId: Int,
    val domain: String,
    val queryType: Int,
    val queryClass: Int,
    val dnsPayload: ByteArray
) {
    val isSupportedForThreatAnalysis: Boolean
        get() = queryClass == BrowserMonitorConfig.DNS_CLASS_IN &&
            (queryType == BrowserMonitorConfig.DNS_TYPE_A ||
                queryType == BrowserMonitorConfig.DNS_TYPE_AAAA)

    val sourceIpString: String
        get() = DnsPacketParser.formatIpv4(sourceIp)

    val destinationIpString: String
        get() = DnsPacketParser.formatIpv4(destinationIp)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DnsQueryPacket) return false
        return sourceIp.contentEquals(other.sourceIp) &&
            destinationIp.contentEquals(other.destinationIp) &&
            sourcePort == other.sourcePort &&
            destinationPort == other.destinationPort &&
            ipHeaderLength == other.ipHeaderLength &&
            transactionId == other.transactionId &&
            domain == other.domain &&
            queryType == other.queryType &&
            queryClass == other.queryClass &&
            dnsPayload.contentEquals(other.dnsPayload)
    }

    override fun hashCode(): Int {
        var result = sourceIp.contentHashCode()
        result = 31 * result + destinationIp.contentHashCode()
        result = 31 * result + sourcePort
        result = 31 * result + destinationPort
        result = 31 * result + ipHeaderLength
        result = 31 * result + transactionId
        result = 31 * result + domain.hashCode()
        result = 31 * result + queryType
        result = 31 * result + queryClass
        result = 31 * result + dnsPayload.contentHashCode()
        return result
    }
}

sealed class DnsParseResult {
    data class Success(val packet: DnsQueryPacket) : DnsParseResult()
    data class Rejected(val reason: DnsRejectReason, val detail: String = reason.name) : DnsParseResult()
}

/**
 * Robust parser for IPv4 UDP DNS query packets observed on the TUN interface.
 *
 * Supported for threat analysis:
 * - IPv4 (non-fragmented)
 * - UDP port 53
 * - Standard DNS queries (QR=0, OPCODE=0, QDCOUNT=1)
 * - Class IN, Type A (1) and Type AAAA (28)
 *
 * Note: [parseQuery] accepts an optional [allowedQueryTypes] set so forwarding can optionally
 * pass through non-analyzed query types (e.g. HTTPS/SVCB) without stalling modern browsers,
 * while default parsing strictly accepts A and AAAA only.
 *
 * Domains are always returned as normalized domain names without fabricating URL schemes.
 */
object DnsPacketParser {
    private const val MIN_IPV4_HEADER_BYTES = 20
    private const val UDP_HEADER_BYTES = 8
    private const val DNS_HEADER_BYTES = 12
    private const val IPV4_PROTOCOL_UDP = 17
    private const val MAX_DOMAIN_LENGTH = 253
    private const val MAX_LABEL_LENGTH = 63
    private const val MAX_POINTER_JUMPS = 16

    val ANALYZABLE_QUERY_TYPES: Set<Int> = setOf(
        BrowserMonitorConfig.DNS_TYPE_A,
        BrowserMonitorConfig.DNS_TYPE_AAAA
    )

    val FORWARDABLE_QUERY_TYPES: Set<Int> = setOf(
        BrowserMonitorConfig.DNS_TYPE_A,
        BrowserMonitorConfig.DNS_TYPE_AAAA,
        BrowserMonitorConfig.DNS_TYPE_HTTPS,
        BrowserMonitorConfig.DNS_TYPE_SVCB
    )

    fun parseQuery(
        rawPacket: ByteArray,
        length: Int = rawPacket.size,
        expectedDestinationIp: ByteArray? = null,
        allowedQueryTypes: Set<Int> = ANALYZABLE_QUERY_TYPES
    ): DnsParseResult {
        if (length <= 0 || rawPacket.isEmpty()) {
            return DnsParseResult.Rejected(DnsRejectReason.EMPTY_PACKET)
        }
        if (length > rawPacket.size || length > BrowserMonitorConfig.MAX_PACKET_SIZE_BYTES) {
            return DnsParseResult.Rejected(DnsRejectReason.OVERSIZED_PACKET)
        }
        if (length < MIN_IPV4_HEADER_BYTES) {
            return DnsParseResult.Rejected(DnsRejectReason.TRUNCATED_IP_HEADER)
        }

        val versionAndIhl = rawPacket[0].toInt() and 0xFF
        val version = versionAndIhl ushr 4
        if (version != 4) {
            return DnsParseResult.Rejected(DnsRejectReason.INVALID_IPV4_VERSION, "IP version $version")
        }

        val ihlWords = versionAndIhl and 0x0F
        val ipHeaderLength = ihlWords * 4
        if (ipHeaderLength < MIN_IPV4_HEADER_BYTES) {
            return DnsParseResult.Rejected(DnsRejectReason.INVALID_IP_HEADER_LENGTH, "IHL=$ipHeaderLength")
        }
        if (length < ipHeaderLength) {
            return DnsParseResult.Rejected(DnsRejectReason.TRUNCATED_IP_HEADER)
        }

        val ipTotalLength = readUInt16(rawPacket, 2)
        if (ipTotalLength < ipHeaderLength + UDP_HEADER_BYTES || ipTotalLength > length) {
            return DnsParseResult.Rejected(DnsRejectReason.TRUNCATED_IP_HEADER, "totalLength=$ipTotalLength")
        }

        val flagsAndFragment = readUInt16(rawPacket, 6)
        val moreFragments = (flagsAndFragment and 0x2000) != 0
        val fragmentOffset = flagsAndFragment and 0x1FFF
        if (moreFragments || fragmentOffset != 0) {
            return DnsParseResult.Rejected(DnsRejectReason.FRAGMENTED_IPV4_PACKET)
        }

        val protocol = rawPacket[9].toInt() and 0xFF
        if (protocol != IPV4_PROTOCOL_UDP) {
            return DnsParseResult.Rejected(DnsRejectReason.NOT_UDP, "protocol=$protocol")
        }

        val srcIp = rawPacket.copyOfRange(12, 16)
        val dstIp = rawPacket.copyOfRange(16, 20)
        if (expectedDestinationIp != null && !dstIp.contentEquals(expectedDestinationIp)) {
            return DnsParseResult.Rejected(
                DnsRejectReason.UNEXPECTED_DESTINATION_IP,
                formatIpv4(dstIp)
            )
        }

        val udpOffset = ipHeaderLength
        if (ipTotalLength < udpOffset + UDP_HEADER_BYTES) {
            return DnsParseResult.Rejected(DnsRejectReason.TRUNCATED_UDP_HEADER)
        }

        val srcPort = readUInt16(rawPacket, udpOffset)
        val dstPort = readUInt16(rawPacket, udpOffset + 2)
        val udpLength = readUInt16(rawPacket, udpOffset + 4)

        if (udpLength < UDP_HEADER_BYTES || udpOffset + udpLength > ipTotalLength) {
            return DnsParseResult.Rejected(DnsRejectReason.INVALID_UDP_LENGTH, "udpLength=$udpLength")
        }
        if (dstPort != BrowserMonitorConfig.DNS_PORT) {
            return DnsParseResult.Rejected(DnsRejectReason.NOT_DNS_PORT, "dstPort=$dstPort")
        }

        val dnsOffset = udpOffset + UDP_HEADER_BYTES
        val dnsLength = udpLength - UDP_HEADER_BYTES
        if (dnsLength < DNS_HEADER_BYTES) {
            return DnsParseResult.Rejected(DnsRejectReason.TRUNCATED_DNS_HEADER, "dnsLength=$dnsLength")
        }
        if (dnsLength > BrowserMonitorConfig.MAX_DNS_PAYLOAD_BYTES) {
            return DnsParseResult.Rejected(DnsRejectReason.OVERSIZED_PACKET, "dnsLength=$dnsLength")
        }

        val dnsPayload = rawPacket.copyOfRange(dnsOffset, dnsOffset + dnsLength)
        return parseDnsQueryPayload(
            dnsPayload = dnsPayload,
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = srcPort,
            dstPort = dstPort,
            ipHeaderLength = ipHeaderLength,
            allowedQueryTypes = allowedQueryTypes
        )
    }

    internal fun parseDnsQueryPayload(
        dnsPayload: ByteArray,
        srcIp: ByteArray = ByteArray(4),
        dstIp: ByteArray = ByteArray(4),
        srcPort: Int = 0,
        dstPort: Int = BrowserMonitorConfig.DNS_PORT,
        ipHeaderLength: Int = MIN_IPV4_HEADER_BYTES,
        allowedQueryTypes: Set<Int> = ANALYZABLE_QUERY_TYPES
    ): DnsParseResult {
        if (dnsPayload.size < DNS_HEADER_BYTES) {
            return DnsParseResult.Rejected(DnsRejectReason.TRUNCATED_DNS_HEADER)
        }

        val transactionId = readUInt16(dnsPayload, 0)
        val flags = readUInt16(dnsPayload, 2)
        val isResponse = (flags and 0x8000) != 0
        if (isResponse) {
            return DnsParseResult.Rejected(DnsRejectReason.NOT_A_QUERY)
        }

        val opcode = (flags ushr 11) and 0x0F
        if (opcode != 0) {
            return DnsParseResult.Rejected(DnsRejectReason.UNSUPPORTED_OPCODE, "opcode=$opcode")
        }

        val qdCount = readUInt16(dnsPayload, 4)
        if (qdCount == 0) {
            return DnsParseResult.Rejected(DnsRejectReason.NO_QUESTIONS)
        }
        if (qdCount != 1) {
            return DnsParseResult.Rejected(DnsRejectReason.MULTIPLE_QUESTIONS, "qdCount=$qdCount")
        }

        val question = when (val parsed = parseQuestion(dnsPayload, dnsPayload.size, DNS_HEADER_BYTES)) {
            is QuestionParseResult.Error -> return DnsParseResult.Rejected(parsed.reason, parsed.detail)
            is QuestionParseResult.Ok -> parsed.question
        }

        if (question.queryClass != BrowserMonitorConfig.DNS_CLASS_IN) {
            return DnsParseResult.Rejected(
                DnsRejectReason.UNSUPPORTED_QUERY_CLASS,
                "qclass=${question.queryClass}"
            )
        }
        if (question.queryType !in allowedQueryTypes) {
            return DnsParseResult.Rejected(
                DnsRejectReason.UNSUPPORTED_QUERY_TYPE,
                "qtype=${question.queryType}"
            )
        }

        return DnsParseResult.Success(
            DnsQueryPacket(
                sourceIp = srcIp,
                destinationIp = dstIp,
                sourcePort = srcPort,
                destinationPort = dstPort,
                ipHeaderLength = ipHeaderLength,
                transactionId = transactionId,
                domain = question.domain,
                queryType = question.queryType,
                queryClass = question.queryClass,
                dnsPayload = dnsPayload
            )
        )
    }

    sealed class QuestionParseResult {
        data class Ok(val question: DnsQuestion) : QuestionParseResult()
        data class Error(val reason: DnsRejectReason, val detail: String = reason.name) : QuestionParseResult()
    }

    fun parseQuestion(dnsPayload: ByteArray, dnsLength: Int, startOffset: Int): QuestionParseResult {
        val nameResult = parseDomainName(dnsPayload, dnsLength, startOffset)
        val (domain, afterNameOffset) = when (nameResult) {
            is NameParseResult.Error -> return QuestionParseResult.Error(nameResult.reason, nameResult.detail)
            is NameParseResult.Ok -> nameResult.name to nameResult.nextOffset
        }

        if (domain.isEmpty()) {
            return QuestionParseResult.Error(DnsRejectReason.INVALID_DNS_LABEL, "empty domain name")
        }
        if (afterNameOffset + 4 > dnsLength) {
            return QuestionParseResult.Error(DnsRejectReason.TRUNCATED_DNS_QUESTION)
        }

        val qType = readUInt16(dnsPayload, afterNameOffset)
        val qClass = readUInt16(dnsPayload, afterNameOffset + 2)
        return QuestionParseResult.Ok(
            DnsQuestion(
                domain = domain,
                queryType = qType,
                queryClass = qClass,
                nextOffset = afterNameOffset + 4
            )
        )
    }

    sealed class NameParseResult {
        data class Ok(val name: String, val nextOffset: Int) : NameParseResult()
        data class Error(val reason: DnsRejectReason, val detail: String = reason.name) : NameParseResult()
    }

    /**
     * Parses a DNS domain name starting at [startOffset], safely handling RFC 1035 compression
     * pointers with cycle detection and strict bounds checks.
     */
    fun parseDomainName(buffer: ByteArray, length: Int, startOffset: Int): NameParseResult {
        if (startOffset < 0 || startOffset >= length || length > buffer.size) {
            return NameParseResult.Error(DnsRejectReason.TRUNCATED_DNS_QUESTION)
        }

        val labels = mutableListOf<String>()
        val visitedPointers = mutableSetOf<Int>()
        var offset = startOffset
        var nextOffsetAfterName = -1
        var jumped = false
        var jumps = 0
        var totalLength = 0

        while (true) {
            if (offset < 0 || offset >= length) {
                return NameParseResult.Error(DnsRejectReason.TRUNCATED_DNS_QUESTION)
            }

            val labelLen = buffer[offset].toInt() and 0xFF
            if (labelLen == 0) {
                if (!jumped) {
                    nextOffsetAfterName = offset + 1
                }
                break
            }

            val typeBits = labelLen and 0xC0
            if (typeBits == 0xC0) {
                if (offset + 1 >= length) {
                    return NameParseResult.Error(DnsRejectReason.INVALID_COMPRESSION_POINTER)
                }
                if (!jumped) {
                    nextOffsetAfterName = offset + 2
                    jumped = true
                }
                val pointer = ((labelLen and 0x3F) shl 8) or (buffer[offset + 1].toInt() and 0xFF)
                if (pointer >= length || pointer == offset) {
                    return NameParseResult.Error(
                        DnsRejectReason.INVALID_COMPRESSION_POINTER,
                        "pointer=$pointer"
                    )
                }
                if (!visitedPointers.add(pointer) || ++jumps > MAX_POINTER_JUMPS) {
                    return NameParseResult.Error(DnsRejectReason.COMPRESSION_LOOP)
                }
                offset = pointer
                continue
            }

            // Reserved label types (01 or 10) are invalid in standard DNS queries
            if (typeBits != 0) {
                return NameParseResult.Error(
                    DnsRejectReason.INVALID_DNS_LABEL,
                    "reserved label bits=$typeBits"
                )
            }

            if (labelLen > MAX_LABEL_LENGTH) {
                return NameParseResult.Error(
                    DnsRejectReason.INVALID_DNS_LABEL,
                    "labelLen=$labelLen"
                )
            }

            val labelEnd = offset + 1 + labelLen
            if (labelEnd > length) {
                return NameParseResult.Error(DnsRejectReason.TRUNCATED_DNS_QUESTION)
            }

            val labelChars = CharArray(labelLen)
            for (i in 0 until labelLen) {
                val byteVal = buffer[offset + 1 + i].toInt() and 0xFF
                if (!isValidLabelByte(byteVal)) {
                    return NameParseResult.Error(
                        DnsRejectReason.INVALID_DNS_LABEL,
                        "invalid byte=0x${byteVal.toString(16)}"
                    )
                }
                labelChars[i] = byteVal.toChar()
            }

            val label = String(labelChars).lowercase(Locale.ROOT)
            if (label.startsWith('-') || label.endsWith('-')) {
                return NameParseResult.Error(
                    DnsRejectReason.INVALID_DNS_LABEL,
                    "label starts or ends with hyphen"
                )
            }

            totalLength += if (labels.isEmpty()) label.length else label.length + 1
            if (totalLength > MAX_DOMAIN_LENGTH) {
                return NameParseResult.Error(DnsRejectReason.DOMAIN_TOO_LONG)
            }

            labels.add(label)
            offset = labelEnd
        }

        val finalNextOffset = if (nextOffsetAfterName >= 0) nextOffsetAfterName else offset
        return NameParseResult.Ok(labels.joinToString("."), finalNextOffset)
    }

    private fun isValidLabelByte(byteVal: Int): Boolean =
        byteVal in 'a'.code..'z'.code ||
            byteVal in 'A'.code..'Z'.code ||
            byteVal in '0'.code..'9'.code ||
            byteVal == '-'.code ||
            byteVal == '_'.code

    fun validateUpstreamResponse(
        query: DnsQueryPacket,
        responsePayload: ByteArray,
        responseLength: Int = responsePayload.size
    ): Boolean {
        if (responseLength < DNS_HEADER_BYTES ||
            responseLength > responsePayload.size ||
            responseLength > BrowserMonitorConfig.MAX_DNS_PAYLOAD_BYTES
        ) {
            return false
        }

        val responseTxId = readUInt16(responsePayload, 0)
        if (responseTxId != query.transactionId) {
            return false
        }

        val flags = readUInt16(responsePayload, 2)
        val isResponse = (flags and 0x8000) != 0
        if (!isResponse) {
            return false
        }

        val qdCount = readUInt16(responsePayload, 4)
        if (qdCount != 1) {
            return false
        }

        val questionResult = parseQuestion(responsePayload, responseLength, DNS_HEADER_BYTES)
        val responseQuestion = (questionResult as? QuestionParseResult.Ok)?.question ?: return false

        return responseQuestion.domain.equals(query.domain, ignoreCase = true) &&
            responseQuestion.queryType == query.queryType &&
            responseQuestion.queryClass == query.queryClass
    }

    fun parseIpv4Address(ip: String): ByteArray? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0..3) {
            val value = parts[i].toIntOrNull() ?: return null
            if (value !in 0..255) return null
            bytes[i] = value.toByte()
        }
        return bytes
    }

    fun formatIpv4(bytes: ByteArray): String {
        if (bytes.size != 4) return ""
        return "${bytes[0].toInt() and 0xFF}." +
            "${bytes[1].toInt() and 0xFF}." +
            "${bytes[2].toInt() and 0xFF}." +
            "${bytes[3].toInt() and 0xFF}"
    }

    fun readUInt16(buffer: ByteArray, offset: Int): Int =
        ((buffer[offset].toInt() and 0xFF) shl 8) or (buffer[offset + 1].toInt() and 0xFF)

    fun writeUInt16(buffer: ByteArray, offset: Int, value: Int) {
        buffer[offset] = ((value ushr 8) and 0xFF).toByte()
        buffer[offset + 1] = (value and 0xFF).toByte()
    }
}

/**
 * Reconstructs valid IPv4 + UDP DNS response packets with RFC-compliant IPv4 header checksum
 * and UDP pseudo-header checksum.
 */
object DnsPacketBuilder {
    private const val IPV4_HEADER_BYTES = 20
    private const val UDP_HEADER_BYTES = 8
    private const val IPV4_PROTOCOL_UDP = 17
    private const val MAX_IPV4_PACKET_BYTES = 65535

    fun buildIpv4UdpResponsePacket(
        query: DnsQueryPacket,
        dnsResponsePayload: ByteArray,
        responseLength: Int = dnsResponsePayload.size
    ): ByteArray? {
        if (query.sourceIp.size != 4 || query.destinationIp.size != 4) return null
        if (responseLength < 12 || responseLength > dnsResponsePayload.size) return null

        val udpLength = UDP_HEADER_BYTES + responseLength
        val totalLength = IPV4_HEADER_BYTES + udpLength
        if (totalLength > MAX_IPV4_PACKET_BYTES) return null

        val packet = ByteArray(totalLength)

        // IPv4 header (20 bytes, no options)
        packet[0] = 0x45.toByte() // Version 4, IHL 5 (20 bytes)
        packet[1] = 0x00 // DSCP/ECN
        DnsPacketParser.writeUInt16(packet, 2, totalLength)
        DnsPacketParser.writeUInt16(packet, 4, query.transactionId and 0xFFFF)
        DnsPacketParser.writeUInt16(packet, 6, 0x4000) // Don't Fragment
        packet[8] = 64.toByte() // TTL
        packet[9] = IPV4_PROTOCOL_UDP.toByte()
        // Header checksum placeholder at bytes 10..11
        DnsPacketParser.writeUInt16(packet, 10, 0)
        // Swap source and destination IPs
        System.arraycopy(query.destinationIp, 0, packet, 12, 4)
        System.arraycopy(query.sourceIp, 0, packet, 16, 4)

        val ipChecksum = computeIpv4HeaderChecksum(packet, 0, IPV4_HEADER_BYTES)
        DnsPacketParser.writeUInt16(packet, 10, ipChecksum)

        // UDP header (8 bytes)
        val udpOffset = IPV4_HEADER_BYTES
        DnsPacketParser.writeUInt16(packet, udpOffset, query.destinationPort) // Src port = 53
        DnsPacketParser.writeUInt16(packet, udpOffset + 2, query.sourcePort) // Dst port = client port
        DnsPacketParser.writeUInt16(packet, udpOffset + 4, udpLength)
        DnsPacketParser.writeUInt16(packet, udpOffset + 6, 0) // Checksum placeholder

        // DNS response payload
        val payloadOffset = udpOffset + UDP_HEADER_BYTES
        System.arraycopy(dnsResponsePayload, 0, packet, payloadOffset, responseLength)

        val udpChecksum = computeUdpChecksumIpv4(
            packet = packet,
            srcIpOffset = 12,
            dstIpOffset = 16,
            udpOffset = udpOffset,
            udpLength = udpLength
        )
        DnsPacketParser.writeUInt16(packet, udpOffset + 6, udpChecksum)

        return packet
    }

    /** Computes RFC 1071 16-bit one's-complement checksum for an IPv4 header. */
    fun computeIpv4HeaderChecksum(header: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += ((header[i].toInt() and 0xFF) shl 8) or (header[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) {
            sum += (header[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    /**
     * Computes UDP checksum over the IPv4 pseudo-header + UDP header + payload.
     * Per RFC 768, a computed checksum of 0x0000 is encoded as 0xFFFF.
     */
    fun computeUdpChecksumIpv4(
        packet: ByteArray,
        srcIpOffset: Int,
        dstIpOffset: Int,
        udpOffset: Int,
        udpLength: Int
    ): Int {
        var sum = 0L

        // Pseudo-header: src IP (4 bytes) + dst IP (4 bytes)
        sum += DnsPacketParser.readUInt16(packet, srcIpOffset)
        sum += DnsPacketParser.readUInt16(packet, srcIpOffset + 2)
        sum += DnsPacketParser.readUInt16(packet, dstIpOffset)
        sum += DnsPacketParser.readUInt16(packet, dstIpOffset + 2)
        // Zero + Protocol (17)
        sum += IPV4_PROTOCOL_UDP
        // UDP length
        sum += udpLength

        // UDP header + payload
        var i = udpOffset
        val end = udpOffset + udpLength
        while (i + 1 < end) {
            sum += ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) {
            sum += (packet[i].toInt() and 0xFF) shl 8
        }

        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        val checksum = (sum.inv() and 0xFFFFL).toInt()
        return if (checksum == 0) 0xFFFF else checksum
    }
}
