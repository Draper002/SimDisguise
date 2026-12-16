// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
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

    fun local(
        port: Int,
        hosts: List<InetAddress>,
        linkAddresses: Collection<InetAddress> = emptyList(),
        active: (InetAddress) -> Boolean
    ): Int? {
        if (port !in 1024..65535 || hosts.isEmpty()) return null
        // Some system builds expose only a subset of the interface's IPv6 addresses
        // through java.net. Every advertised address still needs local evidence.
        return port.takeIf {
            hosts.all { ip ->
                !ip.isAnyLocalAddress && !ip.isLoopbackAddress && !ip.isMulticastAddress &&
                    (ip in linkAddresses || active(ip))
            }
        }
    }

    fun unique(ports: Collection<Int?>): Int? = ports.filterNotNull().distinct().singleOrNull()

    fun sameInstance(found: Pair<String, Long?>, resolved: Pair<String, Long?>): Boolean =
        found.first == resolved.first &&
            (found.second == null || resolved.second == null || found.second == resolved.second)
}

/** Main-thread only. Its owner bounds the session and must call stop() on exit. */
internal class LocalPorts(
    context: Context,
    private val pairing: Boolean,
    private val wifiOnly: Boolean = false,
    private val onPort: (Int?) -> Unit
) {
    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var scan: Scan? = null

    fun start() {
        if (scan != null || nsd == null) return
        val listener = Scan(nsd)
        scan = listener
        runCatching {
            val type = PortFilter.type(pairing)
            if (wifiOnly && Build.VERSION.SDK_INT >= 33) {
                // Listen to Wi-Fi even if another network is the default. No routing changes.
                val wifi = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, wifi, { it.run() }, listener)
            } else {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
            }
        }.onFailure { stop() }
    }

    fun stop() {
        val listener = scan ?: return
        scan = null
        listener.close()
    }

    private class Entry(val info: NsdServiceInfo) {
        var port: Int? = null
        var unsubscribe: (() -> Unit)? = null
        var fallback: Runnable? = null
    }

    private inner class Scan(val manager: NsdManager) : NsdManager.DiscoveryListener {
        private val entries = mutableMapOf<Pair<String, Long?>, Entry>()
        private val queue = ArrayDeque<Entry>()
        private var resolving: Resolution? = null
        private var last: Int? = null

        private fun dispatch(block: () -> Unit) {
            main.post { if (scan === this) block() }
        }

        private fun key(info: NsdServiceInfo) = info.serviceName.orEmpty() to
            if (Build.VERSION.SDK_INT >= 33) info.network?.networkHandle else null

        private fun current(entry: Entry) = scan === this && entries[key(entry.info)] === entry

        private fun publish() {
            val next = PortFilter.unique(entries.values.map { it.port })
            if (last != next) {
                last = next
                onPort(next)
            }
        }

        fun close() {
            runCatching { manager.stopServiceDiscovery(this) }
            queue.clear()
            resolving?.cancel()
            entries.values.forEach {
                it.fallback?.let(main::removeCallbacks)
                it.unsubscribe?.invoke()
            }
            entries.clear()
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
            if (Build.VERSION.SDK_INT >= 34) track(entry) else enqueue(entry)
        }

        override fun onServiceLost(info: NsdServiceInfo) = dispatch {
            // Some ROMs omit the network on loss. Invalidate all matching records then.
            val id = key(info)
            val lost = entries.keys.filter { PortFilter.sameInstance(it, id) }
            for (key in lost) {
                val entry = entries.remove(key) ?: continue
                cancelLookup(entry)
                entry.unsubscribe?.invoke()
            }
            publish()
        }

        @Suppress("DEPRECATION")
        private fun update(entry: Entry, info: NsdServiceInfo?) {
            if (!current(entry)) return
            entry.port = runCatching {
                if (info == null || !PortFilter.matches(info.serviceType, pairing)) return@runCatching null
                if (!PortFilter.sameInstance(key(entry.info), key(info))) return@runCatching null
                val hosts = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
                val links = runCatching {
                    val network = if (Build.VERSION.SDK_INT >= 33) info.network ?: entry.info.network else null
                    val link = connectivity?.let { it.getLinkProperties(network ?: it.activeNetwork) }
                    link?.linkAddresses.orEmpty().map { it.address }
                }.getOrDefault(emptyList())
                PortFilter.local(info.port, hosts, links) { NetworkInterface.getByInetAddress(it)?.isUp == true }
            }.getOrNull()
            publish()
        }

        @RequiresApi(34)
        private fun track(entry: Entry) {
            // Prefer live answers. Some vendors accept a registration but never send
            // its first update. Fall back once, strictly for this discovered service.
            entry.fallback = Runnable { enqueue(entry) }.also { main.postDelayed(it, 1_800L) }
            val watcher = object : NsdManager.ServiceInfoCallback {
                override fun onServiceUpdated(info: NsdServiceInfo) = dispatch {
                    if (!current(entry)) return@dispatch
                    // A partial answer must not disable the pending one-shot fallback.
                    if (info.port == 0 || info.hostAddresses.isEmpty()) {
                        update(entry, null)
                        return@dispatch
                    }
                    cancelLookup(entry)
                    update(entry, info)
                }

                override fun onServiceLost() = dispatch {
                    cancelLookup(entry)
                    update(entry, null)
                }

                override fun onServiceInfoCallbackRegistrationFailed(error: Int) = dispatch {
                    entry.unsubscribe = null
                    enqueue(entry)
                }

                override fun onServiceInfoCallbackUnregistered() = dispatch {
                    cancelLookup(entry)
                    update(entry, null)
                }
            }
            runCatching {
                manager.registerServiceInfoCallback(entry.info, { it.run() }, watcher)
                entry.unsubscribe = { runCatching { manager.unregisterServiceInfoCallback(watcher) } }
            }.onFailure { enqueue(entry) }
        }

        private fun cancelLookup(entry: Entry) {
            entry.fallback?.let(main::removeCallbacks)
            entry.fallback = null
            queue.remove(entry)
            if (resolving?.entry === entry) resolving?.cancel()
        }

        private fun enqueue(entry: Entry) {
            if (!current(entry)) return
            entry.fallback?.let(main::removeCallbacks)
            entry.fallback = null
            if (entry.port != null || entry in queue || resolving?.entry === entry) return
            queue.addLast(entry)
            resolveNext()
        }

        // Older Android versions permit a single resolve at a time.
        @Suppress("DEPRECATION")
        private fun resolveNext() {
            if (resolving != null || scan !== this) return
            val entry = queue.removeFirstOrNull() ?: return
            val request = Resolution(entry)
            resolving = request
            main.postDelayed(request, 3_500L)
            runCatching { manager.resolveService(entry.info, request) }.onFailure { request.cancel() }
        }

        private inner class Resolution(val entry: Entry) : NsdManager.ResolveListener, Runnable {
            override fun onServiceResolved(info: NsdServiceInfo) = finish(info)
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) = finish(null)

            private fun finish(info: NsdServiceInfo?) = dispatch {
                if (resolving !== this) return@dispatch
                resolving = null
                main.removeCallbacks(this)
                update(entry, info)
                resolveNext()
            }

            override fun run() = cancel()

            fun cancel() {
                if (resolving !== this) return
                resolving = null
                main.removeCallbacks(this)
                if (Build.VERSION.SDK_INT >= 34) runCatching { manager.stopServiceResolution(this) }
                resolveNext()
            }
        }
    }
}
