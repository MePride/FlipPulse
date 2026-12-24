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

    suspend fun fetchSingleAndCache(context: Context, host: HostConfig): HostState = withContext(Dispatchers.IO) {
        val baseUrl = host.url.trim().trimEnd('/')
        if (baseUrl.isBlank()) {
            val err = "未配置地址"
            PulsePrefs.saveHostError(context, host.id, err)
            return@withContext HostState(host, null, err, 0L)
        }

        var conn: HttpURLConnection? = null
        try {
            val endpoint = URL("$baseUrl/api/status")
            conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3500
                readTimeout = 3500
                useCaches = false
                if (host.token.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${host.token}")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = "HTTP $code"
                PulsePrefs.saveHostError(context, host.id, err)
                val cached = PulsePrefs.getHostStates(context).firstOrNull { it.config.id == host.id }
                return@withContext HostState(host, cached?.snapshot, err, cached?.lastSyncMs ?: 0L)
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val snapshot = TelemetrySnapshot.fromJson(body)
            PulsePrefs.saveHostSuccess(context, host.id, body)
            HostState(host, snapshot, "", System.currentTimeMillis())
        } catch (e: Exception) {
            val err = e.message?.take(50) ?: e.javaClass.simpleName
            PulsePrefs.saveHostError(context, host.id, err)
            val cached = PulsePrefs.getHostStates(context).firstOrNull { it.config.id == host.id }
            HostState(host, cached?.snapshot, err, cached?.lastSyncMs ?: 0L)
        } finally {
            conn?.disconnect()
        }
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
