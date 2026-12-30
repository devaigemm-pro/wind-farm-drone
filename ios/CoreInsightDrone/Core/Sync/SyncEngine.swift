import Foundation
import UIKit
import BackgroundTasks

/// Motor de la cola offline. Los módulos registran un handler por `kind` y encolan operaciones.
///
/// Contrato de handlers:
///  - Deben ser IDEMPOTENTES (reintentar no duplica): subir con upsert, tolerar 409 en inserts.
///  - Una operación = una unidad completa (p. ej. subir foto + miniatura + registrar fila).
///  - Lanzar error => la operación queda `failed` y se reintenta con backoff (reintento perpetuo).
@MainActor
final class SyncEngine: ObservableObject {
    static let shared = SyncEngine()
    static let bgTaskId = "com.coreinsight.droneios.sync"

    typealias Handler = @Sendable (QueueItem) async throws -> Void

    @Published private(set) var pendingByDomain: [String: Int] = [:]
    @Published private(set) var isSyncing = false
    @Published private(set) var lastError: String?

    private var handlers: [String: Handler] = [:]
    private var task: Task<Void, Never>?
    private var forceNext = false
    private let store = LocalStore.shared

    func pending(_ domain: String) -> Int { pendingByDomain[domain] ?? 0 }

    func register(kind: String, handler: @escaping Handler) { handlers[kind] = handler }

    /// Encola una operación y despierta el motor.
    func enqueue<P: Encodable>(domain: String, kind: String, payload: P, filePath: String? = nil) async {
        let data = (try? JSONEncoder().encode(payload)) ?? Data()
        await store.enqueue(domain: domain, kind: kind, payload: data, filePath: filePath)
        await refreshCounts()
        kick()
    }

    func refreshCounts() async { pendingByDomain = await store.pendingCounts() }

    /// Botón "sincronizar ahora": ignora la pausa de backoff en este pase.
    func forceSync() { forceNext = true; kick() }

    /// Arranca el drenaje si no hay uno activo.
    func kick() {
        guard task == nil else { return }
        task = Task { [weak self] in
            await self?.drain()
            self?.task = nil
        }
    }

    private func drain() async {
        await store.resetStuck()
        await refreshCounts()
        var backoff: UInt64 = 5
        while !Task.isCancelled {
            guard NetworkMonitor.shared.isOnline else { break }
            isSyncing = true
            var failedIDs = Set<UUID>()
            var progressed = false
            while let item = await store.nextOperation(skipping: failedIDs) {
                guard let handler = handlers[item.kind] else {
                    // Handler aún no registrado: se deja pendiente.
                    await store.fail(item.id, error: "Sin handler para \(item.kind)")
                    failedIDs.insert(item.id); continue
                }
                do {
                    try await handler(item)
                    await store.complete(item.id)
                    progressed = true; lastError = nil
                } catch {
                    await store.fail(item.id, error: error.localizedDescription)
                    failedIDs.insert(item.id)
                    lastError = error.localizedDescription
                }
                await refreshCounts()
            }
            isSyncing = false
            // Si todo salió bien, terminamos. Si hubo fallos, esperar backoff y reintentar (perpetuo).
            if failedIDs.isEmpty { break }
            backoff = progressed ? 5 : min(backoff * 2, 120)
            if forceNext { forceNext = false } else { try? await Task.sleep(nanoseconds: backoff * 1_000_000_000) }
        }
        isSyncing = false
        await refreshCounts()
    }

    // MARK: Segundo plano

    /// Llamar una vez al arrancar la app (antes de que termine el launch).
    func registerBackgroundTask() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.bgTaskId, using: nil) { [weak self] bg in
            Task { @MainActor in
                self?.scheduleBackgroundTask()
                self?.kick()
                bg.expirationHandler = { }
                bg.setTaskCompleted(success: true)
            }
        }
    }

    func scheduleBackgroundTask() {
        let req = BGProcessingTaskRequest(identifier: Self.bgTaskId)
        req.requiresNetworkConnectivity = true
        try? BGTaskScheduler.shared.submit(req)
    }
}
