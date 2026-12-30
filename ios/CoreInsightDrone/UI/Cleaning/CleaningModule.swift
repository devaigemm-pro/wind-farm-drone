import SwiftUI

/// Punto de entrada del módulo Limpieza. Se llama una vez al arrancar la app para registrar
/// los handlers de la cola offline (SyncEngine.shared.register(kind:handler:)).
enum CleaningModule {
    static func register() {
        // register(kind:) es @MainActor; la app lo invoca desde App.init (hilo principal).
        MainActor.assumeIsolated { CleaningSync.register() }
    }
}

/// Vista raíz del módulo Limpieza (se muestra dentro del hub de módulos).
struct CleaningRootView: View {
    var body: some View {
        NavigationStack {
            CleaningListView()
                .navigationDestination(for: CleaningCampaign.self) { c in
                    CleaningDetailView(campaign: c)
                }
        }
    }
}
