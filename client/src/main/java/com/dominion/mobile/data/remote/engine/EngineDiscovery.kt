package com.dominion.mobile.data.remote.engine

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** A DOMINION PC on the same Wi-Fi advertising a live one-time pairing code. */
data class DiscoveredPc(
    val name: String,
    val origin: String,
    val code: String,
    val exp: Long,
    /** Optional Tailscale Serve origin advertised for use outside the home Wi-Fi. */
    val fallbackOrigin: String? = null
) {
    override fun toString(): String =
        "DiscoveredPc(name=$name, origin=$origin, code=[redacted], exp=$exp)"
}

private const val PAIR_SERVICE_TYPE = "_dominion._tcp"

/** Pure parser so discovery validation is unit-tested without Android NSD. */
internal fun parseDiscoveredService(
    hostAddress: String?,
    port: Int,
    attributes: Map<String, ByteArray>,
    nowSeconds: Long
): DiscoveredPc? {
    if (port !in 1..65535 || hostAddress == null) return null
    val attrs = attributes.entries.associate { (key, value) ->
        key.lowercase() to value.toString(Charsets.UTF_8).trim()
    }
    if (attrs["v"] != "1") return null
    val name = attrs["name"] ?: return null
    if (name.isEmpty() || name.length > 40 || name.any { it.isISOControl() } || name.trim() != name) return null
    val code = attrs["code"] ?: return null
    if (!validPairCode(code)) return null
    val exp = attrs["exp"]?.toLongOrNull() ?: return null
    if (exp !in 1..4_102_444_800L || exp <= nowSeconds) return null
    if (!EngineUrlPolicy.isPrivateIpv4(hostAddress.lowercase())) return null
    val origin = "http://${hostAddress.lowercase()}:$port"
    val normalized = runCatching { EngineUrlPolicy.normalize(origin, lanEnabled = true) }.getOrNull()
    if (normalized != origin) return null
    val fallback = attrs["url"]?.takeIf { it.isNotEmpty() }?.let { raw ->
        runCatching { EngineUrlPolicy.normalize(raw) }.getOrNull()
            ?.takeIf { it == raw && it != origin }
    }
    return DiscoveredPc(name, origin, code, exp, fallback)
}

/**
 * Finds DOMINION PCs on the same Wi-Fi through Android's built-in DNS-SD
 * (`NsdManager`, no Play Services). Each found service is resolved one at a
 * time because Android's resolver rejects concurrent resolves.
 */
fun discoverLocalPcs(context: Context): Flow<List<DiscoveredPc>> = callbackFlow {
    val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    if (nsd == null) {
        trySend(emptyList())
        awaitClose { }
        return@callbackFlow
    }
    val lock = Any()
    val entries = LinkedHashMap<String, DiscoveredPc>() // keyed by NSD service name
    val queue = ArrayDeque<NsdServiceInfo>()
    val seen = HashSet<String>()
    var resolving = false
    var closed = false

    fun publish() {
        val now = System.currentTimeMillis() / 1000L
        val list = synchronized(lock) {
            entries.values
                .filter { it.exp > now }
                .groupBy { it.origin }
                .mapNotNull { (_, sameOrigin) -> sameOrigin.maxByOrNull { it.exp } }
                .sortedBy { it.name }
        }
        trySend(list)
    }

    fun resolveNext() {
        val next: NsdServiceInfo = synchronized(lock) {
            if (closed || resolving) return
            val item = queue.removeFirstOrNull() ?: return
            resolving = true
            item
        }
        try {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(lock) { resolving = false }
                    resolveNext()
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val serviceName = serviceInfo.serviceName ?: next.serviceName ?: ""
                    val pc = runCatching {
                        parseDiscoveredService(
                            serviceInfo.host?.hostAddress,
                            serviceInfo.port,
                            serviceInfo.attributes ?: emptyMap(),
                            System.currentTimeMillis() / 1000L
                        )
                    }.getOrNull()
                    synchronized(lock) {
                        if (pc != null && serviceName.isNotEmpty()) entries[serviceName] = pc
                        resolving = false
                    }
                    if (pc != null) publish()
                    resolveNext()
                }
            })
        } catch (_: Exception) {
            synchronized(lock) { resolving = false }
        }
    }

    val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String) {
            publish()
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            val name = serviceInfo.serviceName ?: return
            synchronized(lock) {
                if (!seen.add(name)) return
                queue.addLast(serviceInfo)
            }
            resolveNext()
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            val name = serviceInfo.serviceName ?: return
            synchronized(lock) {
                seen.remove(name)
                entries.remove(name)
                queue.removeAll { it.serviceName == name }
            }
            publish()
        }

        override fun onDiscoveryStopped(serviceType: String) {}

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            synchronized(lock) { closed = true }
            close()
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
    }

    try {
        nsd.discoverServices(PAIR_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    } catch (_: Exception) {
        synchronized(lock) { closed = true }
        trySend(emptyList())
    }

    awaitClose {
        synchronized(lock) { closed = true }
        runCatching { nsd.stopServiceDiscovery(listener) }
    }
}
