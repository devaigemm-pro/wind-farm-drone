import Foundation
import Network

/// Estado de conectividad (equivale a NetworkMonitor de Android).
@MainActor
final class NetworkMonitor: ObservableObject {
    static let shared = NetworkMonitor()
    @Published private(set) var isOnline = true
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "network.monitor")
    nonisolated(unsafe) private var started = false

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            let online = path.status == .satisfied
            Task { @MainActor in
                guard let self else { return }
                let was = self.isOnline
                self.isOnline = online
                if online && !was { SyncEngine.shared.kick() }
            }
        }
        monitor.start(queue: queue)
    }
    func isOnlineNow() -> Bool { isOnline }
}
