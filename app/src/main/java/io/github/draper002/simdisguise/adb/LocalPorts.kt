// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import java.net.InetAddress
import java.net.NetworkInterface

/** NSD is a hint. Only the port may reach the UI. LocalAdb always uses loopback. */
internal object PortFilter {
    fun type(pairing: Boolean) = if (pairing) "_adb-tls-pairing._tcp" else "_adb-tls-connect._tcp"
    fun matches(value: String?, pairing: Boolean) =
        value?.trim('.')?.lowercase()?.removeSuffix(".local") == type(pairing)

    fun local(port: Int, hosts: List<InetAddress>, active: (InetAddress) -> Boolean): Int? {
        if (port !in 1024..65535 || hosts.isEmpty()) return null
        return port.takeIf {
            hosts.all { !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isMulticastAddress && active(it) }
        }
    }

    fun unique(ports: Collection<Int?>): Int? = ports.filterNotNull().distinct().singleOrNull()
}

/** Main-thread only. Its owner bounds the session and must call stop() on exit. */
internal class LocalPorts(
    context: Context,
    private val pairing: Boolean,
    private val onPort: (Int?) -> Unit
) {
    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var scan: Scan? = null

    fun start() {
        if (scan != null || nsd == null) return
        val listener = Scan(nsd)
        scan = listener
        runCatching { nsd.discoverServices(PortFilter.type(pairing), NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { stop() }
    }

    fun stop() {
        val listener = scan ?: return
        scan = null
        listener.close()
    }

    private class Entry(val info: NsdServiceInfo) {
        var port: Int? = null
        var unsubscribe: (() -> Unit)? = null
    }

    private inner class Scan(val manager: NsdManager) : NsdManager.DiscoveryListener {
        private val entries = mutableMapOf<Pair<String, Long?>, Entry>()
        private val queue = ArrayDeque<Entry>()
        private var resolving: Entry? = null
        private var last: Int? = null

        private fun dispatch(block: () -> Unit) {
            main.post { if (scan === this) block() }
        }

        private fun key(info: NsdServiceInfo) = info.serviceName.orEmpty() to
            if (Build.VERSION.SDK_INT >= 33) info.network?.networkHandle else null

        private fun publish() {
            val next = PortFilter.unique(entries.values.map { it.port })
            if (last != next) {
                last = next
                onPort(next)
            }
        }

        fun close() {
            runCatching { manager.stopServiceDiscovery(this) }
            entries.values.forEach { it.unsubscribe?.invoke() }
            entries.clear()
            queue.clear()
        }

        private fun failed() = dispatch {
            stop()
            if (last != null) onPort(null)
        }

        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = failed()
        override fun onStartDiscoveryFailed(type: String, error: Int) = failed()
        override fun onStopDiscoveryFailed(type: String, error: Int) = failed()

        override fun onServiceFound(info: NsdServiceInfo) = dispatch {
            if (!PortFilter.matches(info.serviceType, pairing) || info.serviceName.isNullOrBlank()) return@dispatch
            val id = key(info)
            if (id in entries) return@dispatch
            // Leave room for other app operations under Android's per-UID NSD limit.
            if (entries.size >= 12) {
                stop()
                if (last != null) onPort(null)
                return@dispatch
            }
            val entry = Entry(info)
            entries[id] = entry
            if (Build.VERSION.SDK_INT >= 34) track(entry) else {
                queue.addLast(entry)
                resolveNext()
            }
        }

        override fun onServiceLost(info: NsdServiceInfo) = dispatch {
            val entry = entries.remove(key(info)) ?: return@dispatch
            queue.remove(entry)
            entry.unsubscribe?.invoke()
            publish()
        }

        @Suppress("DEPRECATION")
        private fun update(entry: Entry, info: NsdServiceInfo?) {
            if (entries[key(entry.info)] !== entry) return
            entry.port = runCatching {
                if (info == null || !PortFilter.matches(info.serviceType, pairing)) return@runCatching null
                val hosts = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
                PortFilter.local(info.port, hosts) { NetworkInterface.getByInetAddress(it)?.isUp == true }
            }.getOrNull()
            publish()
        }

        @RequiresApi(34)
        private fun track(entry: Entry) {
            val watcher = object : NsdManager.ServiceInfoCallback {
                override fun onServiceUpdated(info: NsdServiceInfo) = dispatch { update(entry, info) }
                override fun onServiceLost() = dispatch { update(entry, null) }
                override fun onServiceInfoCallbackRegistrationFailed(error: Int) = dispatch {
                    entry.unsubscribe = null
                    update(entry, null)
                }
                override fun onServiceInfoCallbackUnregistered() = dispatch { update(entry, null) }
            }
            runCatching {
                manager.registerServiceInfoCallback(entry.info, { it.run() }, watcher)
                entry.unsubscribe = { runCatching { manager.unregisterServiceInfoCallback(watcher) } }
            }
        }

        // Older Android versions permit a single resolve at a time and have no cancel API.
        @Suppress("DEPRECATION")
        private fun resolveNext() {
            if (resolving != null || scan !== this) return
            val entry = queue.removeFirstOrNull() ?: return
            resolving = entry
            val listener = object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) = finish(info)
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) = finish(null)
                fun finish(info: NsdServiceInfo?) = dispatch {
                    resolving = null
                    update(entry, info)
                    resolveNext()
                }
            }
            runCatching { manager.resolveService(entry.info, listener) }.onFailure { listener.finish(null) }
        }
    }
}
