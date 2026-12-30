import SwiftUI
import Combine

/// Port de RepairCampaignViewModel.kt: defectos (work orders) de una campaña.
@MainActor
final class RepairCampaignViewModel: ObservableObject {
    let campaign: RepairCampaign
    @Published var isLoading = false
    @Published var workOrders: [RepairWorkOrder] = []
    @Published var error: String?
    @Published var pendingSync = 0
    @Published var isSyncing = false
    @Published var expanded: Set<String> = []
    private var bag = Set<AnyCancellable>()
    private let repo = RepairRepository.shared

    init(campaign: RepairCampaign) {
        self.campaign = campaign
        let engine = SyncEngine.shared
        engine.$pendingByDomain.removeDuplicates().sink { [weak self] _ in
            Task { @MainActor in self?.pendingSync = await RepairPendingTracker.shared.count() }
        }.store(in: &bag)
        engine.$isSyncing.sink { [weak self] in self?.isSyncing = $0 }.store(in: &bag)
        Task { pendingSync = await RepairPendingTracker.shared.count() }
    }

    var items: [DefectListItem] { groupDefectsByBlade(workOrders, expanded: expanded) }

    func toggle(_ key: String) { if !expanded.insert(key).inserted { expanded.remove(key) } }

    func load() async {
        isLoading = true; error = nil
        do { workOrders = try await repo.getWorkOrdersForCampaign(quoteId: campaign.quoteId) }
        catch { self.error = error.localizedDescription }
        isLoading = false
    }

    /// Empuja la cola ahora (despierta un drenaje dormido por backoff).
    func syncNow() {
        guard NetworkMonitor.shared.isOnline else {
            error = "Sin conexión. Conéctate a una red para sincronizar."
            return
        }
        SyncEngine.shared.forceSync()
    }

    /// Crea u obtiene la reparación del defecto y devuelve la ruta al detalle.
    func open(_ order: RepairWorkOrder) async -> RepairDetailRoute? {
        isLoading = true
        defer { isLoading = false }
        guard let techId = TokenStorage.shared.userId else { error = "No autenticado"; return nil }
        do {
            let repair = try await repo.startOrGetRepair(workOrderId: order.workOrderId, defectId: order.defectId,
                                                         turbineId: order.turbineId, technicianId: techId)
            // Identificador del defecto = código + identificador de la planilla web ("A1-DAÑO 300"), sin el tipo.
            let ident = [order.defectCode?.rpNilIfBlank, order.defectIdentifier?.rpNilIfBlank]
                .compactMap { $0 }.joined(separator: "-")
            return RepairDetailRoute(repairId: repair.id, workOrderId: order.workOrderId,
                                     defectName: ident, defectSide: order.defectSide)
        } catch {
            self.error = error.localizedDescription
            return nil
        }
    }
}

struct RepairCampaignView: View {
    let onOpen: (RepairDetailRoute) -> Void
    @StateObject private var vm: RepairCampaignViewModel

    init(campaign: RepairCampaign, onOpen: @escaping (RepairDetailRoute) -> Void) {
        _vm = StateObject(wrappedValue: RepairCampaignViewModel(campaign: campaign))
        self.onOpen = onOpen
    }

    var body: some View {
        VStack(spacing: 0) {
            header
            ZStack {
                List {
                    ForEach(vm.items) { item in
                        switch item {
                        case .bladeHeader(let key, let label, let count, let expanded):
                            Button { vm.toggle(key) } label: {
                                HStack {
                                    Text(label).font(.headline)
                                    Spacer()
                                    Text(count == 1 ? "1 defecto" : "\(count) defectos").font(.subheadline).foregroundStyle(.secondary)
                                    Image(systemName: "chevron.right").font(.footnote.bold())
                                        .rotationEffect(.degrees(expanded ? 90 : 0))
                                        .foregroundStyle(.secondary)
                                }.contentShape(Rectangle())
                            }.buttonStyle(.plain)
                        case .defect(let wo):
                            Button { Task { if let r = await vm.open(wo) { onOpen(r) } } } label: { RepairDefectRow(order: wo) }
                                .buttonStyle(.plain)
                        }
                    }
                }
                .listStyle(.plain)
                .refreshable { await vm.load() }
                if vm.isLoading { ProgressView().padding().background(.regularMaterial, in: RoundedRectangle(cornerRadius: 10)) }
            }
        }
        .navigationTitle("Defectos — \(vm.campaign.turbineName ?? "")")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { Task { await vm.load() } }
        .alert("Aviso", isPresented: Binding(get: { vm.error != nil }, set: { if !$0 { vm.error = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(vm.error ?? "") }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Selecciona un defecto para iniciar su reparación").font(.subheadline).foregroundStyle(.secondary)
            HStack {
                Text(syncText).font(.footnote).foregroundStyle(vm.pendingSync > 0 ? RepairTheme.yellow : .secondary)
                Spacer()
                Button { vm.syncNow() } label: {
                    Image(systemName: "arrow.triangle.2.circlepath")
                        .rotationEffect(.degrees(vm.isSyncing ? 360 : 0))
                        .animation(vm.isSyncing ? .linear(duration: 0.9).repeatForever(autoreverses: false) : .default, value: vm.isSyncing)
                }
                .disabled(vm.isSyncing || vm.pendingSync == 0)
            }
        }
        .padding(.horizontal).padding(.vertical, 8)
        .background(.bar)
    }

    private var syncText: String {
        if vm.isSyncing { return vm.pendingSync > 0 ? "Sincronizando… \(vm.pendingSync) fotos" : "Sincronizando…" }
        if vm.pendingSync > 0 { return vm.pendingSync == 1 ? "1 foto por sincronizar" : "\(vm.pendingSync) fotos por sincronizar" }
        return "Todo sincronizado"
    }
}

private struct RepairDefectRow: View {
    let order: RepairWorkOrder
    var body: some View {
        HStack(spacing: 10) {
            RoundedRectangle(cornerRadius: 2).fill(severityColor).frame(width: 5)
            VStack(alignment: .leading, spacing: 3) {
                Text(order.defectDisplayName).font(.body.weight(.semibold))
                if !subtitle.isEmpty { Text(subtitle).font(.subheadline).foregroundStyle(.secondary) }
            }
            Spacer()
            Text(status.0).font(.caption.bold()).foregroundStyle(.white)
                .padding(.horizontal, 10).padding(.vertical, 4).background(status.1, in: Capsule())
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
    private var severityColor: Color {
        switch order.defectSeverity {
        case .some(4...5): return RepairTheme.red
        case .some(3): return RepairTheme.yellow
        default: return RepairTheme.green
        }
    }
    /// "{cara} · Radio {mm} mm"  p. ej. "SS · Radio 4100 mm"
    private var subtitle: String {
        let side = order.defectSide?.rpNilIfBlank?.uppercased()
        let radius = order.defectRadius.map { r -> String in
            let mm = r * 1000
            return "Radio \(mm.truncatingRemainder(dividingBy: 1) == 0 ? String(Int(mm)) : String(mm)) mm"
        }
        let s = [side, radius].compactMap { $0 }.joined(separator: " · ")
        return s.isEmpty ? (order.bladeSide ?? "") : s
    }
    private var status: (String, Color) {
        switch order.repairStatus {
        case "completed": return ("Reparado", RepairTheme.green)
        case "in_progress": return ("En progreso", RepairTheme.yellow)
        default: return ("Pendiente", RepairTheme.blue)
        }
    }
}
