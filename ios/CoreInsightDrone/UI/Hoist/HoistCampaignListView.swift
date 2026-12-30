import SwiftUI
import Combine

@MainActor
final class HoistListViewModel: ObservableObject {
    @Published var campaigns: [HoistCertCampaign] = []
    @Published var isLoading = false
    @Published var toast: String?
    @Published private(set) var pendingSync = 0
    @Published private(set) var isSyncing = false
    private var bag = Set<AnyCancellable>()

    init() {
        HoistSyncTracker.shared.$outstanding
            .map { $0.values.filter { $0.kind == HoistOpKind.photo }.count }
            .removeDuplicates()
            .sink { [weak self] in self?.pendingSync = $0 }
            .store(in: &bag)
        SyncEngine.shared.$isSyncing
            .removeDuplicates()
            .sink { [weak self] in self?.isSyncing = $0 }
            .store(in: &bag)
    }

    func load() async {
        isLoading = true
        await HoistSyncTracker.shared.reconcile()
        do { campaigns = try await HoistRepository.campaigns() }
        catch { toast = error.localizedDescription }
        isLoading = false
    }

    /// Empuja la cola ya (ignora la pausa de backoff). Offline avisa en vez de intentar.
    func syncNow() {
        guard NetworkMonitor.shared.isOnlineNow() else {
            toast = "Sin conexión. Conéctate a una red para sincronizar."
            return
        }
        SyncEngine.shared.forceSync()
    }
}

struct HoistCampaignListView: View {
    @EnvironmentObject var appState: AppState
    @StateObject private var vm = HoistListViewModel()
    @State private var showAbout = false
    @State private var showLogout = false

    private var syncText: String {
        if vm.isSyncing { return vm.pendingSync > 0 ? "Sincronizando… \(vm.pendingSync) fotos" : "Sincronizando…" }
        if vm.pendingSync > 0 { return vm.pendingSync == 1 ? "1 foto por sincronizar" : "\(vm.pendingSync) fotos por sincronizar" }
        return "Todo sincronizado"
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Text(syncText).font(.caption).foregroundStyle(HoistTheme.onSurfaceVariant)
                Spacer()
                Button { vm.syncNow() } label: { HoistSyncIcon(spinning: vm.isSyncing) }
                    .disabled(vm.isSyncing || vm.pendingSync == 0)
            }
            .padding(.horizontal, 16).padding(.vertical, 8)

            if vm.isLoading && vm.campaigns.isEmpty {
                Spacer(); ProgressView(); Spacer()
            } else if vm.campaigns.isEmpty {
                Spacer()
                Text("No hay certificaciones de polipastos activas")
                    .foregroundStyle(HoistTheme.onSurface).padding()
                Spacer()
            } else {
                List(vm.campaigns) { c in
                    NavigationLink(value: c) { HoistCampaignRow(campaign: c) }
                }
                .listStyle(.plain)
                .refreshable { await vm.load() }
            }
        }
        .navigationTitle("Certificación de Polipastos")
        .navigationBarTitleDisplayMode(.large)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button("Acerca de") { showAbout = true }
                    Button("Cerrar sesión", role: .destructive) { showLogout = true }
                } label: { Image(systemName: "ellipsis.circle") }
            }
        }
        .onAppear { Task { await vm.load() } }
        .hoistToast($vm.toast)
        .alert("Acerca de", isPresented: $showAbout) {
            Button("Cerrar", role: .cancel) {}
        } message: {
            let info = Bundle.main.infoDictionary
            let name = (info?["CFBundleDisplayName"] as? String) ?? (info?["CFBundleName"] as? String) ?? "Core Insight Drone"
            Text("\(name)\n\nVersión \(info?["CFBundleShortVersionString"] as? String ?? "-") (\(info?["CFBundleVersion"] as? String ?? "-"))")
        }
        .alert("Cerrar Sesión", isPresented: $showLogout) {
            Button("Cancelar", role: .cancel) {}
            Button("Cerrar Sesión", role: .destructive) { Task { await appState.logout() } }
        } message: { Text("¿Seguro que quieres cerrar sesión?") }
    }
}

private struct HoistCampaignRow: View {
    let campaign: HoistCertCampaign
    private var statusLabel: String {
        switch campaign.status {
        case "hoist_open": return "Abierta"
        case "hoist_in_progress": return "En progreso"
        case "hoist_done": return "Finalizada"
        default: return campaign.status
        }
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(campaign.title).font(.headline).foregroundStyle(HoistTheme.onSurface)
            Text("\(campaign.photoCount == 1 ? "1 foto" : "\(campaign.photoCount) fotos") · \(statusLabel)")
                .font(.subheadline).foregroundStyle(HoistTheme.onSurfaceVariant)
        }
        .padding(.vertical, 6)
    }
}

/// Ícono de sincronizar que gira mientras hay una subida en curso.
struct HoistSyncIcon: View {
    let spinning: Bool
    @State private var angle: Double = 0
    var body: some View {
        Image(systemName: "arrow.triangle.2.circlepath")
            .font(.title3).foregroundStyle(HoistTheme.brand)
            .rotationEffect(.degrees(angle))
            .onAppear { update(spinning) }
            .onChange(of: spinning) { _, new in update(new) }
    }
    private func update(_ on: Bool) {
        if on {
            angle = 0
            withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) { angle = 360 }
        } else {
            withAnimation(.default) { angle = 0 }
        }
    }
}
