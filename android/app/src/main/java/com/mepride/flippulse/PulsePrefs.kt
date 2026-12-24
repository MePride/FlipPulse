package com.mepride.flippulse

import android.content.Context

object PulsePrefs {
    private const val PREFS_NAME = "flippulse_prefs"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_TOKEN = "token"
    private const val KEY_LIVE_MONITOR = "live_monitor"
    private const val KEY_KEEP_AWAKE = "keep_awake"
    private const val KEY_COVER_AUTO_SHOW = "cover_auto_show"
    private const val KEY_BURN_IN_GUARD = "burn_in_guard"
    private const val KEY_ROTATION_DEG = "rotation_deg"
    private const val KEY_THEME = "cover_theme"
    private const val KEY_LAST_JSON = "last_json"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getServerUrl(context: Context): String =
        prefs(context).getString(KEY_SERVER_URL, "")?.trim().orEmpty()

    fun setServerUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_SERVER_URL, url.trim().trimEnd('/')).apply()
    }

    fun getToken(context: Context): String =
        prefs(context).getString(KEY_TOKEN, "")?.trim().orEmpty()

    fun setToken(context: Context, token: String) {
        prefs(context).edit().putString(KEY_TOKEN, token.trim()).apply()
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

    fun getRotationDegrees(context: Context): Int =
        prefs(context).getInt(KEY_ROTATION_DEG, 0)

    fun setRotationDegrees(context: Context, deg: Int) {
        prefs(context).edit().putInt(KEY_ROTATION_DEG, ((deg % 360) + 360) % 360).apply()
    }

    fun getTheme(context: Context): CoverTheme {
        val raw = prefs(context).getString(KEY_THEME, CoverTheme.APPLE_GLASS.id)
        return CoverTheme.fromId(raw)
    }

    fun setTheme(context: Context, theme: CoverTheme) {
        prefs(context).edit().putString(KEY_THEME, theme.id).apply()
    }

    fun toggleTheme(context: Context): CoverTheme {
        val next = if (getTheme(context) == CoverTheme.APPLE_GLASS) {
            CoverTheme.NOTHING_DOT
        } else {
            CoverTheme.APPLE_GLASS
        }
        setTheme(context, next)
        return next
    }

    fun saveSuccess(context: Context, rawJson: String) {
        prefs(context).edit()
            .putString(KEY_LAST_JSON, rawJson)
            .putString(KEY_LAST_ERROR, "")
            .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
            .apply()
    }

    fun saveError(context: Context, message: String) {
        prefs(context).edit()
            .putString(KEY_LAST_ERROR, message)
            .apply()
    }

    fun getCachedSnapshot(context: Context): TelemetrySnapshot? {
        val raw = prefs(context).getString(KEY_LAST_JSON, null) ?: return null
        return runCatching { TelemetrySnapshot.fromJson(raw) }.getOrNull()
    }

    fun getLastError(context: Context): String =
        prefs(context).getString(KEY_LAST_ERROR, "").orEmpty()

    fun getLastSyncMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_MS, 0L)
}
