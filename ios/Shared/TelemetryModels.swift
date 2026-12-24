import Foundation

struct HostConfig: Codable, Identifiable, Equatable, Hashable {
    let id: String
    var name: String
    var url: String
    var token: String

    init(id: String = "host-\(UUID().uuidString.prefix(8))", name: String, url: String, token: String = "") {
        self.id = id
        self.name = name
        self.url = url
        self.token = token
    }
}

struct HostState: Identifiable, Equatable {
    let config: HostConfig
    let snapshot: TelemetrySnapshot?
    let error: String
    let lastSyncDate: Date?

    var id: String { config.id }
    var isOnline: Bool { snapshot != nullValue && error.isEmpty }
    private var nullValue: TelemetrySnapshot? { nil }

    var shortName: String {
        let raw = config.name.trimmingCharacters(in: .whitespacesAndNewlines)
        let base = raw.isEmpty ? (snapshot?.host.name ?? "HOST") : raw
        let cleaned = base
            .replacingOccurrences(of: "Prides-", with: "", options: .caseInsensitive)
            .replacingOccurrences(of: "-", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? "HOST" : cleaned
    }

    var ramPct: Int { Int((snapshot?.memory.usedPercent ?? 0).rounded()).clamped(to: 0...100) }
    var cpuPct: Int { Int((snapshot?.cpu.usagePercent ?? 0).rounded()).clamped(to: 0...100) }
    var diskPct: Int { Int((snapshot?.disk?.usedPercent ?? 0).rounded()).clamped(to: 0...100) }

    var activeAiCount: Int {
        guard let s = snapshot else { return 0 }
        let qActive = s.aiQuotas.filter { $0.status.lowercased() == "active" || ($0.activeCount ?? 0) > 0 }.count
        let sActive = s.sessions.filter {
            let st = $0.status.lowercased()
            return st == "running" || st == "active"
        }.count
        return max(s.summary?.agentsActive ?? 0, qActive, sActive)
    }

    static func previewFleet() -> [HostState] {
        let now = Date()
        let macStudio = TelemetrySnapshot(
            version: 2,
            timestamp: Int(now.timeIntervalSince1970),
            host: .init(name: "Mac Studio", tailscaleIp: "100.x.x.1", uptimeSec: 86400),
            memory: .init(totalGb: 64, usedGb: 48.1, freeGb: 15.9, usedPercent: 75.2, pressure: "normal"),
            cpu: .init(cores: 10, usagePercent: 17, load1m: 2.1),
            disk: .init(totalGb: 1000, usedGb: 850, freeGb: 150, usedPercent: 85),
            aiQuotas: [
                .init(id: "antigravity", name: "Antigravity", remainingPercent: nil, status: "active", subLabel: "", activeCount: 1),
                .init(id: "codex", name: "Codex", remainingPercent: 49, status: "active", subLabel: "7d · $122", activeCount: 1),
                .init(id: "claude", name: "Claude", remainingPercent: nil, status: "idle", subLabel: "", activeCount: 0),
            ],
            sessions: [
                .init(id: "s1", icon: "antigravity", agent: "Antigravity", title: "Z Flip 6 Enable ADB", status: "running", metric: "881 stp"),
                .init(id: "s2", icon: "terminal", agent: "Rex", title: "Rex · Onboarding", status: "running", metric: "25B"),
                .init(id: "s3", icon: "antigravity", agent: "Antigravity", title: "OnePlus Pad 2 Pro", status: "idle", metric: "444 stp"),
                .init(id: "s4", icon: "codex", agent: "Codex", title: "FlipPulse iOS Duo", status: "running", metric: "12 stp"),
            ],
            summary: .init(agentsActive: 2, sessionsRunning: 3)
        )
        let mbp = TelemetrySnapshot(
            version: 2,
            timestamp: Int(now.timeIntervalSince1970),
            host: .init(name: "MBP M4", tailscaleIp: "100.x.x.2", uptimeSec: 42000),
            memory: .init(totalGb: 36, usedGb: 19.4, freeGb: 16.6, usedPercent: 54, pressure: "normal"),
            cpu: .init(cores: 12, usagePercent: 12, load1m: 1.4),
            disk: .init(totalGb: 1000, usedGb: 420, freeGb: 580, usedPercent: 42),
            aiQuotas: [
                .init(id: "antigravity", name: "Antigravity", remainingPercent: nil, status: "active", subLabel: "", activeCount: 1),
                .init(id: "codex", name: "Codex", remainingPercent: 72, status: "active", subLabel: "7d · $122", activeCount: 1),
                .init(id: "claude", name: "Claude", remainingPercent: nil, status: "idle", subLabel: "", activeCount: 0),
            ],
            sessions: [
                .init(id: "m1", icon: "codex", agent: "Codex", title: "SwiftUI Duo Layout", status: "running", metric: "42 stp"),
                .init(id: "m2", icon: "terminal", agent: "Rex", title: "Build Runner", status: "running", metric: "4B"),
            ],
            summary: .init(agentsActive: 2, sessionsRunning: 2)
        )
        let linux = TelemetrySnapshot(
            version: 2,
            timestamp: Int(now.timeIntervalSince1970),
            host: .init(name: "Linux 4090", tailscaleIp: "100.x.x.3", uptimeSec: 190000),
            memory: .init(totalGb: 128, usedGb: 87.0, freeGb: 41.0, usedPercent: 68, pressure: "normal"),
            cpu: .init(cores: 32, usagePercent: 42, load1m: 8.2),
            disk: .init(totalGb: 4000, usedGb: 2480, freeGb: 1520, usedPercent: 62),
            aiQuotas: [
                .init(id: "antigravity", name: "Antigravity", remainingPercent: nil, status: "idle", subLabel: "", activeCount: 0),
                .init(id: "codex", name: "Codex", remainingPercent: 49, status: "active", subLabel: "$122", activeCount: 1),
                .init(id: "claude", name: "Claude", remainingPercent: nil, status: "idle", subLabel: "", activeCount: 0),
            ],
            sessions: [
                .init(id: "l1", icon: "terminal", agent: "Rex", title: "vLLM Serving", status: "running", metric: "GPU 42%"),
            ],
            summary: .init(agentsActive: 1, sessionsRunning: 1)
        )
        let mini = TelemetrySnapshot(
            version: 2,
            timestamp: Int(now.timeIntervalSince1970),
            host: .init(name: "Mac Mini", tailscaleIp: "100.x.x.4", uptimeSec: 320000),
            memory: .init(totalGb: 24, usedGb: 7.4, freeGb: 16.6, usedPercent: 31, pressure: "normal"),
            cpu: .init(cores: 10, usagePercent: 4, load1m: 0.5),
            disk: .init(totalGb: 512, usedGb: 190, freeGb: 322, usedPercent: 37),
            aiQuotas: [
                .init(id: "antigravity", name: "Antigravity", remainingPercent: nil, status: "idle", subLabel: "", activeCount: 0),
                .init(id: "codex", name: "Codex", remainingPercent: 49, status: "idle", subLabel: "$122", activeCount: 0),
                .init(id: "claude", name: "Claude", remainingPercent: nil, status: "idle", subLabel: "", activeCount: 0),
            ],
            sessions: [],
            summary: .init(agentsActive: 0, sessionsRunning: 0)
        )
        return [
            HostState(config: HostConfig(id: "demo-1", name: "Mac Studio", url: "http://100.x.x.1:9847"), snapshot: macStudio, error: "", lastSyncDate: now),
            HostState(config: HostConfig(id: "demo-2", name: "MBP M4", url: "http://100.x.x.2:9847"), snapshot: mbp, error: "", lastSyncDate: now),
            HostState(config: HostConfig(id: "demo-3", name: "Linux 4090", url: "http://100.x.x.3:9847"), snapshot: linux, error: "", lastSyncDate: now),
            HostState(config: HostConfig(id: "demo-4", name: "Mac Mini", url: "http://100.x.x.4:9847"), snapshot: mini, error: "", lastSyncDate: now),
        ]
    }
}

struct TelemetrySnapshot: Codable, Equatable {
    struct HostInfo: Codable, Equatable {
        let name: String
        let tailscaleIp: String?
        let uptimeSec: Int?

        enum CodingKeys: String, CodingKey {
            case name
            case tailscaleIp = "tailscale_ip"
            case uptimeSec = "uptime_sec"
        }
    }

    struct MemoryInfo: Codable, Equatable {
        let totalGb: Double
        let usedGb: Double
        let freeGb: Double?
        let usedPercent: Double
        let pressure: String?

        enum CodingKeys: String, CodingKey {
            case totalGb = "total_gb"
            case usedGb = "used_gb"
            case freeGb = "free_gb"
            case usedPercent = "used_percent"
            case pressure
        }
    }

    struct CpuInfo: Codable, Equatable {
        let cores: Int?
        let usagePercent: Double
        let load1m: Double?

        enum CodingKeys: String, CodingKey {
            case cores
            case usagePercent = "usage_percent"
            case load1m = "load_1m"
        }
    }

    struct DiskInfo: Codable, Equatable {
        let totalGb: Double?
        let usedGb: Double?
        let freeGb: Double?
        let usedPercent: Double?

        enum CodingKeys: String, CodingKey {
            case totalGb = "total_gb"
            case usedGb = "used_gb"
            case freeGb = "free_gb"
            case usedPercent = "used_percent"
        }
    }

    struct SummaryInfo: Codable, Equatable {
        let agentsActive: Int?
        let sessionsRunning: Int?

        enum CodingKeys: String, CodingKey {
            case agentsActive = "agents_active"
            case sessionsRunning = "sessions_running"
        }
    }

    let version: Int?
    let timestamp: Int?
    let host: HostInfo
    let memory: MemoryInfo
    let cpu: CpuInfo
    let disk: DiskInfo?
    let aiQuotas: [AiQuotaInfo]
    let sessions: [SessionInfo]
    let summary: SummaryInfo?

    enum CodingKeys: String, CodingKey {
        case version, timestamp, host, memory, cpu, disk, sessions, summary
        case aiQuotas = "ai_quotas"
    }

    init(
        version: Int?,
        timestamp: Int?,
        host: HostInfo,
        memory: MemoryInfo,
        cpu: CpuInfo,
        disk: DiskInfo?,
        aiQuotas: [AiQuotaInfo],
        sessions: [SessionInfo],
        summary: SummaryInfo?
    ) {
        self.version = version
        self.timestamp = timestamp
        self.host = host
        self.memory = memory
        self.cpu = cpu
        self.disk = disk
        self.aiQuotas = aiQuotas
        self.sessions = sessions
        self.summary = summary
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decodeIfPresent(Int.self, forKey: .version)
        timestamp = try c.decodeIfPresent(Int.self, forKey: .timestamp)
        host = try c.decodeIfPresent(HostInfo.self, forKey: .host) ?? HostInfo(name: "Host", tailscaleIp: nil, uptimeSec: nil)
        memory = try c.decodeIfPresent(MemoryInfo.self, forKey: .memory) ?? MemoryInfo(totalGb: 0, usedGb: 0, freeGb: 0, usedPercent: 0, pressure: "normal")
        cpu = try c.decodeIfPresent(CpuInfo.self, forKey: .cpu) ?? CpuInfo(cores: 0, usagePercent: 0, load1m: 0)
        disk = try c.decodeIfPresent(DiskInfo.self, forKey: .disk)
        aiQuotas = try c.decodeIfPresent([AiQuotaInfo].self, forKey: .aiQuotas) ?? []
        sessions = try c.decodeIfPresent([SessionInfo].self, forKey: .sessions) ?? []
        summary = try c.decodeIfPresent(SummaryInfo.self, forKey: .summary)
    }

    func quota(id: String) -> AiQuotaInfo? {
        aiQuotas.first { $0.id.caseInsensitiveCompare(id) == .orderedSame }
    }
}

struct AiQuotaInfo: Codable, Equatable, Identifiable {
    let id: String
    let name: String
    let remainingPercent: Double?
    let status: String
    let subLabel: String?
    let activeCount: Int?

    enum CodingKeys: String, CodingKey {
        case id, name, status
        case remainingPercent = "remaining_percent"
        case subLabel = "sub_label"
        case activeCount = "active_count"
    }
}

struct SessionInfo: Codable, Equatable, Identifiable {
    let id: String
    let icon: String
    let agent: String
    let title: String
    let status: String
    let metric: String

    init(id: String, icon: String, agent: String, title: String, status: String, metric: String) {
        self.id = id
        self.icon = icon
        self.agent = agent
        self.title = title
        self.status = status
        self.metric = metric
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        icon = try c.decodeIfPresent(String.self, forKey: .icon) ?? "terminal"
        agent = try c.decodeIfPresent(String.self, forKey: .agent) ?? "AI"
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? "Session"
        status = try c.decodeIfPresent(String.self, forKey: .status) ?? "idle"
        metric = try c.decodeIfPresent(String.self, forKey: .metric) ?? ""
    }
}

extension Comparable {
    func clamped(to limits: ClosedRange<Self>) -> Self {
        min(max(self, limits.lowerBound), limits.upperBound)
    }
}
