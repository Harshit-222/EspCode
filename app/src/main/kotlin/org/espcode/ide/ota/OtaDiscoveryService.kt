package org.espcode.ide.ota

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.espcode.core.flasher.OtaDeviceDescriptor
import org.espcode.ide.debug.DebugLogCollector

class OtaDiscoveryService(
    context: Context,
    private val logger: DebugLogCollector
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val _devices = MutableStateFlow<List<OtaDeviceDescriptor>>(emptyList())
    val devices: StateFlow<List<OtaDeviceDescriptor>> = _devices.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun startDiscovery() {
        stopDiscovery()
        _devices.value = emptyList()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                logger.log("OTA-mDNS", "Started discovery for $regType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                logger.log("OTA-mDNS", "Found service: ${serviceInfo.serviceName}")
                @Suppress("DEPRECATION")
                nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        logger.log("OTA-mDNS", "Resolve failed for ${info.serviceName}: code=$errorCode")
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val hostAddr = info.host?.hostAddress ?: return
                        val desc = OtaDeviceDescriptor(
                            serviceName = info.serviceName,
                            host = hostAddr,
                            port = info.port.takeIf { it > 0 } ?: 3232
                        )
                        logger.log("OTA-mDNS", "Resolved ${desc.serviceName} -> ${desc.host}:${desc.port}")
                        _devices.update { current ->
                            (current.filterNot { it.host == desc.host && it.port == desc.port } + desc)
                                .sortedBy { it.serviceName.lowercase() }
                        }
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _devices.update { list -> list.filterNot { it.serviceName == serviceInfo.serviceName } }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                logger.log("OTA-mDNS", "Stopped discovery for $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                logger.log("OTA-mDNS", "Start discovery failed: code=$errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            logger.log("OTA-mDNS", "Failed to start mDNS discovery: ${it.message}")
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
    }

    companion object {
        private const val SERVICE_TYPE = "_arduino._tcp."
    }
}
