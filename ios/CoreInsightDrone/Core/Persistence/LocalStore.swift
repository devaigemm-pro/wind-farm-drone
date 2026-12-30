import Foundation
import SwiftData

/// Acceso a SwiftData en un actor (seguro entre hilos). Cache JSON + cola offline.
@ModelActor
actor LocalStore {
    static let shared: LocalStore = {
        let schema = Schema([CacheEntry.self, QueuedOperation.self])
        let config = ModelConfiguration(schema: schema)
        // Cache = espejo del servidor: si el esquema cambia, se recrea limpio (equivale a fallbackToDestructiveMigration).
        let container: ModelContainer
        do { container = try ModelContainer(for: schema, configurations: config) }
        catch {
            try? FileManager.default.removeItem(at: config.url)
            container = try! ModelContainer(for: schema, configurations: config)
        }
        return LocalStore(modelContainer: container)
    }()

    // MARK: Cache

    func cachePut<T: Encodable>(_ key: String, _ value: T) {
        guard let json = try? JSONEncoder().encode(value) else { return }
        if let e = try? modelContext.fetch(FetchDescriptor<CacheEntry>(predicate: #Predicate { $0.key == key })).first {
            e.json = json; e.updatedAt = Date()
        } else {
            modelContext.insert(CacheEntry(key: key, json: json))
        }
        try? modelContext.save()
    }

    func cacheGet<T: Decodable>(_ key: String, as type: T.Type = T.self) -> T? {
        guard let e = try? modelContext.fetch(FetchDescriptor<CacheEntry>(predicate: #Predicate { $0.key == key })).first
        else { return nil }
        return try? JSONDecoder().decode(T.self, from: e.json)
    }

    func cacheRemove(prefix: String) {
        let all = (try? modelContext.fetch(FetchDescriptor<CacheEntry>())) ?? []
        for e in all where e.key.hasPrefix(prefix) { modelContext.delete(e) }
        try? modelContext.save()
    }

    // MARK: Cola

    @discardableResult
    func enqueue(domain: String, kind: String, payload: Data, filePath: String?) -> UUID {
        let op = QueuedOperation(domain: domain, kind: kind, payload: payload, filePath: filePath)
        modelContext.insert(op)
        try? modelContext.save()
        return op.id
    }

    /// Siguiente operación reprocesable (pending o failed), FIFO por antigüedad.
    func nextOperation(skipping: Set<UUID> = []) -> QueueItem? {
        var d = FetchDescriptor<QueuedOperation>(
            predicate: #Predicate { $0.status != "uploading" },
            sortBy: [SortDescriptor(\.createdAt)])
        d.fetchLimit = 50
        guard let ops = try? modelContext.fetch(d), let op = ops.first(where: { !skipping.contains($0.id) }) else { return nil }
        op.status = "uploading"; op.lastAttemptAt = Date()
        try? modelContext.save()
        return QueueItem(id: op.id, domain: op.domain, kind: op.kind, payload: op.payload,
                         filePath: op.filePath, retryCount: op.retryCount)
    }

    func complete(_ id: UUID) {
        if let op = find(id) {
            if let p = op.filePath { PhotoStore.deleteIfUnreferenced(p, except: id, in: modelContext) }
            modelContext.delete(op)
            try? modelContext.save()
        }
    }

    func fail(_ id: UUID, error: String) {
        if let op = find(id) {
            op.status = "failed"; op.retryCount += 1; op.lastError = error
            try? modelContext.save()
        }
    }

    /// Rescata operaciones huérfanas en 'uploading' de una sesión previa muerta (los handlers son idempotentes).
    func resetStuck() {
        let ops = (try? modelContext.fetch(FetchDescriptor<QueuedOperation>(predicate: #Predicate { $0.status == "uploading" }))) ?? []
        ops.forEach { $0.status = "pending" }
        try? modelContext.save()
    }

    func pendingCounts() -> [String: Int] {
        let ops = (try? modelContext.fetch(FetchDescriptor<QueuedOperation>())) ?? []
        return Dictionary(grouping: ops, by: \.domain).mapValues(\.count)
    }

    func removeAll(domain: String) {
        let ops = (try? modelContext.fetch(FetchDescriptor<QueuedOperation>(predicate: #Predicate { $0.domain == domain }))) ?? []
        ops.forEach { modelContext.delete($0) }
        try? modelContext.save()
    }

    private func find(_ id: UUID) -> QueuedOperation? {
        try? modelContext.fetch(FetchDescriptor<QueuedOperation>(predicate: #Predicate { $0.id == id })).first
    }
}
