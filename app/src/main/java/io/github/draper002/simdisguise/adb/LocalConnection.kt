// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

import io.github.draper002.simdisguise.ConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Foreground only. Discovery is passive. No command is queued, even after a timeout. */
internal class LocalConnection(
    private val scope: CoroutineScope,
    private val fallbackMs: Long = 4_000,
    private val settleMs: Long = 6_000,
    private val observe: (wifiOnly: Boolean, onChange: (Int?) -> Unit) -> (() -> Unit)
) {
    private val state = MutableStateFlow(ConnectionStatus.IDLE)
    val status = state.asStateFlow()

    private var generation = 0L
    private var active = false
    private var timer: Job? = null
    private val stops = mutableListOf<() -> Unit>()
    private val candidates = arrayOfNulls<Int>(2)
    private val port get() = PortFilter.unique(candidates.toList())
    private var settled = false

    fun start() {
        if (!active) {
            active = true
            retry()
        }
    }

    fun retry() {
        if (!active) return
        reset()
        val serial = generation
        state.value = ConnectionStatus.SEARCHING
        watch(false, serial)
        timer = scope.launch {
            delay(fallbackMs)
            if (!active || serial != generation) return@launch
            if (port == null) watch(true, serial)
            delay(settleMs)
            if (!active || serial != generation) return@launch
            settled = true
            publish()
        }
    }

    private fun watch(wifiOnly: Boolean, serial: Long) {
        stops += observe(wifiOnly) { value ->
            if (active && generation == serial) {
                candidates[if (wifiOnly) 1 else 0] = value?.takeIf { it in 1024..65535 }
                publish()
            }
        }
    }

    private fun publish() {
        state.value = when {
            port != null -> ConnectionStatus.AVAILABLE
            settled -> ConnectionStatus.UNAVAILABLE
            else -> ConnectionStatus.SEARCHING
        }
    }

    /** Called once after confirmation. Leaving this screen invalidates the request. */
    suspend fun awaitCurrent(): Int? {
        if (!active) return null
        port?.let { return it }
        retry()
        val serial = generation
        withTimeoutOrNull(fallbackMs + settleMs + 500) {
            status.first { it != ConnectionStatus.SEARCHING }
        }
        return port?.takeIf { active && serial == generation }
    }

    fun stillCurrent(candidate: Int) = active && port == candidate

    fun stop() {
        active = false
        reset()
        state.value = ConnectionStatus.IDLE
    }

    private fun reset() {
        generation++
        timer?.cancel()
        stops.forEach { it() }
        stops.clear()
        candidates.fill(null)
        settled = false
    }
}
