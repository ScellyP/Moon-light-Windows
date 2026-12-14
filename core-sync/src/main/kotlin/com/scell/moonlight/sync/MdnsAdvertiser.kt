package com.scell.moonlight.sync

import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * Advertises this PC on the local Wi-Fi/LAN using mDNS (_moonlight._tcp.local.)
 * without leaking any credentials or user library data.
 */
class MdnsAdvertiser {
    private var jmdns: JmDNS? = null
    private var serviceInfo: ServiceInfo? = null

    @Synchronized
    fun start(
        deviceInfo: SyncDeviceInfo,
        port: Int,
        certSha256: String,
        bindAddress: InetAddress? = null,
    ): Boolean {
        stop()
        return try {
            val addr = bindAddress
                ?: SyncAuthStore.discoverLanIpv4Addresses().firstOrNull()?.let { InetAddress.getByName(it) }
                ?: InetAddress.getLocalHost()
            val instance = JmDNS.create(addr, deviceInfo.deviceName)
            val txt = mapOf(
                "deviceId" to deviceInfo.deviceId,
                "deviceName" to deviceInfo.deviceName,
                "platform" to deviceInfo.platform,
                "v" to SyncProtocol.PROTOCOL_VERSION.toString(),
                "cert" to certSha256.take(16),
            )
            val info = ServiceInfo.create(
                SyncProtocol.MDNS_SERVICE_TYPE,
                "Moonlight-${deviceInfo.deviceId.takeLast(6)}",
                port,
                0,
                0,
                txt,
            )
            instance.registerService(info)
            jmdns = instance
            serviceInfo = info
            true
        } catch (_: Exception) {
            stop()
            false
        }
    }

    @Synchronized
    fun stop() {
        try {
            serviceInfo?.let { jmdns?.unregisterService(it) }
        } catch (_: Exception) {
        }
        try {
            jmdns?.close()
        } catch (_: Exception) {
        }
        serviceInfo = null
        jmdns = null
    }
}
