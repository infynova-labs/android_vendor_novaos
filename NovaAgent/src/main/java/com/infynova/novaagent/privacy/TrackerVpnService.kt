package com.infynova.novaagent.privacy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TrackerVpnState {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

data class TrackerVpnStatus(
    val state: TrackerVpnState = TrackerVpnState.STOPPED,
    val error: String? = null
)

object TrackerVpnStatusBus {
    private val _status = MutableStateFlow(TrackerVpnStatus())
    val status: StateFlow<TrackerVpnStatus> = _status.asStateFlow()

    internal fun publish(status: TrackerVpnStatus) {
        _status.value = status
    }
}

class NovaTrackerVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val networkLock = Any()
    private val underlyingNetworks = linkedSetOf<Network>()
    private var upstreamNetwork: Network? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var vpnDescriptor: ParcelFileDescriptor? = null
    private var packetJob: Job? = null
    private var terminalError: String? = null

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            terminalError = null
            stopVpn()
            return START_NOT_STICKY
        }
        if (vpnDescriptor != null) return START_STICKY

        terminalError = null
        TrackerVpnStatusBus.publish(TrackerVpnStatus(TrackerVpnState.STARTING))
        return try {
            createNotificationChannel()
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
            val connectivity = getSystemService(ConnectivityManager::class.java)
                ?: error("Connectivity service is unavailable.")
            val initialNetwork = connectivity.activeNetwork
                ?: error("No active network is available for DNS forwarding.")
            val initialCapabilities = connectivity.getNetworkCapabilities(initialNetwork)
            check(initialCapabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
                "A non-VPN system network is required for DNS forwarding."
            }
            connectivityManager = connectivity
            synchronized(networkLock) {
                upstreamNetwork = initialNetwork
                underlyingNetworks += initialNetwork
            }
            registerUnderlyingNetworkCallback(connectivity)
            val descriptor = Builder()
                .setSession("NovaOS local tracker filtering")
                .setMtu(1500)
                .addAddress(VPN_ADDRESS, 32)
                .addDnsServer(DNS_ADDRESS)
                .addRoute(DNS_ADDRESS, 32)
                .setUnderlyingNetworks(arrayOf(initialNetwork))
                .establish()
                ?: error("Android did not establish the local VPN interface.")
            vpnDescriptor = descriptor
            setUnderlyingNetworks(synchronized(networkLock) { upstreamNetwork })
            packetJob = serviceScope.launch { processPackets(descriptor) }
            TrackerVpnStatusBus.publish(TrackerVpnStatus(TrackerVpnState.RUNNING))
            START_STICKY
        } catch (error: Exception) {
            Log.e(TAG, "Unable to establish the tracker filtering VPN.", error)
            terminalError = error.message ?: "Unable to establish the VPN."
            TrackerVpnStatusBus.publish(
                TrackerVpnStatus(
                    TrackerVpnState.ERROR,
                    terminalError
                )
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            START_NOT_STICKY
        }
    }

    override fun onRevoke() {
        terminalError = "VPN permission was revoked."
        stopVpn()
        TrackerVpnStatusBus.publish(
            TrackerVpnStatus(TrackerVpnState.ERROR, terminalError)
        )
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopVpn() {
        packetJob?.cancel()
        packetJob = null
        networkCallback?.let { callback ->
            try {
                connectivityManager?.unregisterNetworkCallback(callback)
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "Underlying network callback was already unregistered.", error)
            }
        }
        networkCallback = null
        connectivityManager = null
        synchronized(networkLock) {
            upstreamNetwork = null
            underlyingNetworks.clear()
        }
        try {
            vpnDescriptor?.close()
        } catch (error: java.io.IOException) {
            Log.e(TAG, "Could not close the local VPN interface.", error)
            terminalError = terminalError ?: "Could not close the local VPN interface."
        }
        vpnDescriptor = null
        val error = terminalError
        TrackerVpnStatusBus.publish(
            if (error == null) TrackerVpnStatus(TrackerVpnState.STOPPED)
            else TrackerVpnStatus(TrackerVpnState.ERROR, error)
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun processPackets(descriptor: ParcelFileDescriptor) {
        val input = FileInputStream(descriptor.fileDescriptor)
        val output = FileOutputStream(descriptor.fileDescriptor)
        val packet = ByteArray(MAX_PACKET_SIZE)
        try {
            while (currentCoroutineContext()[Job]?.isActive == true) {
                val length = withContext(Dispatchers.IO) { input.read(packet) }
                if (length <= 0) continue
                val response = handleDnsPacket(packet, length) ?: continue
                output.write(response)
                output.flush()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (vpnDescriptor === descriptor) {
                Log.e(TAG, "Local DNS packet processing stopped.", error)
                terminalError = error.message ?: "Local DNS filtering stopped."
                TrackerVpnStatusBus.publish(
                    TrackerVpnStatus(
                        TrackerVpnState.ERROR,
                        terminalError
                    )
                )
                stopSelf()
            }
        }
    }

    private suspend fun handleDnsPacket(packet: ByteArray, packetLength: Int): ByteArray? {
        if (packetLength < IPV4_HEADER_LENGTH ||
            ((packet[0].toInt() and 0xff) ushr 4) != 4
        ) return null
        val ipHeaderLength = (packet[0].toInt() and 0x0f) * 4
        if (ipHeaderLength < IPV4_HEADER_LENGTH || packetLength < ipHeaderLength + UDP_HEADER_LENGTH) {
            return null
        }
        if ((packet[9].toInt() and 0xff) != IP_PROTOCOL_UDP) return null
        val fragmentField = readUnsignedShort(packet, 6)
        if ((fragmentField and IPV4_FRAGMENT_MASK) != 0) return null

        val udpOffset = ipHeaderLength
        val sourcePort = readUnsignedShort(packet, udpOffset)
        val destinationPort = readUnsignedShort(packet, udpOffset + 2)
        val udpLength = readUnsignedShort(packet, udpOffset + 4)
        if (destinationPort != DNS_PORT || udpLength < UDP_HEADER_LENGTH + DNS_HEADER_LENGTH) return null
        val dnsOffset = udpOffset + UDP_HEADER_LENGTH
        val dnsLength = minOf(udpLength - UDP_HEADER_LENGTH, packetLength - dnsOffset)
        if (dnsLength < DNS_HEADER_LENGTH) return null

        val query = packet.copyOfRange(dnsOffset, dnsOffset + dnsLength)
        val domain = parseQuestionDomain(query) ?: return null
        val dnsResponse = if (isBlockedDomain(domain)) {
            LocalPrivacyFilter.recordTrackersBlocked()
            makeDnsErrorResponse(query, RCODE_NAME_ERROR)
        } else {
            try {
                queryUpstream(query)
            } catch (error: Exception) {
                Log.w(TAG, "System DNS query failed for a filtered VPN request.", error)
                makeDnsErrorResponse(query, RCODE_SERVER_FAILURE)
            }
        }
        return buildIpv4UdpResponse(
            packet,
            packetLength,
            ipHeaderLength,
            udpOffset,
            dnsOffset,
            sourcePort,
            dnsResponse
        )
    }

    private fun queryUpstream(query: ByteArray): ByteArray {
        val network: Network = synchronized(networkLock) { upstreamNetwork }
            ?: error("No active network is available for DNS forwarding.")
        val result = CompletableFuture<ByteArray>()
        DnsResolver.getInstance().rawQuery(
            network,
            query,
            DnsResolver.FLAG_NO_RETRY,
            DIRECT_EXECUTOR,
            null,
            object : DnsResolver.Callback<ByteArray> {
                override fun onAnswer(answer: ByteArray, rcode: Int) {
                    result.complete(answer)
                }

                override fun onError(error: DnsResolver.DnsException) {
                    result.completeExceptionally(error)
                }
            }
        )
        return result.get(DNS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun registerUnderlyingNetworkCallback(connectivity: ConnectivityManager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                updateUnderlyingNetwork(network, connectivity.getNetworkCapabilities(network))
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    updateUnderlyingNetwork(network, capabilities)
                } else {
                    removeUnderlyingNetwork(network)
                }
            }

            override fun onLost(network: Network) {
                removeUnderlyingNetwork(network)
            }
        }
        connectivity.registerNetworkCallback(
            NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build(),
            callback
        )
        networkCallback = callback
    }

    private fun updateUnderlyingNetwork(network: Network, capabilities: NetworkCapabilities?) {
        if (capabilities == null ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        ) return
        val selected = synchronized(networkLock) {
            underlyingNetworks += network
            if (upstreamNetwork == null) upstreamNetwork = network
            upstreamNetwork
        }
        setUnderlyingNetworks(selected)
    }

    private fun removeUnderlyingNetwork(network: Network) {
        val selected = synchronized(networkLock) {
            underlyingNetworks.remove(network)
            if (upstreamNetwork == network) upstreamNetwork = underlyingNetworks.lastOrNull()
            upstreamNetwork
        }
        setUnderlyingNetworks(selected)
    }

    private fun setUnderlyingNetworks(network: Network?) {
        if (vpnDescriptor == null) return
        try {
            super.setUnderlyingNetworks(network?.let { arrayOf(it) } ?: emptyArray())
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not update the VPN underlying network.", error)
        }
    }

    private fun parseQuestionDomain(query: ByteArray): String? {
        if (query.size < DNS_HEADER_LENGTH || readUnsignedShort(query, 4) != 1) return null
        val labels = mutableListOf<String>()
        var cursor = DNS_HEADER_LENGTH
        while (cursor < query.size) {
            val labelLength = query[cursor].toInt() and 0xff
            cursor++
            if (labelLength == 0) {
                return if (cursor + DNS_QUESTION_TRAILER_LENGTH <= query.size) {
                    labels.joinToString(".").lowercase(Locale.ROOT)
                } else {
                    null
                }
            }
            if (labelLength > MAX_DNS_LABEL_LENGTH ||
                (labelLength and DNS_COMPRESSION_MASK) != 0 ||
                cursor + labelLength > query.size
            ) {
                return null
            }
            labels += query.copyOfRange(cursor, cursor + labelLength)
                .toString(Charsets.US_ASCII)
            cursor += labelLength
        }
        return null
    }

    private fun isBlockedDomain(domain: String): Boolean =
        BLOCKED_TRACKER_DOMAINS.any { domain == it || domain.endsWith(".$it") }

    private fun makeDnsErrorResponse(query: ByteArray, responseCode: Int): ByteArray? {
        val questionEnd = questionEndOffset(query) ?: return null
        return query.copyOfRange(0, questionEnd).also { response ->
            response[2] = 0x81.toByte()
            response[3] = (0x80 or responseCode).toByte()
            response[6] = 0
            response[7] = 0
            response[8] = 0
            response[9] = 0
            response[10] = 0
            response[11] = 0
        }
    }

    private fun questionEndOffset(query: ByteArray): Int? {
        if (query.size < DNS_HEADER_LENGTH || readUnsignedShort(query, 4) != 1) return null
        var cursor = DNS_HEADER_LENGTH
        while (cursor < query.size) {
            val length = query[cursor].toInt() and 0xff
            cursor++
            if (length == 0) {
                return (cursor + DNS_QUESTION_TRAILER_LENGTH).takeIf { it <= query.size }
            }
            if (length > MAX_DNS_LABEL_LENGTH ||
                (length and DNS_COMPRESSION_MASK) != 0 ||
                cursor + length > query.size
            ) return null
            cursor += length
        }
        return null
    }

    private fun buildIpv4UdpResponse(
        originalPacket: ByteArray,
        packetLength: Int,
        ipHeaderLength: Int,
        udpOffset: Int,
        dnsOffset: Int,
        sourcePort: Int,
        dnsResponse: ByteArray?
    ): ByteArray? {
        dnsResponse ?: return null
        if (dnsResponse.size > MAX_DNS_PACKET_SIZE) return null
        val udpLength = UDP_HEADER_LENGTH + dnsResponse.size
        val ipLength = ipHeaderLength + udpLength
        if (ipLength > MAX_IPV4_PACKET_SIZE) return null
        val response = originalPacket.copyOf(ipLength)
        response[2] = (ipLength ushr 8).toByte()
        response[3] = ipLength.toByte()
        for (index in 0 until IPV4_ADDRESS_LENGTH) {
            val sourceAddress = response[12 + index]
            response[12 + index] = response[16 + index]
            response[16 + index] = sourceAddress
        }
        response[10] = 0
        response[11] = 0
        writeUnsignedShort(response, 10, ipv4HeaderChecksum(response, ipHeaderLength))
        writeUnsignedShort(response, udpOffset, DNS_PORT)
        writeUnsignedShort(response, udpOffset + 2, sourcePort)
        writeUnsignedShort(response, udpOffset + 4, udpLength)
        response[udpOffset + 6] = 0
        response[udpOffset + 7] = 0
        dnsResponse.copyInto(response, dnsOffset)
        return response
    }

    private fun ipv4HeaderChecksum(packet: ByteArray, headerLength: Int): Int {
        var sum = 0L
        var index = 0
        while (index < headerLength) {
            sum += readUnsignedShort(packet, index).toLong()
            index += 2
        }
        while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun readUnsignedShort(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun writeUnsignedShort(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL,
                    "NovaOS Privacy Filtering",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun buildNotification(): Notification =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIFICATION_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("NovaOS Privacy Firewall")
                .setContentText("IPv4 DNS filtering is active; IPv6, direct-IP, and encrypted DNS may bypass it.")
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("NovaOS Privacy Firewall")
                .setContentText("Local DNS filtering is active.")
                .setOngoing(true)
                .build()
        }

    companion object {
        const val ACTION_START = "com.infynova.novaagent.action.START_TRACKER_VPN"
        const val ACTION_STOP = "com.infynova.novaagent.action.STOP_TRACKER_VPN"
        private const val TAG = "NovaTrackerVpn"
        private const val NOTIFICATION_ID = 8701
        private const val NOTIFICATION_CHANNEL = "novaos_privacy_firewall"
        private const val VPN_ADDRESS = "10.111.222.1"
        private const val DNS_ADDRESS = "10.111.222.2"
        private const val DNS_PORT = 53
        private const val IP_PROTOCOL_UDP = 17
        private const val IPV4_HEADER_LENGTH = 20
        private const val IPV4_ADDRESS_LENGTH = 4
        private const val IPV4_FRAGMENT_MASK = 0x3fff
        private const val UDP_HEADER_LENGTH = 8
        private const val DNS_HEADER_LENGTH = 12
        private const val DNS_QUESTION_TRAILER_LENGTH = 4
        private const val DNS_COMPRESSION_MASK = 0xc0
        private const val MAX_DNS_LABEL_LENGTH = 63
        private const val MAX_DNS_PACKET_SIZE = 4096
        private const val MAX_IPV4_PACKET_SIZE = 65_535
        private const val MAX_PACKET_SIZE = 32_767
        private const val DNS_TIMEOUT_SECONDS = 8L
        private const val RCODE_NAME_ERROR = 3
        private const val RCODE_SERVER_FAILURE = 2
        private val DIRECT_EXECUTOR = Executor { command -> command.run() }
        private val BLOCKED_TRACKER_DOMAINS = setOf(
            "adservice.google.com",
            "doubleclick.net",
            "googlesyndication.com",
            "google-analytics.com",
            "googletagmanager.com",
            "app-measurement.com",
            "connect.facebook.net",
            "pixel.facebook.com",
            "analytics.twitter.com",
            "ads-twitter.com",
            "analytics.tiktok.com",
            "analytics.tiktokv.com",
            "appsflyer.com",
            "adjust.com",
            "branch.io",
            "segment.io",
            "mixpanel.com",
            "amplitude.com",
            "hotjar.com",
            "scorecardresearch.com",
            "taboola.com",
            "outbrain.com"
        )
    }
}
