import SwiftUI
import UIKit

@main
struct FlipPulseApp: App {
    @StateObject private var store = PulseStore()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            DuoTentDashboardView(store: store)
                .preferredColorScheme(store.theme == .eink ? .light : .dark)
                .statusBarHidden(true)
                .persistentSystemOverlays(.hidden)
                .onAppear {
                    applyDebugLaunchArgs()
                    applyIdleTimer()
                    store.startPolling()
                }
                .onChange(of: store.keepAwake) { _, _ in
                    applyIdleTimer()
                }
                .onChange(of: scenePhase) { _, phase in
                    switch phase {
                    case .active:
                        applyIdleTimer()
                        store.startPolling()
                    case .background, .inactive:
                        UIApplication.shared.isIdleTimerDisabled = false
                        store.stopPolling()
                    @unknown default:
                        break
                    }
                }
        }
    }

    private func applyIdleTimer() {
        UIApplication.shared.isIdleTimerDisabled = store.keepAwake
    }

    private func applyDebugLaunchArgs() {
        #if DEBUG
        let args = ProcessInfo.processInfo.arguments
        if let idx = args.firstIndex(of: "-duoTheme"), idx + 1 < args.count,
           let parsed = CoverTheme(rawValue: args[idx + 1]) {
            store.setTheme(parsed)
        }
        if let idx = args.firstIndex(of: "-duoTestUrl"), idx + 1 < args.count {
            let url = args[idx + 1]
            Task {
                let live = await PulseSharedDefaults.fetchSingle(HostConfig(id: "live-test", name: "Mac Studio", url: url))
                if live.isOnline {
                    var merged = HostState.previewFleet()
                    merged[0] = live
                    store.states = merged
                    store.activeHostId = live.config.id
                }
            }
        }
        if args.contains("-duoLandscape") {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                if let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene {
                    scene.requestGeometryUpdate(.iOS(interfaceOrientations: .landscapeRight)) { _ in }
                }
            }
        }
        #endif
    }
}
