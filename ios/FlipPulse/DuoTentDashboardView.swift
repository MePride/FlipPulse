import SwiftUI

/// Pixel-faithful iPhone Duo Landscape Tent Mode Dashboard (Layout 1: concept_duo_1_desk_nothing.png)
/// with adaptive portrait fallback, 4 switchable themes, Scheme H 4-host top switcher bar,
/// auto-hiding theme/settings pills, and invisible 4-layer OLED Burn-In Guard.
struct DuoTentDashboardView: View {
    @ObservedObject var store: PulseStore

    @State private var showSettings = false
    @State private var controlsVisible = false
    @State private var hideControlsTask: Task<Void, Never>?
    @State private var refreshSpinAngle: Double = 0

    // OLED Burn-In Guard state
    @State private var startDate = Date()
    @State private var lastInteraction = Date()
    @State private var lastPixelRest = Date()
    @State private var restFadeActive = false
    @State private var restOverlayOpacity: Double = 0

    private let clockFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f
    }()

    var body: some View {
        let pal = store.theme.palette

        TimelineView(.periodic(from: .now, by: 0.25)) { timeline in
            let now = timeline.date
            let elapsed = now.timeIntervalSince(startDate)
            let idleSec = now.timeIntervalSince(lastInteraction)
            let pulse = 0.84 + 0.16 * cos((elapsed.truncatingRemainder(dividingBy: 2.8) / 2.8) * .pi * 2)

            // 10-min imperceptible 3:2 Lissajous weave (~0.09 pt/s, zero jumping)
            let theta = (elapsed / 600.0) * .pi * 2
            let orbitX: CGFloat = store.burnInGuard ? CGFloat(4.2 * sin(2 * theta)) : 0
            let orbitY: CGFloat = store.burnInGuard ? CGFloat(3.6 * sin(3 * theta)) : 0

            // 90s Idle Ambient Luminance Guard (cuts OLED wear >55% while pure black stays off)
            let dimTarget: Double = {
                guard store.burnInGuard, idleSec >= 90 else { return 0 }
                return store.theme == .eink ? 0.46 : 0.32
            }()

            GeometryReader { geo in
                let isLandscape = geo.size.width > geo.size.height * 1.05
                ZStack {
                    pal.bg.ignoresSafeArea()

                    if store.theme == .crt {
                        CrtScanlinesOverlay()
                            .ignoresSafeArea()
                    }

                    Group {
                        if isLandscape {
                            landscapeDuoLayout(size: geo.size, safeArea: geo.safeAreaInsets, pal: pal, pulse: pulse)
                        } else {
                            portraitCompactLayout(size: geo.size, pal: pal, pulse: pulse)
                        }
                    }
                    .frame(width: geo.size.width, height: geo.size.height)
                    .scaleEffect(store.burnInGuard ? 0.986 : 1.0)
                    .offset(x: orbitX, y: orbitY)

                    // Zero-allocation OLED luminance attenuation veil (pure black stays #000000)
                    Color.black
                        .opacity(max(dimTarget, restOverlayOpacity))
                        .ignoresSafeArea()
                        .allowsHitTesting(false)
                        .animation(.easeInOut(duration: idleSec >= 90 ? 2.2 : 0.24), value: dimTarget)
                }
                .contentShape(Rectangle())
                .simultaneousGesture(
                    DragGesture(minimumDistance: 36, coordinateSpace: .local)
                        .onEnded { value in
                            markInteraction()
                            if abs(value.translation.width) > abs(value.translation.height) * 1.3 {
                                withAnimation(.easeInOut(duration: 0.45)) {
                                    store.stepHost(delta: value.translation.width < 0 ? 1 : -1)
                                }
                            }
                        }
                )
                .onTapGesture {
                    markInteraction()
                    revealControlsTemporarily()
                }
                .onChange(of: Int(elapsed / 30)) { _, _ in
                    // Every 15 min continuous idle, run a gentle 2.2s pure-black pixel rest
                    if store.burnInGuard && idleSec >= 90 && !restFadeActive && now.timeIntervalSince(lastPixelRest) >= 900 {
                        lastPixelRest = now
                        triggerSilentPixelRest()
                    }
                }
            }
        }
        .sheet(isPresented: $showSettings) {
            SettingsSheetView(store: store)
        }
    }

    // MARK: - Layout 1: iPhone Duo Widescreen Landscape Tent Mode (678 x 466 pt)

    @ViewBuilder
    private func landscapeDuoLayout(size: CGSize, safeArea: EdgeInsets, pal: ThemePalette, pulse: Double) -> some View {
        let pad: CGFloat = max(12, min(18, size.width * 0.02))
        let leadingPad: CGFloat = safeArea.leading > 20 ? 4 : pad
        let trailingPad: CGFloat = safeArea.trailing > 20 ? 4 : pad
        let showTopBar = store.states.count >= 2
        let active = store.activeState

        VStack(spacing: 12) {
            if showTopBar {
                FleetTopBarView(
                    states: store.states,
                    activeHostId: store.activeHostId,
                    maxSlots: 4,
                    theme: store.theme,
                    pulse: pulse,
                    onSelect: { hostId in
                        markInteraction()
                        withAnimation(.easeInOut(duration: 0.52)) {
                            store.selectHost(hostId)
                        }
                    }
                )
                .frame(height: max(56, min(68, size.height * 0.145)))
            }

            HStack(alignment: .top, spacing: 16) {
                // LEFT COLUMN (~43%): Dot-matrix Host Title + Centered Big Squircle Triple Gauge + Dot-matrix RAM/CPU/DISK + Bottom Sync Pill
                VStack(alignment: .leading, spacing: 8) {
                    DotMatrixTextView(
                        text: (active?.shortName ?? "MAC STUDIO").prefix(11).uppercased(),
                        pitch: max(3.6, min(4.8, size.width * 0.0064)),
                        dotSize: max(2.8, min(3.8, size.width * 0.0050)),
                        color: pal.primaryText,
                        squarePixels: pal.useSquareDots
                    )

                    Spacer(minLength: 2)

                    HStack {
                        Spacer(minLength: 0)
                        SquircleTripleGauge(
                            ramPct: Double(active?.ramPct ?? 0),
                            cpuPct: Double(active?.cpuPct ?? 0),
                            diskPct: Double(active?.diskPct ?? 0),
                            theme: store.theme
                        )
                        .aspectRatio(1, contentMode: .fit)
                        .frame(maxHeight: size.height * (showTopBar ? 0.42 : 0.50))
                        .animation(.easeInOut(duration: 0.62), value: active?.ramPct)
                        .animation(.easeInOut(duration: 0.62), value: active?.cpuPct)
                        .animation(.easeInOut(duration: 0.62), value: active?.diskPct)
                        Spacer(minLength: 0)
                    }

                    Spacer(minLength: 2)

                    // Dot-matrix telemetry stack (matches concept_duo_1_desk_nothing.png with red CPU highlight!)
                    telemetryStack(active: active, pal: pal, compact: size.height < 420)

                    // Bottom-left Sync Pill + auto-hiding Theme, Rotate & Settings pills
                    footerPills(active: active, pal: pal, pulse: pulse)
                }
                .frame(width: (size.width - leadingPad - trailingPad - 16) * 0.43)

                // RIGHT COLUMN (~57%): AI Quotas 3-column Card + 4-Row Sessions Card
                VStack(spacing: 12) {
                    aiQuotasCard(active: active, pal: pal, pulse: pulse)
                        .frame(height: max(112, min(142, size.height * 0.30)))

                    sessionsCard(active: active, pal: pal, pulse: pulse, maxRows: 4)
                        .frame(maxHeight: .infinity)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .padding(.leading, leadingPad)
        .padding(.trailing, trailingPad)
        .padding(.vertical, max(8, pad * 0.65))
    }

    // MARK: - Adaptive Portrait Fallback (when held vertically)

    @ViewBuilder
    private func portraitCompactLayout(size: CGSize, pal: ThemePalette, pulse: Double) -> some View {
        let active = store.activeState
        VStack(spacing: 12) {
            if store.states.count >= 2 {
                FleetTopBarView(
                    states: store.states,
                    activeHostId: store.activeHostId,
                    maxSlots: 3,
                    theme: store.theme,
                    pulse: pulse,
                    onSelect: { hostId in
                        markInteraction()
                        withAnimation(.easeInOut(duration: 0.52)) {
                            store.selectHost(hostId)
                        }
                    }
                )
                .frame(height: 62)
            }

            HStack(spacing: 14) {
                SquircleTripleGauge(
                    ramPct: Double(active?.ramPct ?? 0),
                    cpuPct: Double(active?.cpuPct ?? 0),
                    diskPct: Double(active?.diskPct ?? 0),
                    theme: store.theme
                )
                .frame(width: min(146, size.width * 0.36), height: min(146, size.width * 0.36))
                .animation(.easeInOut(duration: 0.62), value: active?.ramPct)

                VStack(alignment: .leading, spacing: 10) {
                    DotMatrixTextView(
                        text: (active?.shortName ?? "MAC STUDIO").prefix(11).uppercased(),
                        pitch: 3.4,
                        dotSize: 2.6,
                        color: pal.primaryText,
                        squarePixels: pal.useSquareDots
                    )
                    telemetryStack(active: active, pal: pal, compact: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }

            aiQuotasCard(active: active, pal: pal, pulse: pulse)
                .frame(height: 118)

            sessionsCard(active: active, pal: pal, pulse: pulse, maxRows: 4)
                .frame(maxHeight: .infinity)

            HStack {
                footerPills(active: active, pal: pal, pulse: pulse)
                Spacer()
            }
        }
        .padding(14)
    }

    // MARK: - Subviews

    @ViewBuilder
    private func telemetryStack(active: HostState?, pal: ThemePalette, compact: Bool) -> some View {
        let snap = active?.snapshot
        let ramText = snap.map { String(format: "%.1f/%.0fG", $0.memory.usedGb, $0.memory.totalGb) } ?? "--/--G"
        let cpuText = snap != nil ? "\(active?.cpuPct ?? 0)%" : "--%"
        let diskText = snap?.disk?.usedPercent != nil ? "\(active?.diskPct ?? 0)%" : "--%"
        let pitch: CGFloat = compact ? 2.7 : 3.2
        let dot: CGFloat = compact ? 2.1 : 2.5

        VStack(alignment: .leading, spacing: compact ? 5 : 7) {
            metricRow(label: "RAM", value: ramText, color: pal.primaryText, pitch: pitch, dot: dot, square: pal.useSquareDots)
            metricRow(label: "CPU", value: cpuText, color: pal.cpuColor, pitch: pitch, dot: dot, square: pal.useSquareDots)
            metricRow(label: "DISK", value: diskText, color: pal.primaryText, pitch: pitch, dot: dot, square: pal.useSquareDots)
        }
    }

    private func metricRow(label: String, value: String, color: Color, pitch: CGFloat, dot: CGFloat, square: Bool) -> some View {
        HStack {
            DotMatrixTextView(text: label, pitch: pitch, dotSize: dot, color: color, squarePixels: square)
            Spacer(minLength: 8)
            DotMatrixTextView(text: value, pitch: pitch, dotSize: dot, color: color, squarePixels: square)
        }
    }

    @ViewBuilder
    private func aiQuotasCard(active: HostState?, pal: ThemePalette, pulse: Double) -> some View {
        let snap = active?.snapshot
        let items: [(String, String)] = [
            ("antigravity", "Antigravity"),
            ("codex", "Codex"),
            ("claude", "Claude"),
        ]

        HStack(spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.offset) { idx, pair in
                if idx > 0 {
                    Rectangle()
                        .fill(pal.border)
                        .frame(width: 1)
                }
                let q = snap?.quota(id: pair.0)
                let remPct = q?.remainingPercent
                let isActive = (q?.status.lowercased() == "active") || ((q?.activeCount ?? 0) > 0)

                VStack(spacing: 6) {
                    BrandEmblemView(brand: pair.0, color: pal.primaryText, size: 26)
                    Text(pair.1)
                        .font(.system(size: 13, weight: .semibold, design: store.theme == .crt || store.theme == .eink ? .monospaced : .default))
                        .foregroundStyle(pal.primaryText)
                        .lineLimit(1)

                    if let remPct {
                        let sub = (q?.subLabel ?? "").components(separatedBy: "·").last?.trimmingCharacters(in: .whitespaces) ?? ""
                        HStack(spacing: 5) {
                            Text("\(Int(remPct.rounded()))%")
                                .font(.system(size: 12, weight: .bold, design: .monospaced))
                                .foregroundStyle(pal.primaryText)
                            if !sub.isEmpty {
                                Text(sub)
                                    .font(.system(size: 11, weight: .medium, design: .monospaced))
                                    .foregroundStyle(pal.mutedText)
                            }
                        }
                        SegmentedDotBar(percent: remPct, count: 11, activeColor: pal.accent, dimColor: pal.dimTrack, square: pal.useSquareDots)
                            .padding(.horizontal, 12)
                    } else {
                        HStack(spacing: 5) {
                            if isActive {
                                Circle()
                                    .fill(pal.accent.opacity(pulse))
                                    .frame(width: 6, height: 6)
                            }
                            Text(isActive ? "RUN" : "IDLE")
                                .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                                .tracking(1.2)
                                .foregroundStyle(isActive ? pal.primaryText : pal.mutedText)
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(.vertical, 8)
            }
        }
        .background(
            RoundedRectangle(cornerRadius: pal.cornerRadius, style: .continuous)
                .fill(pal.cardBg)
        )
        .overlay(
            RoundedRectangle(cornerRadius: pal.cornerRadius, style: .continuous)
                .stroke(pal.border, lineWidth: store.theme == .eink ? 2 : 1.1)
        )
    }

    @ViewBuilder
    private func sessionsCard(active: HostState?, pal: ThemePalette, pulse: Double, maxRows: Int) -> some View {
        let sessions = Array((active?.snapshot?.sessions ?? []).prefix(maxRows))

        VStack(alignment: .leading, spacing: 0) {
            HStack {
                DotMatrixTextView(
                    text: "SESSIONS",
                    pitch: 2.7,
                    dotSize: 2.1,
                    color: pal.primaryText,
                    squarePixels: pal.useSquareDots
                )
                Spacer()
                if store.isDemoPreview {
                    Text("DEMO · 点屏幕配主机")
                        .font(.system(size: 10, weight: .medium, design: .monospaced))
                        .foregroundStyle(pal.mutedText)
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 11)
            .padding(.bottom, 8)

            if sessions.isEmpty {
                Spacer()
                Text(active?.isOnline == false ? (active?.error.isEmpty == false ? active!.error : "OFFLINE") : "NO ACTIVE SESSIONS")
                    .font(.system(size: 12, weight: .medium, design: .monospaced))
                    .foregroundStyle(pal.mutedText)
                    .frame(maxWidth: .infinity, alignment: .center)
                Spacer()
            } else {
                ForEach(Array(sessions.enumerated()), id: \.element.id) { idx, s in
                    if idx > 0 {
                        Rectangle()
                            .fill(pal.border.opacity(0.75))
                            .frame(height: 1)
                            .padding(.horizontal, 14)
                    }
                    let isLive = s.status.lowercased() == "running" || s.status.lowercased() == "active"
                    HStack(spacing: 10) {
                        BrandEmblemView(brand: s.icon.isEmpty ? s.agent : s.icon, color: pal.primaryText, size: 16)
                        Text(s.title)
                            .font(.system(size: 13.5, weight: .semibold, design: store.theme == .crt || store.theme == .eink ? .monospaced : .default))
                            .foregroundStyle(pal.primaryText)
                            .lineLimit(1)
                        Spacer(minLength: 6)
                        Circle()
                            .fill(isLive ? pal.accent.opacity(pulse) : pal.mutedText.opacity(0.75))
                            .frame(width: 7, height: 7)
                        Text(s.metric.isEmpty ? s.status : s.metric)
                            .font(.system(size: 12, weight: .medium, design: .monospaced))
                            .foregroundStyle(pal.primaryText)
                            .frame(minWidth: 54, alignment: .trailing)
                    }
                    .padding(.horizontal, 14)
                    .frame(maxHeight: .infinity)
                }
            }
        }
        .background(
            RoundedRectangle(cornerRadius: pal.cornerRadius, style: .continuous)
                .fill(pal.cardBg)
        )
        .overlay(
            RoundedRectangle(cornerRadius: pal.cornerRadius, style: .continuous)
                .stroke(pal.border, lineWidth: store.theme == .eink ? 2 : 1.1)
        )
    }

    @ViewBuilder
    private func footerPills(active: HostState?, pal: ThemePalette, pulse: Double) -> some View {
        let syncTime = active?.lastSyncDate.map { clockFormatter.string(from: $0) } ?? "--:--"
        let isOnline = active?.isOnline ?? false

        HStack(spacing: 8) {
            // Sync Clock Pill
            Button {
                markInteraction()
                revealControlsTemporarily()
                withAnimation(.easeOut(duration: 0.52)) {
                    refreshSpinAngle += 360
                }
                Task { await store.refreshAll() }
            } label: {
                HStack(spacing: 7) {
                    Circle()
                        .fill((isOnline ? pal.primaryText : pal.accent).opacity(pulse))
                        .frame(width: 6, height: 6)
                    DotMatrixTextView(
                        text: syncTime,
                        pitch: 2.3,
                        dotSize: 1.8,
                        color: pal.primaryText,
                        squarePixels: pal.useSquareDots
                    )
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(pal.primaryText)
                        .rotationEffect(.degrees(refreshSpinAngle))
                }
                .padding(.horizontal, 11)
                .padding(.vertical, 7)
                .background(
                    Capsule().fill(pal.cardBg)
                )
                .overlay(
                    Capsule().stroke(pal.border, lineWidth: store.theme == .eink ? 1.8 : 1.1)
                )
            }
            .buttonStyle(.plain)

            // Auto-hiding Theme Switch + Settings pills (hidden at rest, revealed on tap!)
            if controlsVisible {
                Button {
                    markInteraction()
                    revealControlsTemporarily()
                    withAnimation(.easeInOut(duration: 0.24)) {
                        store.cycleTheme()
                    }
                } label: {
                    Text(store.theme.chipLabel)
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundStyle(store.theme == .eink ? pal.bg : pal.accent)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(
                            Capsule().fill(store.theme == .eink ? pal.primaryText : pal.cardBg)
                        )
                        .overlay(
                            Capsule().stroke(pal.border, lineWidth: 1.1)
                        )
                }
                .buttonStyle(.plain)
                .transition(.opacity.combined(with: .scale(scale: 0.92)))

                Button {
                    markInteraction()
                    revealControlsTemporarily()
                    toggleLandscapeOrientation()
                } label: {
                    Image(systemName: "rectangle.portrait.rotate")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(pal.primaryText)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 7)
                        .background(Capsule().fill(pal.cardBg))
                        .overlay(Capsule().stroke(pal.border, lineWidth: 1.1))
                }
                .buttonStyle(.plain)
                .transition(.opacity.combined(with: .scale(scale: 0.92)))

                Button {
                    markInteraction()
                    showSettings = true
                } label: {
                    Image(systemName: "slider.horizontal.3")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(pal.primaryText)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 7)
                        .background(Capsule().fill(pal.cardBg))
                        .overlay(Capsule().stroke(pal.border, lineWidth: 1.1))
                }
                .buttonStyle(.plain)
                .transition(.opacity.combined(with: .scale(scale: 0.92)))
            }
        }
        .animation(.easeInOut(duration: 0.24), value: controlsVisible)
    }

    // MARK: - Helpers

    private func toggleLandscapeOrientation() {
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        let isCurrentlyLandscape = scene.interfaceOrientation.isLandscape
        let target: UIInterfaceOrientationMask = isCurrentlyLandscape ? .portrait : .landscapeRight
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: target)) { _ in }
    }

    private func markInteraction() {
        lastInteraction = Date()
        if restFadeActive {
            restFadeActive = false
            restOverlayOpacity = 0
        }
    }

    private func revealControlsTemporarily() {
        controlsVisible = true
        hideControlsTask?.cancel()
        hideControlsTask = Task {
            try? await Task.sleep(nanoseconds: 5_500_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                withAnimation(.easeOut(duration: 0.35)) {
                    controlsVisible = false
                }
            }
        }
    }

    private func triggerSilentPixelRest() {
        restFadeActive = true
        withAnimation(.easeInOut(duration: 0.8)) {
            restOverlayOpacity = 1.0
        }
        Task {
            try? await Task.sleep(nanoseconds: 1_400_000_000)
            await MainActor.run {
                withAnimation(.easeInOut(duration: 0.8)) {
                    restOverlayOpacity = 0.0
                }
                restFadeActive = false
            }
        }
    }
}

/// Scheme H Top Multi-Device Switcher Bar (up to 4 computers side-by-side on iPhone Duo landscape).
struct FleetTopBarView: View {
    let states: [HostState]
    let activeHostId: String
    let maxSlots: Int
    let theme: CoverTheme
    let pulse: Double
    let onSelect: (String) -> Void

    private var visibleStates: [HostState] {
        guard states.count > maxSlots else { return states }
        let activeIdx = states.firstIndex(where: { $0.config.id == activeHostId }) ?? 0
        let half = maxSlots / 2
        let start = max(0, min(activeIdx - half, states.count - maxSlots))
        return Array(states[start..<(start + maxSlots)])
    }

    var body: some View {
        let pal = theme.palette
        HStack(spacing: 8) {
            ForEach(visibleStates) { host in
                let isSelected = host.config.id == activeHostId
                let fgTitle = (theme == .eink && isSelected) ? pal.bg : pal.primaryText
                let fgMuted = (theme == .eink && isSelected) ? pal.bg.opacity(0.75) : pal.mutedText

                Button {
                    onSelect(host.config.id)
                } label: {
                    VStack(alignment: .leading, spacing: 5) {
                        HStack(spacing: 4) {
                            Circle()
                                .fill(host.isOnline ? (host.activeAiCount > 0 ? pal.accent.opacity(pulse) : fgTitle) : pal.mutedText.opacity(0.45))
                                .frame(width: 6, height: 6)
                            Text(host.shortName.uppercased())
                                .font(.system(size: 11.5, weight: .bold, design: theme == .crt || theme == .eink ? .monospaced : .default))
                                .foregroundStyle(fgTitle)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                            Spacer(minLength: 2)
                            if !isSelected {
                                Text(!host.isOnline ? "OFF" : (host.activeAiCount > 0 ? "\(host.activeAiCount) AI" : "IDLE"))
                                    .font(.system(size: 10, weight: .medium, design: .monospaced))
                                    .foregroundStyle(host.isOnline && host.activeAiCount > 0 ? fgTitle : fgMuted)
                                    .fixedSize()
                            }
                        }

                        if isSelected {
                            let aiTag = !host.isOnline ? "OFFLINE" : (host.activeAiCount > 0 ? "\(host.ramPct)% · \(host.activeAiCount) AI" : "\(host.ramPct)% · IDLE")
                            Text(aiTag)
                                .font(.system(size: 11.5, weight: .medium, design: .monospaced))
                                .foregroundStyle(fgMuted)
                                .padding(.leading, 11.5)
                        } else {
                            HStack(spacing: 6) {
                                SegmentedBarRects(
                                    percent: host.isOnline ? Double(host.ramPct) : 0,
                                    count: 9,
                                    activeColor: pal.accent,
                                    dimColor: pal.dimTrack
                                )
                                Text(host.isOnline ? "R\(host.ramPct) C\(host.cpuPct)" : "OFFLINE")
                                    .font(.system(size: 10, weight: .medium, design: .monospaced))
                                    .foregroundStyle(fgMuted)
                                    .fixedSize()
                            }
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 7)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: max(4, pal.cornerRadius - 4), style: .continuous)
                            .fill(isSelected ? pal.selectedCardBg : pal.cardBg)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: max(4, pal.cornerRadius - 4), style: .continuous)
                            .stroke(isSelected ? pal.selectedBorder : pal.border, lineWidth: isSelected ? 1.8 : 1.0)
                    )
                }
                .buttonStyle(.plain)
            }
        }
    }
}

struct SegmentedDotBar: View {
    let percent: Double
    let count: Int
    let activeColor: Color
    let dimColor: Color
    var square: Bool = false

    var body: some View {
        let lit = Int((percent.clamped(to: 0...100) / 100.0 * Double(count)).rounded())
        HStack(spacing: 3) {
            ForEach(0..<count, id: \.self) { i in
                if square {
                    RoundedRectangle(cornerRadius: 1)
                        .fill(i < lit ? activeColor : dimColor)
                        .frame(width: 5.5, height: 5.5)
                } else {
                    Circle()
                        .fill(i < lit ? activeColor : dimColor)
                        .frame(width: 5.5, height: 5.5)
                }
            }
        }
    }
}

struct SegmentedBarRects: View {
    let percent: Double
    let count: Int
    let activeColor: Color
    let dimColor: Color

    var body: some View {
        let lit = Int((percent.clamped(to: 0...100) / 100.0 * Double(count)).rounded())
        HStack(spacing: 2) {
            ForEach(0..<count, id: \.self) { i in
                RoundedRectangle(cornerRadius: 1)
                    .fill(i < lit ? activeColor : dimColor)
                    .frame(height: 5)
            }
        }
    }
}

struct CrtScanlinesOverlay: View {
    var body: some View {
        Canvas { ctx, size in
            var y: CGFloat = 2
            while y < size.height {
                ctx.fill(Path(CGRect(x: 0, y: y, width: size.width, height: 1)), with: .color(Color(hex: 0x39FF7A, alpha: 0.08)))
                y += 4
            }
        }
        .allowsHitTesting(false)
    }
}
