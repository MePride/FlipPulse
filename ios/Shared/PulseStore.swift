import Foundation
import SwiftUI
#if canImport(WidgetKit)
import WidgetKit
#endif

enum PulseSharedDefaults {
    static let appGroupId = "group.com.mepride.flippulse"
    static var defaults: UserDefaults {
        UserDefaults(suiteName: appGroupId) ?? .standard
    }

    static let keyHosts = "flippulse_hosts_v1"
    static let keyActiveHostId = "flippulse_active_host_v1"
    static let keyTheme = "flippulse_theme_v1"
    static let keyKeepAwake = "flippulse_keep_awake_v1"
    static let keyBurnInGuard = "flippulse_burn_in_guard_v1"

    static func cacheKey(hostId: String) -> String { "flippulse_cache_\(hostId)" }
    static func errKey(hostId: String) -> String { "flippulse_err_\(hostId)" }
    static func syncKey(hostId: String) -> String { "flippulse_sync_\(hostId)" }

    static func loadHosts() -> [HostConfig] {
        guard let data = defaults.data(forKey: keyHosts),
              let decoded = try? JSONDecoder().decode([HostConfig].self, from: data) else {
            return []
        }
        return decoded
    }

    static func saveHosts(_ hosts: [HostConfig]) {
        if let data = try? JSONEncoder().encode(hosts) {
            defaults.set(data, forKey: keyHosts)
        }
        let curActive = defaults.string(forKey: keyActiveHostId) ?? ""
        if !hosts.contains(where: { $0.id == curActive }) {
            defaults.set(hosts.first?.id ?? "", forKey: keyActiveHostId)
        }
    }

    static func loadActiveHostId(hosts: [HostConfig]) -> String {
        let saved = defaults.string(forKey: keyActiveHostId) ?? ""
        if hosts.contains(where: { $0.id == saved }) { return saved }
        return hosts.first?.id ?? ""
    }

    static func loadStates() -> [HostState] {
        let hosts = loadHosts()
        return hosts.map { cfg in
            let snap: TelemetrySnapshot? = defaults.data(forKey: cacheKey(hostId: cfg.id))
                .flatMap { try? JSONDecoder().decode(TelemetrySnapshot.self, from: $0) }
            let err = defaults.string(forKey: errKey(hostId: cfg.id)) ?? ""
            let ts = defaults.double(forKey: syncKey(hostId: cfg.id))
            let syncDate = ts > 0 ? Date(timeIntervalSince1970: ts) : nil
            return HostState(config: cfg, snapshot: snap, error: err, lastSyncDate: syncDate)
        }
    }

    static func saveFetchSuccess(hostId: String, rawData: Data) {
        defaults.set(rawData, forKey: cacheKey(hostId: hostId))
        defaults.set("", forKey: errKey(hostId: hostId))
        defaults.set(Date().timeIntervalSince1970, forKey: syncKey(hostId: hostId))
    }

    static func saveFetchError(hostId: String, message: String) {
        defaults.set(message, forKey: errKey(hostId: hostId))
    }

    static func normalizeUrl(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !trimmed.isEmpty else { return "" }
        let withScheme = (trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://")) ? trimmed : "http://\(trimmed)"
        if withScheme.range(of: ":\\d+$", options: .regularExpression) != nil {
            return withScheme
        }
        return "\(withScheme):9847"
    }

    static func fetchAllParallel() async -> [HostState] {
        let hosts = loadHosts()
        guard !hosts.isEmpty else { return [] }
        return await withTaskGroup(of: (Int, HostState).self) { group in
            for (idx, cfg) in hosts.enumerated() {
                group.addTask {
                    let st = await fetchSingle(cfg)
                    return (idx, st)
                }
            }
            var ordered = Array<HostState?>(repeating: nil, count: hosts.count)
            for await (idx, st) in group {
                ordered[idx] = st
            }
            return ordered.compactMap { $0 }
        }
    }

    static func fetchSingle(_ host: HostConfig) async -> HostState {
        let base = host.url.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: "\(base)/api/status") else {
            saveFetchError(hostId: host.id, message: "无效地址")
            return HostState(config: host, snapshot: nil, error: "无效地址", lastSyncDate: nil)
        }

        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 4.0)
        if !host.token.isEmpty {
            req.setValue("Bearer \(host.token)", forHTTPHeaderField: "Authorization")
        }

        do {
            let (data, response) = try await URLSession.shared.data(for: req)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                let code = (response as? HTTPURLResponse)?.statusCode ?? 0
                let err = "HTTP \(code)"
                saveFetchError(hostId: host.id, message: err)
                let cached = loadStates().first(where: { $0.config.id == host.id })
                return HostState(config: host, snapshot: cached?.snapshot, error: err, lastSyncDate: cached?.lastSyncDate)
            }
            let snap = try JSONDecoder().decode(TelemetrySnapshot.self, from: data)
            saveFetchSuccess(hostId: host.id, rawData: data)
            return HostState(config: host, snapshot: snap, error: "", lastSyncDate: Date())
        } catch {
            let err = String(error.localizedDescription.prefix(48))
            saveFetchError(hostId: host.id, message: err)
            let cached = loadStates().first(where: { $0.config.id == host.id })
            return HostState(config: host, snapshot: cached?.snapshot, error: err, lastSyncDate: cached?.lastSyncDate)
        }
    }
}

@MainActor
final class PulseStore: ObservableObject {
    @Published var hosts: [HostConfig] = []
    @Published var states: [HostState] = []
    @Published var activeHostId: String = ""
    @Published var theme: CoverTheme = .nothing
    @Published var keepAwake: Bool = true
    @Published var burnInGuard: Bool = true
    @Published var isRefreshing: Bool = false

    private var pollTask: Task<Void, Never>?

    init() {
        let d = PulseSharedDefaults.defaults
        hosts = PulseSharedDefaults.loadHosts()
        activeHostId = PulseSharedDefaults.loadActiveHostId(hosts: hosts)
        if let rawTheme = d.string(forKey: PulseSharedDefaults.keyTheme),
           let parsed = CoverTheme(rawValue: rawTheme) {
            theme = parsed
        }
        if d.object(forKey: PulseSharedDefaults.keyKeepAwake) != nil {
            keepAwake = d.bool(forKey: PulseSharedDefaults.keyKeepAwake)
        }
        if d.object(forKey: PulseSharedDefaults.keyBurnInGuard) != nil {
            burnInGuard = d.bool(forKey: PulseSharedDefaults.keyBurnInGuard)
        }
        states = hosts.isEmpty ? HostState.previewFleet() : PulseSharedDefaults.loadStates()
        if hosts.isEmpty {
            activeHostId = states.first?.config.id ?? ""
        }
    }

    var isDemoPreview: Bool { hosts.isEmpty }

    var activeState: HostState? {
        states.first(where: { $0.config.id == activeHostId }) ?? states.first
    }

    func setTheme(_ newTheme: CoverTheme) {
        theme = newTheme
        PulseSharedDefaults.defaults.set(newTheme.rawValue, forKey: PulseSharedDefaults.keyTheme)
        reloadWidgets()
    }

    func cycleTheme() {
        setTheme(theme.next)
    }

    func setKeepAwake(_ enabled: Bool) {
        keepAwake = enabled
        PulseSharedDefaults.defaults.set(enabled, forKey: PulseSharedDefaults.keyKeepAwake)
    }

    func setBurnInGuard(_ enabled: Bool) {
        burnInGuard = enabled
        PulseSharedDefaults.defaults.set(enabled, forKey: PulseSharedDefaults.keyBurnInGuard)
    }

    func selectHost(_ id: String) {
        guard states.contains(where: { $0.config.id == id }) else { return }
        activeHostId = id
        if !isDemoPreview {
            PulseSharedDefaults.defaults.set(id, forKey: PulseSharedDefaults.keyActiveHostId)
            reloadWidgets()
        }
    }

    func stepHost(delta: Int) {
        guard states.count >= 2 else { return }
        let idx = states.firstIndex(where: { $0.config.id == activeHostId }) ?? 0
        let nextIdx = ((idx + delta) % states.count + states.count) % states.count
        selectHost(states[nextIdx].config.id)
    }

    func addHost(name: String, url: String, token: String) {
        let cleanUrl = PulseSharedDefaults.normalizeUrl(url)
        guard !cleanUrl.isEmpty else { return }
        var list = PulseSharedDefaults.loadHosts()
        let displayName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let guessed = cleanUrl
            .replacingOccurrences(of: "http://", with: "")
            .replacingOccurrences(of: "https://", with: "")
            .components(separatedBy: ":").first ?? "Node"
        let finalName = displayName.isEmpty ? guessed : displayName

        let newId: String
        if let idx = list.firstIndex(where: { $0.url.caseInsensitiveCompare(cleanUrl) == .orderedSame }) {
            list[idx].name = finalName
            list[idx].token = token.trimmingCharacters(in: .whitespacesAndNewlines)
            newId = list[idx].id
        } else {
            let item = HostConfig(name: finalName, url: cleanUrl, token: token.trimmingCharacters(in: .whitespacesAndNewlines))
            list.append(item)
            newId = item.id
        }
        PulseSharedDefaults.saveHosts(list)
        hosts = list
        activeHostId = newId
        PulseSharedDefaults.defaults.set(newId, forKey: PulseSharedDefaults.keyActiveHostId)
        states = PulseSharedDefaults.loadStates()
        Task { await refreshAll() }
    }

    func removeHost(id: String) {
        var list = PulseSharedDefaults.loadHosts()
        list.removeAll { $0.id == id }
        PulseSharedDefaults.saveHosts(list)
        hosts = list
        if hosts.isEmpty {
            states = HostState.previewFleet()
            activeHostId = states.first?.config.id ?? ""
        } else {
            activeHostId = PulseSharedDefaults.loadActiveHostId(hosts: hosts)
            states = PulseSharedDefaults.loadStates()
        }
        reloadWidgets()
    }

    func startPolling() {
        pollTask?.cancel()
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                if !self.hosts.isEmpty {
                    await self.refreshAll()
                }
                try? await Task.sleep(nanoseconds: 15_000_000_000)
            }
        }
    }

    func stopPolling() {
        pollTask?.cancel()
        pollTask = nil
    }

    func refreshAll() async {
        guard !hosts.isEmpty else { return }
        isRefreshing = true
        let fetched = await PulseSharedDefaults.fetchAllParallel()
        if !fetched.isEmpty {
            states = fetched
            if !states.contains(where: { $0.config.id == activeHostId }) {
                activeHostId = states.first?.config.id ?? ""
            }
            reloadWidgets()
        }
        isRefreshing = false
    }

    private func reloadWidgets() {
        #if canImport(WidgetKit)
        WidgetCenter.shared.reloadAllTimelines()
        #endif
    }
}
