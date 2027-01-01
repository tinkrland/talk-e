package com.talke.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * finding the desktop on the local network.
 *
 * android's nsd only allows one resolve at a time, so found services queue up
 * and are resolved one after another. `_talke-sync._tcp.` is the type both
 * clients advertise.
 */
class NsdDiscovery(context: Context) {

    data class Found(
        val serviceName: String,
        val host: String,
        val port: Int,
        val deviceId: String?,
        val deviceName: String?,
    )

    private val nsdManager: NsdManager? =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun start(onFound: (Found) -> Unit, onLost: (String) -> Unit, onError: (String) -> Unit) {
        val manager = nsdManager ?: run {
            onError("this device has no network service discovery")
            return
        }
        stop()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onError("could not start discovery (error $errorCode)")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                queue.addLast(serviceInfo)
                resolveNext(manager, onFound, onError)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                onLost(serviceInfo.serviceName)
            }
        }

        discoveryListener = listener
        runCatching { manager.discoverServices(SYNC_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { onError(it.message ?: "discovery failed") }
    }

    private fun resolveNext(manager: NsdManager, onFound: (Found) -> Unit, onError: (String) -> Unit) {
        if (resolving) return
        val next = queue.removeFirstOrNull() ?: return
        resolving = true

        manager.resolveService(
            next,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolving = false
                    resolveNext(manager, onFound, onError)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    resolving = false
                    val host = serviceInfo.host?.hostAddress
                    if (host != null) {
                        onFound(
                            Found(
                                serviceName = serviceInfo.serviceName,
                                host = host,
                                port = serviceInfo.port,
                                deviceId = serviceInfo.attributes["id"]?.let { String(it) },
                                deviceName = serviceInfo.attributes["name"]?.let { String(it) },
                            ),
                        )
                    }
                    resolveNext(manager, onFound, onError)
                }
            },
        )
    }

    fun stop() {
        val manager = nsdManager ?: return
        discoveryListener?.let { listener -> runCatching { manager.stopServiceDiscovery(listener) } }
        discoveryListener = null
        queue.clear()
        resolving = false
    }
}
