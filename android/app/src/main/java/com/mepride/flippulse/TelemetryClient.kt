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

    /** Polls all configured Tailscale computers concurrently in parallel. */
    suspend fun fetchAllAndCache(context: Context): List<HostState> = withContext(Dispatchers.IO) {
        val hosts = PulsePrefs.getHosts(context)
        if (hosts.isEmpty()) return@withContext emptyList()

        coroutineScope {
            hosts.map { cfg ->
                async { fetchSingleAndCache(context, cfg) }
            }.awaitAll()
        }
    }

    private fun httpGetStatus(baseUrl: String, token: String, timeoutMs: Int): Pair<Int, String> {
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

        val candidates = buildList {
            add(primaryUrl to 2500)
            val lanFallback = PulsePrefs.getHostLanUrl(context, host.id)
            if (lanFallback.isNotBlank() && !lanFallback.equals(primaryUrl, ignoreCase = true)) {
                add(lanFallback to 1500)
            }
        }

        var lastError = ""
        for ((baseUrl, timeoutMs) in candidates) {
            try {
                val (code, body) = httpGetStatus(baseUrl, host.token, timeoutMs)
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
            return Result.failure(IllegalStateException("未配置 Tailscale 地址"))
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
