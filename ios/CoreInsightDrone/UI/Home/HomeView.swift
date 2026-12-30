import SwiftUI

enum AppSection: String, CaseIterable, Identifiable {
    case inspection = "Inspección", repair = "Reparación", cleaning = "Limpieza", hoist = "Polipasto"
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .inspection: return "airplane"
        case .repair: return "wrench.and.screwdriver"
        case .cleaning: return "sparkles"
        case .hoist: return "arrow.up.and.down.square"
        }
    }
}

/// Contenedor principal: secciones disponibles según el rol (igual que los toggles de Android).
/// - Operadores de dron (inspector/admin/supervisor): Inspección.
/// - Técnicos/admin/supervisor: Reparación, Limpieza y Polipasto.
struct HomeView: View {
    @EnvironmentObject var appState: AppState
    @StateObject private var sync = SyncEngine.shared
    @StateObject private var net = NetworkMonitor.shared
    @State private var section: AppSection

    private let sections: [AppSection]

    init(role: UserRole, startOnRepair: Bool) {
        var s: [AppSection] = []
        if role.canOperateDrone { s.append(.inspection) }
        if role.canRepair { s += [.repair, .cleaning, .hoist] }
        sections = s
        _section = State(initialValue: startOnRepair && s.contains(.repair) ? .repair : (s.first ?? .inspection))
    }

    var body: some View {
        VStack(spacing: 0) {
            if !net.isOnline {
                Label("Sin conexión. Los cambios se sincronizarán al reconectar.", systemImage: "wifi.slash")
                    .font(.footnote).frame(maxWidth: .infinity).padding(6)
                    .background(Color.orange.opacity(0.2))
            }
            Group {
                switch section {
                case .inspection: CampaignListView()
                case .repair: RepairRootView()
                case .cleaning: CleaningRootView()
                case .hoist: HoistRootView()
                }
            }
            if sections.count > 1 {
                Picker("Sección", selection: $section) {
                    ForEach(sections) { s in Label(s.rawValue, systemImage: s.icon).tag(s) }
                }
                .pickerStyle(.segmented)
                .padding(8)
                .background(.bar)
            }
        }
    }
}
