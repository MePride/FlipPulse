package com.mepride.flippulse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object PulsePrefs {
    private const val PREFS_NAME = "flippulse_prefs"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_TOKEN = "token"
    private const val KEY_HOSTS_JSON = "hosts_json"
    private const val KEY_ACTIVE_HOST_ID = "active_host_id"
    private const val KEY_LIVE_MONITOR = "live_monitor"
    private const val KEY_KEEP_AWAKE = "keep_awake"
    private const val KEY_COVER_AUTO_SHOW = "cover_auto_show"
    private const val KEY_BURN_IN_GUARD = "burn_in_guard"
    private const val KEY_EMBEDDED_TS = "embedded_ts_enabled"
    private const val KEY_EMBEDDED_TS_HOST = "embedded_ts_hostname"
    private const val KEY_ROTATION_DEG = "rotation_deg"
    private const val KEY_THEME = "cover_theme"
    private const val KEY_LAST_JSON = "last_json"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // -------------------------------------------------------------------------
    // Multi-Host Fleet Configuration (auto-migrates legacy single server_url)
    // -------------------------------------------------------------------------

    fun getHosts(context: Context): List<HostConfig> {
        val sp = prefs(context)
        val raw = sp.getString(KEY_HOSTS_JSON, null)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val url = o.optString("url", "").trim().trimEnd('/')
                        if (url.isBlank()) continue
                        add(
                            HostConfig(
                                id = o.optString("id", "").ifBlank { "host-${i + 1}" },
                                name = o.optString("name", "").trim(),
                                url = url,
                                token = o.optString("token", "").trim(),
                            )
                        )
                    }
                }
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }

        // Seamless migration from single-host v0.1..v0.4 prefs
        val legacyUrl = sp.getString(KEY_SERVER_URL, "")?.trim()?.trimEnd('/').orEmpty()
        if (legacyUrl.isBlank()) return emptyList()
        val legacyToken = sp.getString(KEY_TOKEN, "")?.trim().orEmpty()
        val cachedSnap = runCatching {
            sp.getString(KEY_LAST_JSON, null)?.let { TelemetrySnapshot.fromJson(it) }
        }.getOrNull()
        val migratedName = cachedSnap?.hostName
            ?.replace("Prides-", "", ignoreCase = true)
            ?.replace('-', ' ')
            ?.trim()
            ?.ifBlank { "Mac Studio" }
            ?: "Mac Studio"

        val migrated = HostConfig(
            id = "host-1",
            name = migratedName,
            url = legacyUrl,
            token = legacyToken,
        )
        saveHosts(context, listOf(migrated))
        // Copy legacy cache under host-1
        val legacyJson = sp.getString(KEY_LAST_JSON, null)
        if (!legacyJson.isNullOrBlank()) {
            sp.edit()
                .putString(hostJsonKey(migrated.id), legacyJson)
                .putString(hostErrKey(migrated.id), sp.getString(KEY_LAST_ERROR, "").orEmpty())
                .putLong(hostSyncKey(migrated.id), sp.getLong(KEY_LAST_SYNC_MS, 0L))
                .putString(KEY_ACTIVE_HOST_ID, migrated.id)
                .apply()
        }
        return listOf(migrated)
    }

    fun saveHosts(context: Context, hosts: List<HostConfig>) {
        val arr = JSONArray()
        for (h in hosts) {
            arr.put(
                JSONObject().apply {
                    put("id", h.id)
                    put("name", h.name.trim())
                    put("url", h.url.trim().trimEnd('/'))
                    put("token", h.token.trim())
                }
            )
        }
        val sp = prefs(context)
        val curActive = sp.getString(KEY_ACTIVE_HOST_ID, "").orEmpty()
        val validActive = if (hosts.any { it.id == curActive }) curActive else hosts.firstOrNull()?.id.orEmpty()
        val first = hosts.firstOrNull()
        sp.edit()
            .putString(KEY_HOSTS_JSON, arr.toString())
            .putString(KEY_ACTIVE_HOST_ID, validActive)
            .putString(KEY_SERVER_URL, first?.url.orEmpty())
            .putString(KEY_TOKEN, first?.token.orEmpty())
            .apply()
    }

    fun addHost(context: Context, name: String, url: String, token: String = ""): HostConfig {
        val cleanUrl = normalizeUrl(url)
        val existing = getHosts(context).toMutableList()
        val sameIdx = existing.indexOfFirst { it.url.equals(cleanUrl, ignoreCase = true) }
        val host = if (sameIdx >= 0) {
            val prev = existing[sameIdx]
            prev.copy(
                name = name.trim().ifBlank { prev.name },
                url = cleanUrl,
                token = token.trim(),
            ).also { existing[sameIdx] = it }
        } else {
            HostConfig(
                id = "host-${UUID.randomUUID().toString().take(8)}",
                name = name.trim().ifBlank { guessNameFromUrl(cleanUrl) },
                url = cleanUrl,
                token = token.trim(),
            ).also { existing.add(it) }
        }
        saveHosts(context, existing)
        return host
    }

    fun removeHost(context: Context, hostId: String) {
        val updated = getHosts(context).filterNot { it.id == hostId }
        val sp = prefs(context)
        sp.edit()
            .remove(hostJsonKey(hostId))
            .remove(hostErrKey(hostId))
            .remove(hostSyncKey(hostId))
            .apply()
        saveHosts(context, updated)
    }

    fun getActiveHostId(context: Context): String {
        val hosts = getHosts(context)
        if (hosts.isEmpty()) return ""
        val saved = prefs(context).getString(KEY_ACTIVE_HOST_ID, "").orEmpty()
        return if (hosts.any { it.id == saved }) saved else hosts.first().id
    }

    fun setActiveHostId(context: Context, hostId: String) {
        val hosts = getHosts(context)
        if (hosts.any { it.id == hostId }) {
            prefs(context).edit().putString(KEY_ACTIVE_HOST_ID, hostId).apply()
        }
    }

    fun stepActiveHost(context: Context, delta: Int): String {
        val hosts = getHosts(context)
        if (hosts.size <= 1) return hosts.firstOrNull()?.id.orEmpty()
        val curId = getActiveHostId(context)
        val curIdx = hosts.indexOfFirst { it.id == curId }.coerceAtLeast(0)
        val nextIdx = ((curIdx + delta) % hosts.size + hosts.size) % hosts.size
        val nextId = hosts[nextIdx].id
        setActiveHostId(context, nextId)
        return nextId
    }

    fun saveHostSuccess(context: Context, hostId: String, rawJson: String) {
        val now = System.currentTimeMillis()
        val editor = prefs(context).edit()
            .putString(hostJsonKey(hostId), rawJson)
            .putString(hostErrKey(hostId), "")
            .putLong(hostSyncKey(hostId), now)
        if (hostId == getActiveHostId(context)) {
            editor.putString(KEY_LAST_JSON, rawJson)
                .putString(KEY_LAST_ERROR, "")
                .putLong(KEY_LAST_SYNC_MS, now)
        }
        editor.apply()
    }

    fun saveHostError(context: Context, hostId: String, message: String) {
        val editor = prefs(context).edit()
            .putString(hostErrKey(hostId), message)
        if (hostId == getActiveHostId(context)) {
            editor.putString(KEY_LAST_ERROR, message)
        }
        editor.apply()
    }

    fun getHostStates(context: Context): List<HostState> {
        val sp = prefs(context)
        return getHosts(context).map { cfg ->
            val raw = sp.getString(hostJsonKey(cfg.id), null)
            val snap = raw?.let { runCatching { TelemetrySnapshot.fromJson(it) }.getOrNull() }
            HostState(
                config = cfg,
                snapshot = snap,
                error = sp.getString(hostErrKey(cfg.id), "").orEmpty(),
                lastSyncMs = sp.getLong(hostSyncKey(cfg.id), 0L),
            )
        }
    }

    fun getActiveHostState(context: Context): HostState? {
        val states = getHostStates(context)
        if (states.isEmpty()) return null
        val activeId = getActiveHostId(context)
        return states.firstOrNull { it.config.id == activeId } ?: states.first()
    }

    // Legacy single-host accessors (kept for compatibility with widget/service)
    fun getServerUrl(context: Context): String =
        getHosts(context).firstOrNull()?.url ?: prefs(context).getString(KEY_SERVER_URL, "")?.trim().orEmpty()

    fun setServerUrl(context: Context, url: String) {
        val clean = normalizeUrl(url)
        val hosts = getHosts(context).toMutableList()
        if (hosts.isEmpty()) {
            if (clean.isNotBlank()) addHost(context, "Mac Studio", clean, getToken(context))
        } else {
            val activeId = getActiveHostId(context)
            val idx = hosts.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
            hosts[idx] = hosts[idx].copy(url = clean)
            saveHosts(context, hosts)
        }
    }

    fun getToken(context: Context): String =
        getHosts(context).firstOrNull()?.token ?: prefs(context).getString(KEY_TOKEN, "")?.trim().orEmpty()

    fun setToken(context: Context, token: String) {
        val hosts = getHosts(context).toMutableList()
        if (hosts.isNotEmpty()) {
            val activeId = getActiveHostId(context)
            val idx = hosts.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
            hosts[idx] = hosts[idx].copy(token = token.trim())
            saveHosts(context, hosts)
        } else {
            prefs(context).edit().putString(KEY_TOKEN, token.trim()).apply()
        }
    }

    fun isLiveMonitorEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LIVE_MONITOR, false)

    fun setLiveMonitorEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LIVE_MONITOR, enabled).apply()
    }

    fun isKeepAwakeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KEEP_AWAKE, true)

    fun setKeepAwakeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_AWAKE, enabled).apply()
    }

    fun isCoverAutoShowEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_COVER_AUTO_SHOW, true)

    fun setCoverAutoShowEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_COVER_AUTO_SHOW, enabled).apply()
    }

    fun isBurnInGuardEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BURN_IN_GUARD, true)

    fun setBurnInGuardEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BURN_IN_GUARD, enabled).apply()
    }

    fun isEmbeddedTsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_EMBEDDED_TS, false)

    fun setEmbeddedTsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_EMBEDDED_TS, enabled).apply()
    }

    fun getEmbeddedTsHostname(context: Context): String =
        prefs(context).getString(KEY_EMBEDDED_TS_HOST, "")?.trim().orEmpty()

    fun setEmbeddedTsHostname(context: Context, name: String) {
        prefs(context).edit().putString(KEY_EMBEDDED_TS_HOST, name.trim()).apply()
    }

    fun addOrUpdateDiscoveredNode(context: Context, node: DiscoveredNode): HostConfig {
        val added = addHost(context, node.displayName, node.primaryUrl, "")
        if (node.lanUrl.isNotBlank()) {
            saveHostLanUrl(context, added.id, node.lanUrl)
        }
        return added
    }

    fun getRotationDegrees(context: Context): Int =
        prefs(context).getInt(KEY_ROTATION_DEG, 0)

    fun setRotationDegrees(context: Context, deg: Int) {
        prefs(context).edit().putInt(KEY_ROTATION_DEG, ((deg % 360) + 360) % 360).apply()
    }

    fun getTheme(context: Context): CoverTheme {
        val raw = prefs(context).getString(KEY_THEME, CoverTheme.NOTHING_DOT.id)
        return CoverTheme.fromId(raw)
    }

    fun setTheme(context: Context, theme: CoverTheme) {
        prefs(context).edit().putString(KEY_THEME, theme.id).apply()
    }

    fun toggleTheme(context: Context): CoverTheme {
        val next = getTheme(context).next()
        setTheme(context, next)
        return next
    }

    fun getCachedSnapshot(context: Context): TelemetrySnapshot? =
        getActiveHostState(context)?.snapshot ?: run {
            val raw = prefs(context).getString(KEY_LAST_JSON, null) ?: return null
            runCatching { TelemetrySnapshot.fromJson(raw) }.getOrNull()
        }

    fun getLastError(context: Context): String =
        getActiveHostState(context)?.error ?: prefs(context).getString(KEY_LAST_ERROR, "").orEmpty()

    fun getLastSyncMs(context: Context): Long =
        getActiveHostState(context)?.lastSyncMs ?: prefs(context).getLong(KEY_LAST_SYNC_MS, 0L)

    fun saveHostLanUrl(context: Context, hostId: String, lanUrl: String) {
        if (lanUrl.isBlank()) return
        prefs(context).edit().putString(hostLanKey(hostId), lanUrl.trim().trimEnd('/')).apply()
    }

    fun getHostLanUrl(context: Context, hostId: String): String =
        prefs(context).getString(hostLanKey(hostId), "")?.trim().orEmpty()

    private fun hostJsonKey(id: String) = "host_json_$id"
    private fun hostErrKey(id: String) = "host_err_$id"
    private fun hostSyncKey(id: String) = "host_sync_$id"
    private fun hostLanKey(id: String) = "host_lan_$id"

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        return if (Regex(":\\d+$").containsMatchIn(withScheme)) withScheme else "$withScheme:9847"
    }

    private fun guessNameFromUrl(url: String): String {
        val host = url.removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':')
        return host.ifBlank { "Node" }
    }
}
