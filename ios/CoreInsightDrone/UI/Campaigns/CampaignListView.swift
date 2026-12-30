import SwiftUI

struct CampaignListView: View {
    @EnvironmentObject var appState: AppState
    @StateObject private var vm = CampaignListViewModel()

    var body: some View {
        NavigationStack {
            Group {
                if vm.isLoading && vm.campaigns.isEmpty {
                    ProgressView()
                } else if let error = vm.error, vm.campaigns.isEmpty {
                    ContentUnavailableView {
                        Label("No se pudo cargar", systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(error)
                    } actions: {
                        Button("Reintentar") { Task { await vm.load() } }
                    }
                } else if vm.campaigns.isEmpty {
                    ContentUnavailableView("Sin campañas", systemImage: "tray",
                                           description: Text("No hay campañas pendientes de captura."))
                } else {
                    List(vm.campaigns) { campaign in
                        NavigationLink(value: campaign) { CampaignRow(campaign: campaign) }
                    }
                    .refreshable { await vm.load() }
                }
            }
            .navigationTitle("Campañas")
            .navigationDestination(for: Campaign.self) { campaign in
                MissionPlaceholderView(campaign: campaign)
            }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Salir") { Task { await appState.logout() } }
                }
            }
        }
        .task { await vm.load() }
    }
}

struct CampaignRow: View {
    let campaign: Campaign
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(campaign.name).font(.headline)
            if let farm = campaign.windFarmName {
                Text(farm).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 2)
    }
}

/// Fase 2/4: selección de turbina, captura y misión DJI. Aún no portado.
struct MissionPlaceholderView: View {
    let campaign: Campaign
    var body: some View {
        ContentUnavailableView(campaign.name, systemImage: "airplane",
                               description: Text("Misión y captura disponibles en una próxima fase."))
    }
}
