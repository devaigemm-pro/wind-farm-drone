import Foundation
import SwiftData

/// Cache genérico clave → JSON. Los módulos cachean sus DTOs aquí (equivale a las tablas Cached* de Room)
/// sin migraciones de esquema. Usar claves con prefijo de dominio: "repair.campaigns", "hoist.detail.<id>".
@Model
final class CacheEntry {
    @Attribute(.unique) var key: String
    var json: Data
    var updatedAt: Date
    init(key: String, json: Data, updatedAt: Date = Date()) {
        self.key = key; self.json = json; self.updatedAt = updatedAt
    }
}

/// Operación pendiente de la cola offline (equivale a *_sync_queue de Room).
@Model
final class QueuedOperation {
    @Attribute(.unique) var id: UUID
    var domain: String          // "repair" | "hoist" | "cleaning" | "drone"
    var kind: String           // clave del handler registrado en SyncEngine
    var payload: Data          // JSON del módulo
    var filePath: String?      // archivo local asociado (foto), relativo a PhotoStore.directory
    var status: String         // pending | uploading | failed
    var retryCount: Int
    var lastError: String?
    var createdAt: Date
    var lastAttemptAt: Date?
    init(domain: String, kind: String, payload: Data, filePath: String?) {
        self.id = UUID(); self.domain = domain; self.kind = kind; self.payload = payload
        self.filePath = filePath; self.status = "pending"; self.retryCount = 0; self.createdAt = Date()
    }
}

/// Copia inmutable y Sendable de una operación para pasarla a los handlers.
struct QueueItem: Sendable {
    let id: UUID
    let domain: String
    let kind: String
    let payload: Data
    let filePath: String?
    let retryCount: Int

    func decode<T: Decodable>(_ type: T.Type = T.self) throws -> T { try JSONDecoder().decode(T.self, from: payload) }
    /// Ruta absoluta del archivo local (si existe).
    var fileURL: URL? { filePath.map { PhotoStore.url(for: $0) } }
}
