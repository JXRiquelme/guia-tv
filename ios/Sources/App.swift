import SwiftUI
import AVFoundation

@main
struct TVODApp: App {
    @StateObject private var model = AppModel()
    @Environment(\.scenePhase) private var phase

    init() {
        // sound even with the silent switch on, like any video app
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        }
        .onChange(of: phase) { p in
            if p == .background { model.pause() }
            if p == .active { Cloud.shared.refresh() }
        }
    }
}
