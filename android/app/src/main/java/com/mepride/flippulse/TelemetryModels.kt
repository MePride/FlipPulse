package com.mepride.flippulse

import org.json.JSONObject

data class TelemetrySnapshot(
    val timestamp: Long,
    val hostName: String,
    val tailscaleIp: String,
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
    val rexSessionCount: Int,
    val rexBlockCount: Int,
    val agents: List<AgentInfo>,
    val tasks: List<TaskInfo>,
    val agentsActive: Int,
    val tasksRunning: Int,
    val tasksWaiting: Int,
    val tasksError: Int,
) {
    companion object {
        fun fromJson(raw: String): TelemetrySnapshot {
            val root = JSONObject(raw)
            val host = root.optJSONObject("host") ?: JSONObject()
            val mem = root.optJSONObject("memory") ?: JSONObject()
            val cpu = root.optJSONObject("cpu") ?: JSONObject()
            val rex = root.optJSONObject("rex") ?: JSONObject()
            val summary = root.optJSONObject("summary") ?: JSONObject()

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

            return TelemetrySnapshot(
                timestamp = root.optLong("timestamp", System.currentTimeMillis() / 1000L),
                hostName = host.optString("name", "Mac"),
                tailscaleIp = host.optString("tailscale_ip", ""),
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
                rexSessionCount = rex.optInt("session_count", 0),
                rexBlockCount = rex.optInt("block_count", 0),
                agents = agents,
                tasks = tasks,
                agentsActive = summary.optInt("agents_active", agents.count { it.status == "active" }),
                tasksRunning = summary.optInt("tasks_running", tasks.count { it.status == "running" }),
                tasksWaiting = summary.optInt("tasks_waiting", tasks.count { it.status == "waiting" }),
                tasksError = summary.optInt("tasks_error", tasks.count { it.status == "error" }),
            )
        }
    }
}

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
