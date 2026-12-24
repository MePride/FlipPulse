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
}
