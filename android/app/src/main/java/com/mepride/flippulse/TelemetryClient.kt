package com.mepride.flippulse

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object TelemetryClient {
    suspend fun fetchAndCache(context: Context): Result<TelemetrySnapshot> = withContext(Dispatchers.IO) {
        val baseUrl = PulsePrefs.getServerUrl(context)
        if (baseUrl.isBlank()) {
            val err = "未配置 Tailscale 地址"
            PulsePrefs.saveError(context, err)
            return@withContext Result.failure(IllegalStateException(err))
        }

        val token = PulsePrefs.getToken(context)
        var conn: HttpURLConnection? = null
        try {
            val endpoint = URL("$baseUrl/api/status")
            conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                useCaches = false
                if (token.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = "HTTP $code"
                PulsePrefs.saveError(context, err)
                return@withContext Result.failure(RuntimeException(err))
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val snapshot = TelemetrySnapshot.fromJson(body)
            PulsePrefs.saveSuccess(context, body)
            Result.success(snapshot)
        } catch (e: Exception) {
            val err = e.message?.take(60) ?: e.javaClass.simpleName
            PulsePrefs.saveError(context, err)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }
}
