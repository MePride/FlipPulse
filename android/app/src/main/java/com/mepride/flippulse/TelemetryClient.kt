package com.mepride.flippulse

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object TelemetryClient {

    /** Polls all configured computers concurrently in parallel (via Embedded tsnet -> Direct -> LAN fallback). */
    suspend fun fetchAllAndCache(context: Context): List<HostState> = withContext(Dispatchers.IO) {
        val hosts = PulsePrefs.getHosts(context)
        if (hosts.isEmpty()) return@withContext emptyList()

        if (PulsePrefs.isEmbeddedTsEnabled(context)) {
            EmbeddedTailscale.ensureStarted(context)
        }

        coroutineScope {
            hosts.map { cfg ->
                async { fetchSingleAndCache(context, cfg) }
            }.awaitAll()
        }
    }

    private fun httpGetStatusDirect(baseUrl: String, token: String, timeoutMs: Int): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        try {
            val endpoint = URL("$baseUrl/api/status")
            conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                if (token.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return code to ""
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            return code to body
        } finally {
            conn?.disconnect()
        }
    }

    private fun isTailscaleCgnatUrl(baseUrl: String): Boolean {
        val host = runCatching { URL(baseUrl).host }.getOrNull().orEmpty()
        if (host.endsWith(".ts.net", ignoreCase = true)) return true
        val parts = host.split(".")
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return a == 100 && b in 64..127
    }

    private fun buildLanUrl(primaryUrl: String, lanIp: String): String {
        if (lanIp.isBlank()) return ""
        val parsed = runCatching { URL(primaryUrl) }.getOrNull()
        val scheme = parsed?.protocol ?: "http"
        val port = if (parsed != null && parsed.port > 0) parsed.port else 9847
        return "$scheme://$lanIp:$port"
    }

    suspend fun fetchSingleAndCache(context: Context, host: HostConfig): HostState = withContext(Dispatchers.IO) {
        val primaryUrl = host.url.trim().trimEnd('/')
        if (primaryUrl.isBlank()) {
            val err = "未配置地址"
            PulsePrefs.saveHostError(context, host.id, err)
            return@withContext HostState(host, null, err, 0L)
        }

        val lanFallback = PulsePrefs.getHostLanUrl(context, host.id)
        var lastError = ""

        // 1. If we're on local Wi-Fi and have a cached LAN URL, try LAN ultra-fast (850ms) first when Tailscale isn't active
        val embeddedEnabled = PulsePrefs.isEmbeddedTsEnabled(context)
        if (isTailscaleCgnatUrl(primaryUrl) && embeddedEnabled) {
            val embeddedRes = EmbeddedTailscale.fetchViaEmbeddedSync("$primaryUrl/api/status", host.token, 3500)
            if (embeddedRes != null && embeddedRes.first in 200..299) {
                runCatching { TelemetrySnapshot.fromJson(embeddedRes.second) }.getOrNull()?.let { snap ->
                    PulsePrefs.saveHostSuccess(context, host.id, embeddedRes.second)
                    if (snap.lanIp.isNotBlank()) {
                        PulsePrefs.saveHostLanUrl(context, host.id, buildLanUrl(primaryUrl, snap.lanIp))
                    }
                    return@withContext HostState(host, snap, "", System.currentTimeMillis())
                }
            } else if (embeddedRes != null) {
                lastError = "TS HTTP ${embeddedRes.first}"
            }
        }

        // 2. Try direct system socket (covers direct LAN URLs OR external Tailscale app) + cached LAN fallback
        val directCandidates = buildList {
            if (lanFallback.isNotBlank() && isTailscaleCgnatUrl(primaryUrl)) {
                add(lanFallback to 1000)
                add(primaryUrl to 2200)
            } else {
                add(primaryUrl to 2200)
                if (lanFallback.isNotBlank() && !lanFallback.equals(primaryUrl, ignoreCase = true)) {
                    add(lanFallback to 1400)
                }
            }
        }

        for ((baseUrl, timeoutMs) in directCandidates) {
            try {
                val (code, body) = httpGetStatusDirect(baseUrl, host.token, timeoutMs)
                if (code !in 200..299) {
                    lastError = "HTTP $code"
                    continue
                }
                val snapshot = TelemetrySnapshot.fromJson(body)
                PulsePrefs.saveHostSuccess(context, host.id, body)
                if (snapshot.lanIp.isNotBlank()) {
                    val discoveredLan = buildLanUrl(primaryUrl, snapshot.lanIp)
                    if (discoveredLan.isNotBlank()) {
                        PulsePrefs.saveHostLanUrl(context, host.id, discoveredLan)
                    }
                }
                return@withContext HostState(host, snapshot, "", System.currentTimeMillis())
            } catch (e: Exception) {
                lastError = e.message?.take(50) ?: e.javaClass.simpleName
            }
        }

        PulsePrefs.saveHostError(context, host.id, lastError.ifBlank { "连接失败" })
        val cached = PulsePrefs.getHostStates(context).firstOrNull { it.config.id == host.id }
        HostState(host, cached?.snapshot, lastError.ifBlank { "连接失败" }, cached?.lastSyncMs ?: 0L)
    }

    suspend fun fetchAndCache(context: Context): Result<TelemetrySnapshot> {
        val states = fetchAllAndCache(context)
        if (states.isEmpty()) {
            return Result.failure(IllegalStateException("未配置电脑节点"))
        }
        val activeId = PulsePrefs.getActiveHostId(context)
        val active = states.firstOrNull { it.config.id == activeId } ?: states.first()
        return if (active.snapshot != null && active.error.isBlank()) {
            Result.success(active.snapshot)
        } else {
            Result.failure(RuntimeException(active.error.ifBlank { "离线" }))
        }
    }
}
