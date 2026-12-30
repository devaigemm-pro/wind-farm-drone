import Foundation

@MainActor
final class CampaignListViewModel: ObservableObject {
    @Published var campaigns: [Campaign] = []
    @Published var isLoading = false
    @Published var error: String?

    private let repo = CampaignRepository()

    func load() async {
        guard TokenStorage.shared.userId != nil else { error = "Not authenticated"; return }
        isLoading = true
        error = nil
        defer { isLoading = false }
        do {
            // Solo campañas pendientes de captura con dron (awaiting_photos), igual que Android.
            campaigns = try await repo.getCampaigns().filter { $0.status == .awaitingPhotos }
        } catch {
            self.error = error.localizedDescription
        }
    }
}
