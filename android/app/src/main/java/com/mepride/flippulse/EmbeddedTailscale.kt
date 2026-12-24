package com.mepride.flippulse

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class EmbeddedTsStatus(
    val available: Boolean,
    val state: String,
    val loginUrl: String,
    val selfIp: String,
    val hostname: String,
    val tailnet: String,
    val peerCount: Int,
    val onlinePeers: Int,
    val error: String,
) {
    val isRunning: Boolean get() = state.equals("Running", ignoreCase = true)
    val needsLogin: Boolean get() = state.equals("NeedsLogin", ignoreCase = true) || loginUrl.isNotBlank()
}

data class TailnetPeerDiscovery(
    val name: String,
    val dnsName: String,
    val ip: String,
    val os: String,
    val online: Boolean,
    val hasFlipPulse: Boolean,
    val hostName: String,
    val lanIp: String,
    val ramPct: Double,
    val cpuPct: Double,
    val activeAi: Int,
)

/**
 * In-process userspace Tailscale (`tsnet`) engine compiled into `libtsbridge.so`.
 * Runs completely inside FlipPulse without requiring the external Tailscale app
 * and without occupying Android's single VPN slot (coexists seamlessly with FlClash).
 */
object EmbeddedTailscale {

    private const val CONTROL_BASE = "http://127.0.0.1:19847"

    @Volatile
    private var nativeLoaded = false

    @Volatile
    private var startedPort = -1

    init {
        nativeLoaded = runCatching {
            System.loadLibrary("tsbridge")
            true
        }.getOrDefault(false)
    }

    @JvmStatic
    private external fun nativeStart(stateDir: String, hostname: String, authKey: String): Int

    @JvmStatic
    private external fun nativeStop()

    val isNativeAvailable: Boolean get() = nativeLoaded

    fun defaultHostname(): String {
        val model = Build.MODEL.orEmpty()
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(14)
            .ifBlank { "android" }
        return "flippulse-$model"
    }

    fun ensureStarted(context: Context, authKey: String = ""): Boolean {
        if (!nativeLoaded) return false
        val stateDir = File(context.applicationContext.filesDir, "tsnet").apply { mkdirs() }
        val hostname = PulsePrefs.getEmbeddedTsHostname(context).ifBlank { defaultHostname() }
        val port = runCatching { nativeStart(stateDir.absolutePath, hostname, authKey.trim()) }.getOrDefault(-1)
        startedPort = port
        return port > 0
    }

    fun stop() {
        if (!nativeLoaded) return
        runCatching { nativeStop() }
        startedPort = -1
    }

    suspend fun getStatus(): EmbeddedTsStatus = withContext(Dispatchers.IO) {
        if (!nativeLoaded) {
            return@withContext EmbeddedTsStatus(
                available = false,
                state = "Unavailable",
                loginUrl = "",
                selfIp = "",
                hostname = defaultHostname(),
                tailnet = "",
                peerCount = 0,
                onlinePeers = 0,
                error = "未内置 libtsbridge.so",
            )
        }
        if (startedPort <= 0) {
            return@withContext EmbeddedTsStatus(
                available = true,
                state = "Stopped",
                loginUrl = "",
                selfIp = "",
                hostname = defaultHostname(),
                tailnet = "",
                peerCount = 0,
                onlinePeers = 0,
                error = "",
            )
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$CONTROL_BASE/ts/status").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1200
                readTimeout = 2000
                useCaches = false
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val j = JSONObject(body)
            EmbeddedTsStatus(
                available = true,
                state = j.optString("state", "Stopped"),
                loginUrl = j.optString("login_url", ""),
                selfIp = j.optString("self_ip", ""),
                hostname = j.optString("hostname", defaultHostname()),
                tailnet = j.optString("tailnet", ""),
                peerCount = j.optInt("peer_count", 0),
                onlinePeers = j.optInt("online_peers", 0),
                error = j.optString("error", ""),
            )
        } catch (e: Exception) {
            EmbeddedTsStatus(
                available = true,
                state = "Starting",
                loginUrl = "",
                selfIp = "",
                hostname = defaultHostname(),
                tailnet = "",
                peerCount = 0,
                onlinePeers = 0,
                error = e.message?.take(48).orEmpty(),
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun requestInteractiveLogin(): Boolean = withContext(Dispatchers.IO) {
        if (!nativeLoaded || startedPort <= 0) return@withContext false
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$CONTROL_BASE/ts/relogin").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2000
                readTimeout = 4000
                doOutput = true
            }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun logout(): Boolean = withContext(Dispatchers.IO) {
        if (!nativeLoaded || startedPort <= 0) return@withContext false
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$CONTROL_BASE/ts/logout").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2000
                readTimeout = 4000
                doOutput = true
            }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Fetches a remote Tailnet HTTP URL via the in-process `tsnet` userspace WireGuard tunnel.
     * Returns Pair(httpCode, body) or null if embedded Tailscale is not running.
     */
    fun fetchViaEmbeddedSync(targetUrl: String, token: String, timeoutMs: Int = 3500): Pair<Int, String>? {
        if (!nativeLoaded || startedPort <= 0) return null
        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(targetUrl, "UTF-8")
            conn = (URL("$CONTROL_BASE/ts/fetch?url=$encoded").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1000
                readTimeout = timeoutMs
                useCaches = false
                if (token.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            val code = conn.responseCode
            if (code == 503) return null // tsnet not in Running state yet
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use { r -> r.readText() } }.orEmpty()
            return code to body
        } catch (_: Exception) {
            return null
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun discoverTailnetPeers(port: Int = 9847): List<TailnetPeerDiscovery> = withContext(Dispatchers.IO) {
        if (!nativeLoaded || startedPort <= 0) return@withContext emptyList()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$CONTROL_BASE/ts/discover?port=$port").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1500
                readTimeout = 6500
                useCaches = false
            }
            val code = conn.responseCode
            if (code !in 200..299) return@withContext emptyList()
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val root = JSONObject(body)
            val arr = root.optJSONArray("peers") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        TailnetPeerDiscovery(
                            name = o.optString("name", ""),
                            dnsName = o.optString("dns_name", ""),
                            ip = o.optString("ip", ""),
                            os = o.optString("os", ""),
                            online = o.optBoolean("online", false),
                            hasFlipPulse = o.optBoolean("has_flippulse", false),
                            hostName = o.optString("host_name", ""),
                            lanIp = o.optString("lan_ip", ""),
                            ramPct = o.optDouble("ram_pct", 0.0),
                            cpuPct = o.optDouble("cpu_pct", 0.0),
                            activeAi = o.optInt("active_ai", 0),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }
}
