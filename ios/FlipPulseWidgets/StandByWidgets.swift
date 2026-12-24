import AppIntents
import SwiftUI
import WidgetKit

struct RefreshFlipPulseIntent: AppIntent {
    static var title: LocalizedStringResource = "刷新 FlipPulse 状态"
    static var description = IntentDescription("从 Tailscale 立即拉取最新电脑与 AI 状态")

    func perform() async throws -> some IntentResult {
        _ = await PulseSharedDefaults.fetchAllParallel()
        WidgetCenter.shared.reloadAllTimelines()
        return .result()
    }
}

struct FlipPulseTimelineEntry: TimelineEntry {
    let date: Date
    let states: [HostState]
    let activeHostId: String
    let theme: CoverTheme

    var active: HostState? {
        states.first(where: { $0.config.id == activeHostId }) ?? states.first
    }
}

struct FlipPulseProvider: TimelineProvider {
    func placeholder(in context: Context) -> FlipPulseTimelineEntry {
        let demo = HostState.previewFleet()
        return FlipPulseTimelineEntry(date: .now, states: demo, activeHostId: demo.first?.id ?? "", theme: .nothing)
    }

    func getSnapshot(in context: Context, completion: @escaping (FlipPulseTimelineEntry) -> Void) {
        completion(loadCachedEntry())
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<FlipPulseTimelineEntry>) -> Void) {
        Task {
            let fetched = await PulseSharedDefaults.fetchAllParallel()
            let states = fetched.isEmpty ? loadCachedEntry().states : fetched
            let hosts = PulseSharedDefaults.loadHosts()
            let activeId = hosts.isEmpty ? (states.first?.id ?? "") : PulseSharedDefaults.loadActiveHostId(hosts: hosts)
            let rawTheme = PulseSharedDefaults.defaults.string(forKey: PulseSharedDefaults.keyTheme)
            let theme = rawTheme.flatMap(CoverTheme.init(rawValue:)) ?? .nothing
            let entry = FlipPulseTimelineEntry(date: .now, states: states, activeHostId: activeId, theme: theme)
            let next = Calendar.current.date(byAdding: .minute, value: 5, to: .now) ?? .now.addingTimeInterval(300)
            completion(Timeline(entries: [entry], policy: .after(next)))
        }
    }

    private func loadCachedEntry() -> FlipPulseTimelineEntry {
        let hosts = PulseSharedDefaults.loadHosts()
        let states = hosts.isEmpty ? HostState.previewFleet() : PulseSharedDefaults.loadStates()
        let activeId = hosts.isEmpty ? (states.first?.id ?? "") : PulseSharedDefaults.loadActiveHostId(hosts: hosts)
        let rawTheme = PulseSharedDefaults.defaults.string(forKey: PulseSharedDefaults.keyTheme)
        let theme = rawTheme.flatMap(CoverTheme.init(rawValue:)) ?? .nothing
        return FlipPulseTimelineEntry(date: .now, states: states, activeHostId: activeId, theme: theme)
    }
}

/// StandBy Left Widget: Primary Host Squircle Triple Gauge + RAM/CPU/DISK + Codex Quota
struct FlipPulsePrimaryStandByWidget: Widget {
    let kind = "FlipPulsePrimaryStandByWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: FlipPulseProvider()) { entry in
            PrimaryStandByWidgetView(entry: entry)
                .containerBackground(entry.theme.palette.bg, for: .widget)
        }
        .configurationDisplayName("FlipPulse · 主控三环")
        .description("iPhone Duo StandBy 帐篷待机主控仪表：三层圆角方环 + Codex 余量")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

/// StandBy Right Widget: Multi-Computer Fleet Load Bars + Active Sessions + Interactive Refresh
struct FlipPulseFleetStandByWidget: Widget {
    let kind = "FlipPulseFleetStandByWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: FlipPulseProvider()) { entry in
            FleetStandByWidgetView(entry: entry)
                .containerBackground(entry.theme.palette.bg, for: .widget)
        }
        .configurationDisplayName("FlipPulse · 多机与会话")
        .description("iPhone Duo StandBy 多电脑缩略负载条 + 实时 AI 会话")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

private struct PrimaryStandByWidgetView: View {
    let entry: FlipPulseTimelineEntry

    var body: some View {
        let pal = entry.theme.palette
        let active = entry.active
        let codex = active?.snapshot?.quota(id: "codex")

        VStack(spacing: 6) {
            HStack(spacing: 5) {
                Circle()
                    .fill(active?.isOnline == true ? pal.accent : pal.mutedText)
                    .frame(width: 6, height: 6)
                DotMatrixTextView(
                    text: (active?.shortName ?? "MAC").prefix(10).uppercased(),
                    pitch: 2.3,
                    dotSize: 1.8,
                    color: pal.primaryText,
                    squarePixels: pal.useSquareDots
                )
                Spacer()
                Text(active?.isOnline == true ? "LIVE" : "OFF")
                    .font(.system(size: 8.5, weight: .bold, design: .monospaced))
                    .foregroundStyle(pal.mutedText)
            }

            SquircleTripleGauge(
                ramPct: Double(active?.ramPct ?? 0),
                cpuPct: Double(active?.cpuPct ?? 0),
                diskPct: Double(active?.diskPct ?? 0),
                theme: entry.theme,
                centerLabel: "\(active?.ramPct ?? 0)%"
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            Text("R \(active?.ramPct ?? 0)% · C \(active?.cpuPct ?? 0)% · D \(active?.diskPct ?? 0)%")
                .font(.system(size: 9.5, weight: .semibold, design: .monospaced))
                .foregroundStyle(pal.primaryText)
                .lineLimit(1)

            if let rem = codex?.remainingPercent {
                HStack(spacing: 5) {
                    Text("Codex \(Int(rem.rounded()))%")
                        .font(.system(size: 9, weight: .bold, design: .monospaced))
                        .foregroundStyle(pal.primaryText)
                    Spacer(minLength: 2)
                    let lit = Int((rem.clamped(to: 0...100) / 100.0 * 7).rounded())
                    HStack(spacing: 2) {
                        ForEach(0..<7, id: \.self) { i in
                            Circle()
                                .fill(i < lit ? pal.accent : pal.dimTrack)
                                .frame(width: 4.5, height: 4.5)
                        }
                    }
                }
            }
        }
        .padding(2)
    }
}

private struct FleetStandByWidgetView: View {
    let entry: FlipPulseTimelineEntry

    private static let clock: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f
    }()

    var body: some View {
        let pal = entry.theme.palette
        let onlineCount = entry.states.filter(\.isOnline).count
        let sessions = Array((entry.active?.snapshot?.sessions ?? []).prefix(2))

        VStack(alignment: .leading, spacing: 6) {
            Text("FLEET · \(onlineCount) ONLINE")
                .font(.system(size: 9, weight: .bold, design: .monospaced))
                .tracking(1)
                .foregroundStyle(pal.mutedText)

            ForEach(Array(entry.states.prefix(3))) { host in
                HStack(spacing: 5) {
                    Circle()
                        .fill(host.isOnline ? pal.accent : pal.mutedText.opacity(0.5))
                        .frame(width: 5, height: 5)
                    Text(host.shortName.uppercased())
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .foregroundStyle(pal.primaryText)
                        .lineLimit(1)
                    Spacer(minLength: 3)
                    Text(host.isOnline ? "R\(host.ramPct)·\(host.activeAiCount)AI" : "OFF")
                        .font(.system(size: 9, weight: .medium, design: .monospaced))
                        .foregroundStyle(pal.mutedText)
                }
            }

            Rectangle()
                .fill(pal.border)
                .frame(height: 1)

            ForEach(sessions) { s in
                HStack(spacing: 5) {
                    Circle()
                        .fill(s.status.lowercased() == "running" ? pal.accent : pal.mutedText)
                        .frame(width: 5, height: 5)
                    Text(s.title)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(pal.primaryText)
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    Text(s.metric)
                        .font(.system(size: 9, weight: .medium, design: .monospaced))
                        .foregroundStyle(pal.mutedText)
                }
            }

            Spacer(minLength: 0)

            HStack {
                Spacer()
                Button(intent: RefreshFlipPulseIntent()) {
                    HStack(spacing: 4) {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 9, weight: .bold))
                        Text(Self.clock.string(from: entry.date))
                            .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    }
                    .foregroundStyle(pal.primaryText)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(pal.cardBg))
                    .overlay(Capsule().stroke(pal.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(2)
    }
}
