import SwiftUI

@main
struct CoreInsightDroneApp: App {
    @StateObject private var appState = AppState()

    init() {
        // Registrar handlers de la cola offline ANTES de que arranque el motor.
        RepairModule.register()
        HoistModule.register()
        CleaningModule.register()
        SyncEngine.shared.registerBackgroundTask()
        _ = NetworkMonitor.shared
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(appState)
                .task { SyncEngine.shared.kick() }
        }
    }
}
