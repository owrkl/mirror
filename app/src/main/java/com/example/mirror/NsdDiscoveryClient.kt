package com.example.mirror

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/**
 * Discovers LAN senders advertising `_lanmirror._tcp.` via Android NSD/mDNS.
 * Uses sequential service resolution to prevent NsdManager FAILURE_ALREADY_ACTIVE collisions.
 */
class NsdDiscoveryClient(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val _state = MutableStateFlow<DiscoveryState>(DiscoveryState.Idle)
    val state: StateFlow<DiscoveryState> = _state.asStateFlow()

    private val lock = Any()
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val peers = mutableListOf<MirrorPeer>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var isResolving = false

    fun startDiscovery() {
        synchronized(lock) {
            if (discoveryListener != null) return
            peers.clear()
            resolveQueue.clear()
            isResolving = false
            _state.value = DiscoveryState.Searching(emptyList())

            multicastLock = wifiManager.createMulticastLock("lanmirror-nsd").apply {
                setReferenceCounted(false)
                acquire()
            }

            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {
                    synchronized(lock) {
                        _state.value = DiscoveryState.Searching(peers.toList())
                    }
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val expectedPrefix = MirrorProtocol.SERVICE_TYPE.substringBefore(".")
                    if (serviceInfo.serviceType.substringBefore(".") != expectedPrefix) return
                    synchronized(lock) {
                        resolveQueue.addLast(serviceInfo)
                        processNextResolutionLocked()
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    synchronized(lock) {
                        peers.removeAll { it.name == serviceInfo.serviceName }
                        if (_state.value is DiscoveryState.Searching) {
                            _state.value = DiscoveryState.Searching(peers.toList())
                        }
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    synchronized(lock) {
                        if (_state.value is DiscoveryState.Searching) {
                            _state.value = DiscoveryState.Idle
                        }
                    }
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    stopDiscoveryInternal(resetState = false)
                    _state.value = DiscoveryState.Error(errorCode)
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    try {
                        nsdManager.stopServiceDiscovery(this)
                    } catch (_: Throwable) {
                    }
                }
            }

            discoveryListener = listener
            try {
                nsdManager.discoverServices(
                    MirrorProtocol.SERVICE_TYPE,
                    NsdManager.PROTOCOL_DNS_SD,
                    listener
                )
            } catch (_: Throwable) {
                stopDiscoveryInternal(resetState = false)
                _state.value = DiscoveryState.Error(-1)
            }
        }
    }

    private fun processNextResolutionLocked() {
        if (isResolving || resolveQueue.isEmpty() || discoveryListener == null) return
        val next = resolveQueue.removeFirst()
        isResolving = true
        try {
            @Suppress("DEPRECATION")
            nsdManager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(lock) {
                        isResolving = false
                        processNextResolutionLocked()
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    val port = serviceInfo.port
                    synchronized(lock) {
                        isResolving = false
                        if (!host.isNullOrBlank() && port in 1..65535) {
                            val peer = MirrorPeer(
                                name = serviceInfo.serviceName,
                                host = host,
                                port = port
                            )
                            val exists = peers.any { it.host == peer.host && it.port == peer.port }
                            if (!exists) {
                                peers.add(peer)
                                if (_state.value is DiscoveryState.Searching) {
                                    _state.value = DiscoveryState.Searching(peers.toList())
                                }
                            }
                        }
                        processNextResolutionLocked()
                    }
                }
            })
        } catch (_: Throwable) {
            isResolving = false
            processNextResolutionLocked()
        }
    }

    fun stopDiscovery() {
        stopDiscoveryInternal(resetState = true)
    }

    private fun stopDiscoveryInternal(resetState: Boolean) {
        synchronized(lock) {
            val listener = discoveryListener
            discoveryListener = null
            resolveQueue.clear()
            isResolving = false
            try {
                if (listener != null) nsdManager.stopServiceDiscovery(listener)
            } catch (_: Throwable) {
            }
            try {
                multicastLock?.let { if (it.isHeld) it.release() }
            } catch (_: Throwable) {
            }
            multicastLock = null
            if (resetState) {
                peers.clear()
                _state.value = DiscoveryState.Idle
            }
        }
    }
}
