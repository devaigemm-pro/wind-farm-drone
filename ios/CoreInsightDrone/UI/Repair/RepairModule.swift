import SwiftUI

/// Punto de entrada del módulo Reparación. Se llama una vez al arrancar la app para registrar
/// los handlers de la cola offline (SyncEngine.shared.register(kind:handler:)).
enum RepairModule {
    @MainActor static func register() {
        RepairSync.registerHandlers()
    }
}

/// Paleta de Reparación (misma que Android: colors.xml).
enum RepairTheme {
    static let green = Color(red: 0x3F / 255, green: 0x7D / 255, blue: 0x58 / 255)   // primary / status_green
    static let yellow = Color(red: 0xC9 / 255, green: 0x8A / 255, blue: 0x16 / 255)  // status_yellow
    static let red = Color(red: 0xBA / 255, green: 0x3A / 255, blue: 0x2E / 255)      // status_red
    static let blue = Color(red: 0x3B / 255, green: 0x6E / 255, blue: 0x8F / 255)     // status_blue
}

/// Navegación del módulo.
struct RepairDetailRoute: Hashable {
    let repairId: String
    let workOrderId: String
    let defectName: String
    let defectSide: String?
}

enum RepairRoute: Hashable {
    case campaign(RepairCampaign)
    case detail(RepairDetailRoute)
}

/// Vista raíz del módulo Reparación (se muestra dentro del hub de módulos, sin NavigationStack propio fuera de aquí).
struct RepairRootView: View {
    @EnvironmentObject var appState: AppState
    @StateObject private var vm = RepairListViewModel()
    @State private var path: [RepairRoute] = []
    @State private var showAbout = false
    @State private var confirmLogout = false

    var body: some View {
        NavigationStack(path: $path) {
            Group {
                if vm.isLoading && vm.campaigns.isEmpty {
                    ProgressView()
                } else if let error = vm.error, vm.campaigns.isEmpty {
                    ContentUnavailableView {
                        Label("No se pudo cargar", systemImage: "exclamationmark.triangle")
                    } description: { Text(error) } actions: {
                        Button("Reintentar") { Task { await vm.load() } }
                    }
                } else if vm.campaigns.isEmpty {
                    ContentUnavailableView("No hay campañas de reparación aprobadas", systemImage: "wrench.and.screwdriver")
                } else {
                    List(vm.campaigns) { c in
                        Button { path.append(.campaign(c)) } label: { RepairCampaignRow(campaign: c) }
                            .buttonStyle(.plain)
                    }
                    .refreshable { await vm.load() }
                }
            }
            .navigationTitle("Campañas de Reparación")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button("Acerca de", systemImage: "info.circle") { showAbout = true }
                        Button("Cerrar Sesión", systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) { confirmLogout = true }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
            }
            .navigationDestination(for: RepairRoute.self) { route in
                switch route {
                case .campaign(let c):
                    RepairCampaignView(campaign: c) { path.append(.detail($0)) }
                case .detail(let d):
                    RepairDetailView(route: d)
                }
            }
        }
        .tint(RepairTheme.green)
        .task { await vm.load() }
        .onAppear { Task { await vm.load() } }
        .alert("Acerca de", isPresented: $showAbout) {
            Button("Cerrar", role: .cancel) {}
        } message: {
            let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "-"
            let b = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "-"
            Text("Core Insight Drone\n\nVersión \(v) (\(b))")
        }
        .alert("Cerrar Sesión", isPresented: $confirmLogout) {
            Button("Cancelar", role: .cancel) {}
            Button("Cerrar Sesión", role: .destructive) { Task { await appState.logout() } }
        } message: { Text("¿Seguro que quieres cerrar sesión?") }
    }
}

private struct RepairCampaignRow: View {
    let campaign: RepairCampaign
    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 4) {
                Text(campaign.title).font(.headline)
                Text("\(campaign.defectCount) defectos · \(campaign.completedCount) reparados")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer()
            Image(systemName: "chevron.right").font(.footnote).foregroundStyle(.tertiary)
        }
        .contentShape(Rectangle())
        .padding(.vertical, 4)
    }
}

@MainActor
final class RepairListViewModel: ObservableObject {
    @Published var isLoading = false
    @Published var campaigns: [RepairCampaign] = []
    @Published var error: String?
    private let repo = RepairRepository.shared

    func load() async {
        guard !isLoading else { return }
        isLoading = true; error = nil
        do { campaigns = try await repo.getRepairCampaigns() }
        catch { self.error = error.localizedDescription }
        isLoading = false
    }
}
