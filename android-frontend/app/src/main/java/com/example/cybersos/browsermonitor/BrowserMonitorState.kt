package com.example.cybersos.browsermonitor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class BrowserMonitorStatus {
    STOPPED,
    STARTING,
    ACTIVE,
    STOPPING,
    REVOKED,
    ERROR
}

data class BrowserMonitorSnapshot(
    val status: BrowserMonitorStatus = BrowserMonitorStatus.STOPPED,
    val upstreamDns: String = BrowserMonitorConfig.DEFAULT_PRIMARY_UPSTREAM_DNS,
    val packetsObserved: Long = 0L,
    val queriesForwarded: Long = 0L,
    val domainsAnalyzed: Long = 0L,
    val forwardingErrors: Long = 0L,
    val startedAtMillis: Long? = null,
    val lastError: String? = null
) {
    val isActive: Boolean
        get() = status == BrowserMonitorStatus.ACTIVE
}

object BrowserMonitorState {
    private val mutableState = MutableStateFlow(BrowserMonitorSnapshot())
    val state: StateFlow<BrowserMonitorSnapshot> = mutableState.asStateFlow()

    fun setStarting(upstreamDns: String) {
        mutableState.value = BrowserMonitorSnapshot(
            status = BrowserMonitorStatus.STARTING,
            upstreamDns = upstreamDns
        )
    }

    fun setActive(upstreamDns: String, startedAtMillis: Long = System.currentTimeMillis()) {
        mutableState.update {
            it.copy(
                status = BrowserMonitorStatus.ACTIVE,
                upstreamDns = upstreamDns,
                startedAtMillis = startedAtMillis,
                lastError = null
            )
        }
    }

    fun setStopping() {
        mutableState.update {
            if (it.status == BrowserMonitorStatus.STOPPED || it.status == BrowserMonitorStatus.REVOKED) {
                it
            } else {
                it.copy(status = BrowserMonitorStatus.STOPPING)
            }
        }
    }

    fun setStopped() {
        mutableState.update {
            it.copy(
                status = BrowserMonitorStatus.STOPPED,
                startedAtMillis = null
            )
        }
    }

    fun setRevoked() {
        mutableState.update {
            it.copy(
                status = BrowserMonitorStatus.REVOKED,
                startedAtMillis = null,
                lastError = "VPN permission was revoked by the system or user."
            )
        }
    }

    fun setError(message: String) {
        mutableState.update {
            it.copy(
                status = BrowserMonitorStatus.ERROR,
                startedAtMillis = null,
                lastError = message
            )
        }
    }

    fun incrementPacketsObserved() {
        mutableState.update { it.copy(packetsObserved = it.packetsObserved + 1L) }
    }

    fun incrementQueriesForwarded() {
        mutableState.update { it.copy(queriesForwarded = it.queriesForwarded + 1L) }
    }

    fun incrementDomainsAnalyzed() {
        mutableState.update { it.copy(domainsAnalyzed = it.domainsAnalyzed + 1L) }
    }

    fun incrementForwardingErrors() {
        mutableState.update { it.copy(forwardingErrors = it.forwardingErrors + 1L) }
    }

    fun resetForTest() {
        mutableState.value = BrowserMonitorSnapshot()
    }
}
