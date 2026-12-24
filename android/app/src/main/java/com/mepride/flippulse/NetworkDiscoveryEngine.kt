package com.mepride.flippulse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL

data class DiscoveredNode(
    val displayName: String,
    val primaryUrl: String,
    val lanUrl: String,
    val tailscaleIp: String,
    val lanIp: String,
    val os: String,
    val hasFlipPulse: Boolean,
    val foundOnLan: Boolean,
    val foundOnTailscale: Boolean,
    val ramPct: Int,
    val cpuPct: Int,
    val activeAi: Int,
) {
    val sourceBadge: String
        get() = when {
            foundOnLan && foundOnTailscale -> "LAN + TS"
            foundOnTailscale -> "TAILSCALE"
            else -> "LAN"
        }
}

/**
 * Unified LAN + Embedded Tailscale discovery engine:
 *  1) UDP broadcast ping on port 9848 (instant <100ms for FlipPulse agents on same Wi-Fi)
 *  2) Fast parallel /24 local Wi-Fi subnet HTTP probe on port 9847 (works even when routers block UDP broadcast)
 *  3) Embedded Tailscale (`tsnet`) Tailnet peer sniffing (finds every online computer across your Tailnet)
 * Automatically deduplicates & pairs LAN + Tailscale IPs for the same computer into dual-path entries.
 */
object NetworkDiscoveryEngine {

    private const val DISCOVERY_UDP_PORT = 9848
    private const val AGENT_HTTP_PORT = 9847
    private val PROBE_MAGIC = "FLIPP_DISCOVER_V1".toByteArray(Charsets.UTF_8)

    suspend fun discoverAll(): List<DiscoveredNode> = withContext(Dispatchers.IO) {
        coroutineScope {
            val udpDeferred = async { discoverLanUdp() }
            val subnetDeferred = async { discoverLanSubnetHttp() }
            val tsDeferred = async { EmbeddedTailscale.discoverTailnetPeers(AGENT_HTTP_PORT) }

            val udpHits = udpDeferred.await()
            val subnetHits = subnetDeferred.await()
            val tsPeers = tsDeferred.await()

            mergeResults(udpHits + subnetHits, tsPeers)
        }
    }

    private data class LanHit(
        val hostName: String,
        val lanIp: String,
        val tailscaleIp: String,
        val port: Int,
        val ramPct: Double,
        val cpuPct: Double,
        val activeAi: Int,
    )

    private fun discoverLanUdp(): List<LanHit> {
        val hits = LinkedHashMap<String, LanHit>()
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket().apply {
                broadcast = true
                soTimeout = 350
            }
            val targets = buildSet {
                add(InetAddress.getByName("255.255.255.255"))
                for (bcast in localBroadcastAddresses()) add(bcast)
            }
            for (addr in targets) {
                runCatching {
                    sock.send(DatagramPacket(PROBE_MAGIC, PROBE_MAGIC.size, addr, DISCOVERY_UDP_PORT))
                }
            }

            val deadline = System.currentTimeMillis() + 900L
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    val j = JSONObject(text)
                    if (j.optString("magic") != "FLIPP_NODE_V1") continue
                    val senderIp = pkt.address?.hostAddress.orEmpty()
                    val lanIp = j.optString("lan_ip").ifBlank { senderIp }
                    val key = lanIp.ifBlank { senderIp }
                    if (key.isNotBlank()) {
                        hits[key] = LanHit(
                            hostName = j.optString("host_name", "Host"),
                            lanIp = lanIp,
                            tailscaleIp = j.optString("tailscale_ip", ""),
                            port = j.optInt("port", AGENT_HTTP_PORT),
                            ramPct = j.optDouble("ram_pct", 0.0),
                            cpuPct = j.optDouble("cpu_pct", 0.0),
                            activeAi = j.optInt("active_ai", 0),
                        )
                    }
                } catch (_: SocketTimeoutException) {
                    // keep listening until deadline
                } catch (_: Exception) {
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            sock?.close()
        }
        return hits.values.toList()
    }

    private suspend fun discoverLanSubnetHttp(): List<LanHit> = coroutineScope {
        val localIp = findLocalWifiIpv4() ?: return@coroutineScope emptyList()
        val parts = localIp.split(".")
        if (parts.size != 4) return@coroutineScope emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val selfLast = parts[3].toIntOrNull() ?: -1

        val sem = Semaphore(48)
        (1..254).map { hostByte ->
            async(Dispatchers.IO) {
                if (hostByte == selfLast) return@async null
                sem.withPermit {
                    probeHttpLan("$prefix.$hostByte", AGENT_HTTP_PORT)
                }
            }
        }.awaitAll().filterNotNull()
    }

    private fun probeHttpLan(ip: String, port: Int): LanHit? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("http://$ip:$port/api/status").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 320
                readTimeout = 480
                useCaches = false
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val root = JSONObject(body)
            val host = root.optJSONObject("host") ?: return null
            val name = host.optString("name", "").trim()
            if (name.isBlank()) return null
            val mem = root.optJSONObject("memory")
            val cpu = root.optJSONObject("cpu")
            val summary = root.optJSONObject("summary")
            return LanHit(
                hostName = name,
                lanIp = host.optString("lan_ip", "").ifBlank { ip },
                tailscaleIp = host.optString("tailscale_ip", ""),
                port = port,
                ramPct = mem?.optDouble("used_percent", 0.0) ?: 0.0,
                cpuPct = cpu?.optDouble("usage_percent", 0.0) ?: 0.0,
                activeAi = summary?.optInt("agents_active", 0) ?: 0,
            )
        } catch (_: Exception) {
            return null
        } finally {
            conn?.disconnect()
        }
    }

    private fun mergeResults(lanHits: List<LanHit>, tsPeers: List<TailnetPeerDiscovery>): List<DiscoveredNode> {
        val byKey = LinkedHashMap<String, DiscoveredNode>()

        // 1. Add all LAN hits (always running FlipPulse agent)
        for (hit in lanHits) {
            val cleanName = cleanName(hit.hostName)
            val key = hit.tailscaleIp.ifBlank { hit.lanIp }
            val lanUrl = "http://${hit.lanIp}:${hit.port}"
            val primaryUrl = if (hit.tailscaleIp.isNotBlank()) {
                "http://${hit.tailscaleIp}:${hit.port}"
            } else {
                lanUrl
            }
            byKey[key] = DiscoveredNode(
                displayName = cleanName,
                primaryUrl = primaryUrl,
                lanUrl = lanUrl,
                tailscaleIp = hit.tailscaleIp,
                lanIp = hit.lanIp,
                os = "lan",
                hasFlipPulse = true,
                foundOnLan = true,
                foundOnTailscale = false,
                ramPct = hit.ramPct.toInt().coerceIn(0, 100),
                cpuPct = hit.cpuPct.toInt().coerceIn(0, 100),
                activeAi = hit.activeAi,
            )
        }

        // 2. Merge Tailnet peers (prefer FlipPulse-ready peers, also list online computers so user sees their fleet)
        for (peer in tsPeers) {
            if (!peer.online && !peer.hasFlipPulse) continue
            if (peer.os == "ios" || peer.os == "android") continue
            val tsUrl = "http://${peer.ip}:$AGENT_HTTP_PORT"
            val peerLanUrl = if (peer.lanIp.isNotBlank()) "http://${peer.lanIp}:$AGENT_HTTP_PORT" else ""

            val existingKey = byKey.entries.firstOrNull { (_, node) ->
                (peer.ip.isNotBlank() && node.tailscaleIp == peer.ip) ||
                    (peer.lanIp.isNotBlank() && node.lanIp == peer.lanIp)
            }?.key

            if (existingKey != null) {
                val prev = byKey[existingKey]!!
                byKey[existingKey] = prev.copy(
                    primaryUrl = tsUrl,
                    tailscaleIp = peer.ip,
                    os = peer.os.ifBlank { prev.os },
                    foundOnTailscale = true,
                    hasFlipPulse = prev.hasFlipPulse || peer.hasFlipPulse,
                )
            } else {
                val label = cleanName(peer.hostName.ifBlank { peer.name })
                byKey[peer.ip] = DiscoveredNode(
                    displayName = label,
                    primaryUrl = tsUrl,
                    lanUrl = peerLanUrl,
                    tailscaleIp = peer.ip,
                    lanIp = peer.lanIp,
                    os = peer.os,
                    hasFlipPulse = peer.hasFlipPulse,
                    foundOnLan = false,
                    foundOnTailscale = true,
                    ramPct = peer.ramPct.toInt().coerceIn(0, 100),
                    cpuPct = peer.cpuPct.toInt().coerceIn(0, 100),
                    activeAi = peer.activeAi,
                )
            }
        }

        // Sort: FlipPulse-ready nodes first, then LAN+TS, then alphabetical
        return byKey.values.sortedWith(
            compareByDescending<DiscoveredNode> { it.hasFlipPulse }
                .thenByDescending { it.foundOnLan && it.foundOnTailscale }
                .thenByDescending { it.foundOnLan }
                .thenBy { it.displayName.lowercase() }
        )
    }

    private fun cleanName(raw: String): String {
        val cleaned = raw
            .replace("Prides-", "", ignoreCase = true)
            .replace('-', ' ')
            .trim()
        return cleaned.ifBlank { "Host" }
    }

    private fun findLocalWifiIpv4(): String? {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val n = iface.name.lowercase()
                if (n.startsWith("tun") || n.startsWith("rmnet") || n.startsWith("ccmni")) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun localBroadcastAddresses(): List<InetAddress> {
        return runCatching {
            buildList {
                val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                for (iface in ifaces) {
                    if (!iface.isUp || iface.isLoopback) continue
                    for (ia in iface.interfaceAddresses) {
                        val b = ia.broadcast
                        if (b is Inet4Address) add(b)
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}
