import SwiftUI
import Combine

/// Lista superior: campañas de limpieza (campaign.type = 'cleaning') del técnico.
@MainActor
final class CleaningListViewModel: ObservableObject {
    @Published var campaigns: [CleaningCampaign] = []
    @Published var isLoading = false
    @Published var pendingSync = 0
    @Published var isSyncing = false
    @Published var message: String?

    private var bag = Set<AnyCancellable>()
    private var lastDomainPending = 0

    init() {
        SyncEngine.shared.$pendingByDomain
            .sink { [weak self] d in
                let n = d["cleaning"] ?? 0
                Task { @MainActor [weak self] in await self?.onQueueChanged(n) }
            }.store(in: &bag)
        SyncEngine.shared.$isSyncing
            .sink { [weak self] s in Task { @MainActor [weak self] in self?.isSyncing = s } }
            .store(in: &bag)
        Task { await refreshPending() }
    }

    private func onQueueChanged(_ domainPending: Int) async {
        await refreshPending()
        // Cola vaciada (p. ej. se finalizó una limpieza): refrescar la lista.
        if domainPending == 0 && lastDomainPending > 0 { await load(silent: true) }
        lastDomainPending = domainPending
    }

    private func refreshPending() async {
        pendingSync = await CleaningJournal.shared.unsyncedCount()
    }

    func load(silent: Bool = false) async {
        if !silent { isLoading = true }
        do {
            campaigns = try await CleaningRepository.getCleaningCampaigns()
        } catch {
            message = error.localizedDescription
        }
        isLoading = false
        await refreshPending()
    }

    /// Fuerza el drenaje de la cola para subir ya las fotos pendientes.
    func syncNow() {
        guard NetworkMonitor.shared.isOnlineNow() else {
            message = "Sin conexión. Conéctate a una red para sincronizar."
            return
        }
        SyncEngine.shared.forceSync()
    }

    var syncText: String {
        if isSyncing { return pendingSync > 0 ? "Sincronizando… \(pendingSync) fotos" : "Sincronizando…" }
        if pendingSync > 0 { return pendingSync == 1 ? "1 foto por sincronizar" : "\(pendingSync) fotos por sincronizar" }
        return "Todo sincronizado"
    }
    var syncEnabled: Bool { !isSyncing && pendingSync > 0 }
}

struct CleaningListView: View {
    @EnvironmentObject private var appState: AppState
    @StateObject private var vm = CleaningListViewModel()
    @State private var showAbout = false
    @State private var showLogout = false
    @State private var spin = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            syncRow
            if vm.isLoading && vm.campaigns.isEmpty {
                ProgressView().frame(maxWidth: .infinity).padding(.top, 40)
            } else if vm.campaigns.isEmpty {
                Text("No hay campañas de limpieza")
                    .font(.system(size: 14)).foregroundStyle(CleaningTheme.onSurfaceVariant)
                    .frame(maxWidth: .infinity).padding(.top, 40)
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(vm.campaigns) { c in
                            NavigationLink(value: c) { campaignCard(c) }.buttonStyle(.plain)
                        }
                    }
                }
            }
        }
        .padding(.horizontal, 20).padding(.top, 8)
        .background(Color(.systemBackground))
        .navigationTitle("Campañas de Limpieza")
        .navigationBarTitleDisplayMode(.large)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button { showAbout = true } label: { Image(systemName: "info.circle") }
                    .accessibilityLabel("Acerca de")
                Button("Cerrar Sesión") { showLogout = true }
                    .font(.system(size: 13, weight: .semibold))
            }
        }
        .task { await vm.load() }
        .refreshable { await vm.load(silent: true) }
        .alert("Acerca de", isPresented: $showAbout) {
            Button("Cerrar", role: .cancel) {}
        } message: {
            Text("\(appName)\n\nVersión \(appVersion)")
        }
        .alert("Cerrar Sesión", isPresented: $showLogout) {
            Button("Cancelar", role: .cancel) {}
            Button("Cerrar Sesión", role: .destructive) { Task { await appState.logout() } }
        } message: {
            Text("¿Seguro que quieres cerrar sesión?")
        }
        .alert("Aviso", isPresented: Binding(get: { vm.message != nil }, set: { if !$0 { vm.message = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(vm.message ?? "")
        }
    }

    private var syncRow: some View {
        HStack {
            Text(vm.syncText)
                .font(.system(size: 12)).foregroundStyle(CleaningTheme.onSurfaceVariant)
            Spacer()
            Button { vm.syncNow() } label: {
                Image(systemName: "arrow.triangle.2.circlepath")
                    .font(.system(size: 17, weight: .semibold)).foregroundStyle(CleaningTheme.statusYellow)
                    .rotationEffect(.degrees(vm.isSyncing && spin ? 360 : 0))
                    .animation(vm.isSyncing ? .linear(duration: 0.9).repeatForever(autoreverses: false) : .default, value: spin)
                    .frame(width: 40, height: 40)
                    .background(CleaningTheme.primary.opacity(vm.syncEnabled || vm.isSyncing ? 1 : 0.4), in: Circle())
            }
            .disabled(!vm.syncEnabled)
            .accessibilityLabel("Sincronizar fotos")
            .onChange(of: vm.isSyncing) { _, s in spin = s }
        }
    }

    private func campaignCard(_ c: CleaningCampaign) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 4) {
                Text(c.title).font(.system(size: 17, weight: .semibold)).foregroundStyle(CleaningTheme.onSurface)
                Text("\(c.photoCount == 1 ? "1 foto" : "\(c.photoCount) fotos") · \(c.statusLabel)")
                    .font(.system(size: 13)).foregroundStyle(CleaningTheme.onSurfaceVariant)
            }
            Spacer()
            Image(systemName: "chevron.right").foregroundStyle(CleaningTheme.onSurfaceVariant)
        }
        .padding(16)
        .frame(maxWidth: .infinity)
        .background(CleaningTheme.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(CleaningTheme.outline, lineWidth: 1))
    }

    private var appName: String {
        (Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String)
            ?? (Bundle.main.object(forInfoDictionaryKey: "CFBundleName") as? String) ?? "CoreInsight Drone"
    }
    private var appVersion: String {
        let v = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
        let b = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1"
        return "\(v) (\(b))"
    }
}
