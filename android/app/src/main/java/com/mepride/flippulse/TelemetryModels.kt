package com.mepride.flippulse

import org.json.JSONObject
import kotlin.math.roundToInt

data class HostConfig(
    val id: String,
    val name: String,
    val url: String,
    val token: String = "",
)

data class HostState(
    val config: HostConfig,
    val snapshot: TelemetrySnapshot?,
    val error: String = "",
    val lastSyncMs: Long = 0L,
) {
    val isOnline: Boolean get() = snapshot != null && error.isBlank()

    val shortName: String
        get() {
            val raw = config.name.trim().ifBlank { snapshot?.hostName?.trim().orEmpty() }
            if (raw.isBlank()) return "HOST"
            return raw
                .replace("Prides-", "", ignoreCase = true)
                .replace('-', ' ')
                .trim()
                .ifEmpty { "HOST" }
        }

    val ramPct: Int get() = snapshot?.memUsedPercent?.roundToInt()?.coerceIn(0, 100) ?: 0
    val cpuPct: Int get() = snapshot?.cpuUsagePercent?.roundToInt()?.coerceIn(0, 100) ?: 0
    val activeAiCount: Int
        get() {
            val s = snapshot ?: return 0
            val qActive = s.quotas.count { it.status.equals("active", true) || it.activeCount > 0 }
            val sRunning = s.sessions.count { it.status.equals("running", true) || it.status.equals("active", true) }
            return maxOf(s.agentsActive, qActive, sRunning)
        }
}

data class TelemetrySnapshot(
    val version: Int,
    val timestamp: Long,
    val hostName: String,
    val tailscaleIp: String,
    val lanIp: String,
    val uptimeSec: Long,
    val memTotalGb: Double,
    val memUsedGb: Double,
    val memFreeGb: Double,
    val memUsedPercent: Double,
    val memPressure: String,
    val memWiredGb: Double,
    val memCompressedGb: Double,
    val swapUsedMb: Int,
    val cpuCores: Int,
    val cpuUsagePercent: Double,
    val load1m: Double,
    val diskTotalGb: Double,
    val diskUsedGb: Double,
    val diskUsedPercent: Double?,
    val rexSessionCount: Int,
    val rexBlockCount: Int,
    val quotas: List<AiQuotaInfo>,
    val sessions: List<SessionInfo>,
    val agents: List<AgentInfo>,
    val tasks: List<TaskInfo>,
    val agentsActive: Int,
    val tasksRunning: Int,
    val tasksWaiting: Int,
    val tasksError: Int,
) {
    fun quotaById(id: String): AiQuotaInfo? = quotas.firstOrNull { it.id.equals(id, ignoreCase = true) }

    companion object {
        fun fromJson(raw: String): TelemetrySnapshot {
            val root = JSONObject(raw)
            val host = root.optJSONObject("host") ?: JSONObject()
            val mem = root.optJSONObject("memory") ?: JSONObject()
            val cpu = root.optJSONObject("cpu") ?: JSONObject()
            val disk = root.optJSONObject("disk")
            val rex = root.optJSONObject("rex") ?: JSONObject()
            val summary = root.optJSONObject("summary") ?: JSONObject()

            val quotas = buildList {
                val arr = root.optJSONArray("ai_quotas")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val rem = if (o.isNull("remaining_percent")) null else o.optDouble("remaining_percent")
                        val wRem = if (o.isNull("weekly_remaining_percent")) null else o.optDouble("weekly_remaining_percent")
                        val mRem = if (o.isNull("monthly_remaining_percent")) null else o.optDouble("monthly_remaining_percent")
                        add(
                            AiQuotaInfo(
                                id = o.optString("id", ""),
                                name = o.optString("name", "AI"),
                                remainingPercent = rem ?: wRem ?: mRem,
                                weeklyRemainingPercent = wRem,
                                weeklyLabel = o.optString("weekly_label", ""),
                                weeklyReset = o.optString("weekly_reset", ""),
                                monthlyRemainingPercent = mRem,
                                monthlyLabel = o.optString("monthly_label", ""),
                                status = o.optString("status", "idle"),
                                subLabel = o.optString("sub_label", ""),
                                resetLabel = o.optString("reset_label", ""),
                                activeCount = o.optInt("active_count", 0),
                                cpuPct = o.optDouble("cpu_pct", 0.0),
                                memMb = o.optInt("mem_mb", 0),
                            )
                        )
                    }
                }
            }

            val sessions = buildList {
                val arr = root.optJSONArray("sessions")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            SessionInfo(
                                id = o.optString("id", ""),
                                icon = o.optString("icon", "terminal"),
                                agent = o.optString("agent", "AI"),
                                title = o.optString("title", "Session"),
                                status = o.optString("status", "idle"),
                                metric = o.optString("metric", ""),
                                progress = if (o.isNull("progress")) null else o.optInt("progress"),
                            )
                        )
                    }
                }
            }

            val agents = buildList {
                val arr = root.optJSONArray("ai_agents")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            AgentInfo(
                                name = o.optString("name", "AI"),
                                status = o.optString("status", "running"),
                                instances = o.optInt("instances", 1),
                                cpuPct = o.optDouble("cpu_pct", 0.0),
                                memMb = o.optInt("mem_mb", 0),
                                detail = o.optString("detail", ""),
                            )
                        )
                    }
                }
            }

            val tasks = buildList {
                val arr = root.optJSONArray("tasks")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            TaskInfo(
                                id = o.optString("id", ""),
                                title = o.optString("title", "Task"),
                                agent = o.optString("agent", "AI"),
                                status = o.optString("status", "running"),
                                progress = if (o.isNull("progress")) null else o.optInt("progress"),
                                detail = o.optString("detail", ""),
                            )
                        )
                    }
                }
            }

            val diskPct = if (disk != null && !disk.isNull("used_percent")) disk.optDouble("used_percent") else null

            return TelemetrySnapshot(
                version = root.optInt("version", 1),
                timestamp = root.optLong("timestamp", System.currentTimeMillis() / 1000L),
                hostName = host.optString("name", "Mac"),
                tailscaleIp = host.optString("tailscale_ip", ""),
                lanIp = host.optString("lan_ip", ""),
                uptimeSec = host.optLong("uptime_sec", 0L),
                memTotalGb = mem.optDouble("total_gb", 0.0),
                memUsedGb = mem.optDouble("used_gb", 0.0),
                memFreeGb = mem.optDouble("free_gb", 0.0),
                memUsedPercent = mem.optDouble("used_percent", 0.0),
                memPressure = mem.optString("pressure", "normal"),
                memWiredGb = mem.optDouble("wired_gb", 0.0),
                memCompressedGb = mem.optDouble("compressed_gb", 0.0),
                swapUsedMb = mem.optInt("swap_used_mb", 0),
                cpuCores = cpu.optInt("cores", 0),
                cpuUsagePercent = cpu.optDouble("usage_percent", 0.0),
                load1m = cpu.optDouble("load_1m", 0.0),
                diskTotalGb = disk?.optDouble("total_gb", 0.0) ?: 0.0,
                diskUsedGb = disk?.optDouble("used_gb", 0.0) ?: 0.0,
                diskUsedPercent = diskPct,
                rexSessionCount = rex.optInt("session_count", 0),
                rexBlockCount = rex.optInt("block_count", 0),
                quotas = quotas,
                sessions = sessions,
                agents = agents,
                tasks = tasks,
                agentsActive = summary.optInt("agents_active", quotas.count { it.status == "active" }),
                tasksRunning = summary.optInt("sessions_running", summary.optInt("tasks_running", sessions.count { it.status == "running" })),
                tasksWaiting = summary.optInt("sessions_waiting", summary.optInt("tasks_waiting", sessions.count { it.status == "waiting" })),
                tasksError = summary.optInt("sessions_error", summary.optInt("tasks_error", sessions.count { it.status == "error" })),
            )
        }
    }
}

data class AiQuotaInfo(
    val id: String,
    val name: String,
    val remainingPercent: Double?,
    val weeklyRemainingPercent: Double? = null,
    val weeklyLabel: String = "",
    val weeklyReset: String = "",
    val monthlyRemainingPercent: Double? = null,
    val monthlyLabel: String = "",
    val status: String,
    val subLabel: String,
    val resetLabel: String,
    val activeCount: Int,
    val cpuPct: Double,
    val memMb: Int,
) {
    fun primaryQuotaText(overridePct: Double? = null): String {
        val pct = overridePct ?: weeklyRemainingPercent ?: remainingPercent
        return when {
            weeklyLabel.isNotBlank() && overridePct == null -> weeklyLabel
            pct != null -> "周 ${pct.roundToInt()}%"
            else -> ""
        }
    }

    fun secondaryQuotaText(): String {
        if (monthlyLabel.isNotBlank()) return monthlyLabel
        if (monthlyRemainingPercent != null) return "月 ${monthlyRemainingPercent.roundToInt()}%"
        val tail = subLabel.substringAfter("·", "").trim()
        if (tail.isNotBlank()) return tail
        return resetLabel
    }

    fun compactDualText(overridePct: Double? = null): String {
        val w = primaryQuotaText(overridePct).replace(" ", "")
        val m = secondaryQuotaText().replace(" ", "")
        return when {
            w.isNotBlank() && m.isNotBlank() -> "$w · $m"
            w.isNotBlank() -> w
            m.isNotBlank() -> m
            else -> ""
        }
    }
}

data class SessionInfo(
    val id: String,
    val icon: String,
    val agent: String,
    val title: String,
    val status: String,
    val metric: String,
    val progress: Int?,
)

data class AgentInfo(
    val name: String,
    val status: String,
    val instances: Int,
    val cpuPct: Double,
    val memMb: Int,
    val detail: String,
)

data class TaskInfo(
    val id: String,
    val title: String,
    val agent: String,
    val status: String,
    val progress: Int?,
    val detail: String,
)
