import Foundation

// MARK: - Payloads de la cola (domain = "repair")

/// Una foto = subir archivo + miniatura + registrar fila repair_photo (una sola operación idempotente).
struct RepairPhotoOp: Codable {
    let repairId: String
    let stageId: String
    let stageCode: String
    let captureOrder: Int
    let storagePath: String
    let thumbnailPath: String?
    let thumbLocal: String?       // relativo a PhotoStore.directory
    let filename: String
    let capturedAt: String?
}

struct RepairFinalizeOp: Codable {
    let repairId: String
    let workOrderId: String
}

/// PATCH de etapa encolado (nota/Z1/Z2 o toggle de grupo) cuando no había conectividad.
struct RepairStagePatchOp: Codable {
    let stageId: String?
    let repairId: String?
    let codes: [String]?
    let patch: RepUpdateStageRequest
}

/// Foto local aún no sincronizada (persistida: sobrevive a reinicios y alimenta la tira de miniaturas).
struct RepairPendingPhoto: Codable, Hashable, Sendable {
    let repairId: String
    let stageId: String
    let stageCode: String
    let captureOrder: Int
    let localFile: String
    let thumbLocal: String?
    let storagePath: String
    let thumbnailPath: String?
    let filename: String
    var key: String { "\(stageId)#\(captureOrder)" }
}

/// Registro durable de fotos pendientes. Sirve para: contador "N fotos por sincronizar", mostrar fotos
/// locales y diferir "finalizar" hasta que todas las fotos de la reparación estén sincronizadas.
actor RepairPendingTracker {
    static let shared = RepairPendingTracker()
    private let cacheKey = "repair.pendingPhotos"
    private var items: [RepairPendingPhoto]?

    private func load() async -> [RepairPendingPhoto] {
        if let items { return items }
        let loaded: [RepairPendingPhoto] = await LocalStore.shared.cacheGet(cacheKey) ?? []
        items = loaded
        return loaded
    }
    private func save(_ list: [RepairPendingPhoto]) async {
        items = list
        await LocalStore.shared.cachePut(cacheKey, list)
    }
    func add(_ p: RepairPendingPhoto) async {
        var l = await load()
        l.removeAll { $0.key == p.key }
        l.append(p)
        await save(l)
    }
    func remove(key: String) async {
        var l = await load()
        l.removeAll { $0.key == key }
        await save(l)
    }
    func all() async -> [RepairPendingPhoto] { await load() }
    func count() async -> Int { await load().count }
    func count(repairId: String) async -> Int { await load().filter { $0.repairId == repairId }.count }
    func photos(stageId: String) async -> [RepairPendingPhoto] { await load().filter { $0.stageId == stageId } }
}

// MARK: - Cola: encolar + handlers

enum RepairSync {
    static let domain = "repair"
    static let photoKind = "repair.photo"
    static let finalizeKind = "repair.finalize"
    static let stagePatchKind = "repair.stagePatch"

    /// Registra los handlers en el SyncEngine (se llama una vez al arrancar la app).
    @MainActor static func registerHandlers() {
        let repo = RepairRepository.shared

        SyncEngine.shared.register(kind: photoKind) { item in
            let op: RepairPhotoOp = try item.decode()
            guard let url = item.fileURL, FileManager.default.fileExists(atPath: url.path) else {
                // La foto principal sin binario es un error real (no éxito): queda visible y se reintenta.
                throw RepairError("Local photo file missing: \(item.filePath ?? "-")")
            }
            try await repo.uploadPhoto(data: try Data(contentsOf: url), storagePath: op.storagePath)
            // Miniatura: opcional. Si su archivo local no existe se omite (la UI cae a la imagen completa).
            var thumbRegistered: String? = nil
            if let tp = op.thumbnailPath, let tl = op.thumbLocal {
                let turl = PhotoStore.url(for: tl)
                if FileManager.default.fileExists(atPath: turl.path) {
                    try await repo.uploadPhoto(data: try Data(contentsOf: turl), storagePath: tp)
                    thumbRegistered = tp
                }
            }
            // Solo se registra la fila cuando el binario ya está arriba (nunca fila sin archivo).
            try await repo.registerStagePhoto(RepRegisterPhotoRequest(
                repairId: op.repairId, repairStageId: op.stageId, stageCode: op.stageCode,
                storagePath: op.storagePath, thumbnailPath: thumbRegistered ?? (op.thumbLocal == nil ? op.thumbnailPath : nil),
                filename: op.filename, captureOrder: op.captureOrder, capturedAt: op.capturedAt))
            if let tl = op.thumbLocal { PhotoStore.delete(tl) }
            await RepairPendingTracker.shared.remove(key: "\(op.stageId)#\(op.captureOrder)")
        }

        SyncEngine.shared.register(kind: finalizeKind) { item in
            let op: RepairFinalizeOp = try item.decode()
            // No finalizar mientras queden fotos de esta reparación sin sincronizar.
            if await RepairPendingTracker.shared.count(repairId: op.repairId) > 0 {
                throw RepairError("Finalización en espera: hay fotos por sincronizar.")
            }
            try await repo.finalizeRepair(repairId: op.repairId, workOrderId: op.workOrderId)
        }

        SyncEngine.shared.register(kind: stagePatchKind) { item in
            let op: RepairStagePatchOp = try item.decode()
            if let id = op.stageId {
                try await SupabaseClient.shared.sendVoid("PATCH", "rest/v1/repair_stage",
                                                         query: [.init(name: "id", value: "eq.\(id)")], body: op.patch)
            } else if let rid = op.repairId, let codes = op.codes {
                try await RepairRepository.patchGroup(SupabaseClient.shared, repairId: rid, codes: codes, patch: op.patch)
            }
        }
    }

    @MainActor static func enqueueFinalize(repairId: String, workOrderId: String) async {
        await SyncEngine.shared.enqueue(domain: domain, kind: finalizeKind,
                                        payload: RepairFinalizeOp(repairId: repairId, workOrderId: workOrderId))
    }

    @MainActor static func enqueueStagePatch(_ op: RepairStagePatchOp) async {
        await SyncEngine.shared.enqueue(domain: domain, kind: stagePatchKind, payload: op)
    }

    /// Guarda la foto localmente (+ miniatura), la registra como pendiente y la encola. Devuelve la foto pendiente.
    /// Equivale a RepairPhotoCapture.finalizeAndEnqueue de Android.
    @MainActor static func addPhoto(jpeg: Data, repairId: String, stageId: String, stageCode: String,
                                    captureOrder: Int) async throws -> RepairPendingPhoto {
        let ts = Date()
        let ms = Int64(ts.timeIntervalSince1970 * 1000)
        let filename = "\(stageCode)_\(String(format: "%03d", captureOrder))_\(ms).jpg"
        let localName = "repair_\(repairId)_\(filename)"
        try PhotoStore.save(jpeg: jpeg, name: localName)
        var thumbLocal: String? = nil
        var thumbStorage: String? = nil
        if let t = PhotoStore.thumbnail(from: jpeg) {
            let tn = "repair_\(repairId)_thumb_\(filename)"
            if (try? PhotoStore.save(jpeg: t, name: tn)) != nil {
                thumbLocal = tn
                thumbStorage = "repairs/\(repairId)/\(stageCode)/thumb_\(filename)"
            }
        }
        let storagePath = "repairs/\(repairId)/\(stageCode)/\(filename)"
        let pending = RepairPendingPhoto(repairId: repairId, stageId: stageId, stageCode: stageCode,
                                         captureOrder: captureOrder, localFile: localName, thumbLocal: thumbLocal,
                                         storagePath: storagePath, thumbnailPath: thumbStorage, filename: filename)
        // Primero el registro durable, luego la cola (si la app muere entre ambos no se pierde la foto local).
        await RepairPendingTracker.shared.add(pending)
        await SyncEngine.shared.enqueue(
            domain: domain, kind: photoKind,
            payload: RepairPhotoOp(repairId: repairId, stageId: stageId, stageCode: stageCode,
                                   captureOrder: captureOrder, storagePath: storagePath, thumbnailPath: thumbStorage,
                                   thumbLocal: thumbLocal, filename: filename, capturedAt: ISO.string(ts)),
            filePath: localName)
        return pending
    }
}
