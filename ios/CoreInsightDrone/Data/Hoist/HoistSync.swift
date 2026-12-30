import Foundation
import Combine

// MARK: - Payloads de la cola (SyncEngine, domain = "hoist")

enum HoistOpKind {
    static let photo = "hoist.photo"        // subir foto + miniatura + registrar fila hoist_cert_photo
    static let item = "hoist.item"          // upsert de estado tipado (check / medición)
    static let finalize = "hoist.finalize"  // RPC set_field_campaign_status → hoist_done
}

struct HoistPhotoOp: Codable {
    let opId: String
    let campaignId: String
    let itemCode: String
    let captureOrder: Int
    let storagePath: String
    let thumbStoragePath: String?
    let thumbFile: String?          // relativo a PhotoStore.directory
    let filename: String
    let capturedAt: String?
}

struct HoistItemOp: Codable {
    let opId: String
    let campaignId: String
    let itemCode: String
    let itemType: String
    let passed: Bool?
    let measurementValue: String?
    let measurementUnit: String?
}

struct HoistFinalizeOp: Codable {
    let opId: String
    let campaignId: String
}

// MARK: - Seguimiento de operaciones pendientes

/// Lleva la cuenta (persistida) de operaciones pendientes por campaña. Sirve para:
///  - contar FOTOS por sincronizar (Android: un register_photo por foto),
///  - retener el finalize hasta que todas las ops de la campaña hayan sincronizado.
/// Es idempotente por opId (reintentar un handler no desajusta la cuenta).
@MainActor
final class HoistSyncTracker: ObservableObject {
    static let shared = HoistSyncTracker()
    struct Entry: Codable, Equatable { var campaignId: String; var kind: String }

    @Published private(set) var outstanding: [String: Entry] = [:]
    private var loaded = false
    private let key = "hoist.outstanding"

    var pendingPhotos: Int { outstanding.values.filter { $0.kind == HoistOpKind.photo }.count }

    func ensureLoaded() async {
        guard !loaded else { return }
        loaded = true
        let saved: [String: Entry] = await LocalStore.shared.cacheGet(key) ?? [:]
        // Lo que ya se agregó en memoria mientras cargaba tiene prioridad.
        outstanding = saved.merging(outstanding) { _, mem in mem }
    }

    func add(_ opId: String, campaignId: String, kind: String) async {
        await ensureLoaded()
        outstanding[opId] = Entry(campaignId: campaignId, kind: kind)
        await persist()
    }

    func remove(_ opId: String) async {
        await ensureLoaded()
        guard outstanding.removeValue(forKey: opId) != nil else { return }
        await persist()
    }

    /// ¿Queda alguna op (distinta de `opId`) de esta campaña sin sincronizar?
    func hasOtherOps(campaignId: String, except opId: String) async -> Bool {
        await ensureLoaded()
        return outstanding.contains { $0.key != opId && $0.value.campaignId == campaignId && $0.value.kind != HoistOpKind.finalize }
    }

    /// Si el motor no tiene nada en cola, cualquier resto del tracker es huérfano (p. ej. cola vaciada al cerrar sesión).
    func reconcile() async {
        await ensureLoaded()
        await SyncEngine.shared.refreshCounts()
        if SyncEngine.shared.pending(HoistConst.domain) == 0, !outstanding.isEmpty {
            outstanding = [:]
            await persist()
        }
    }

    private func persist() async { await LocalStore.shared.cachePut(key, outstanding) }
}

// MARK: - Encolado + handlers

enum HoistSync {
    /// Registra los handlers de la cola (se llama desde HoistModule.register()).
    @MainActor
    static func registerHandlers() {
        let engine = SyncEngine.shared
        engine.register(kind: HoistOpKind.photo) { item in try await handlePhoto(item) }
        engine.register(kind: HoistOpKind.item) { item in try await handleItem(item) }
        engine.register(kind: HoistOpKind.finalize) { item in try await handleFinalize(item) }
    }

    // MARK: Encolar (offline-first)

    struct LocalPhoto { let localFile: String; let filename: String; let storagePath: String; let capturedAt: String }

    /// Paso síncrono: escribe el JPEG localmente para mostrarlo de inmediato.
    @MainActor
    static func savePhotoLocally(jpeg: Data, campaignId: String, itemCode: String, order: Int) throws -> LocalPhoto {
        let ms = Int(Date().timeIntervalSince1970 * 1000)
        let filename = "\(itemCode)_\(String(format: "%03d", order))_\(ms).jpg"
        let local = try PhotoStore.save(jpeg: jpeg, name: "hoist_\(campaignId)_\(filename)")
        // Contrato web: hoist/{campaign_id}/{item_code}/{filename}
        return LocalPhoto(localFile: local, filename: filename,
                          storagePath: "hoist/\(campaignId)/\(itemCode)/\(filename)", capturedAt: ISO.string())
    }

    /// Genera la miniatura (best-effort) y encola subida + registro.
    @MainActor
    static func enqueuePhoto(_ p: LocalPhoto, jpeg: Data, campaignId: String, itemCode: String, order: Int) async {
        let thumbData = await Task.detached { PhotoStore.thumbnail(from: jpeg) }.value
        var thumbFile: String?
        var thumbStorage: String?
        if let thumbData, let saved = try? PhotoStore.save(jpeg: thumbData, name: "hoist_thumb_\(campaignId)_\(p.filename)") {
            thumbFile = saved
            thumbStorage = "hoist/\(campaignId)/\(itemCode)/thumb_\(p.filename)"
        }
        let op = HoistPhotoOp(opId: UUID().uuidString, campaignId: campaignId, itemCode: itemCode, captureOrder: order,
                              storagePath: p.storagePath, thumbStoragePath: thumbStorage, thumbFile: thumbFile,
                              filename: p.filename, capturedAt: p.capturedAt)
        await HoistSyncTracker.shared.add(op.opId, campaignId: campaignId, kind: HoistOpKind.photo)
        await SyncEngine.shared.enqueue(domain: HoistConst.domain, kind: HoistOpKind.photo, payload: op, filePath: p.localFile)
    }

    /// Estado tipado (check / medición) offline-first.
    @MainActor
    static func enqueueItemState(campaignId: String, itemCode: String, itemType: String,
                                 passed: Bool?, measurementValue: String?, measurementUnit: String?) async {
        let op = HoistItemOp(opId: UUID().uuidString, campaignId: campaignId, itemCode: itemCode, itemType: itemType,
                             passed: passed, measurementValue: measurementValue, measurementUnit: measurementUnit)
        await HoistSyncTracker.shared.add(op.opId, campaignId: campaignId, kind: HoistOpKind.item)
        await SyncEngine.shared.enqueue(domain: HoistConst.domain, kind: HoistOpKind.item, payload: op)
    }

    /// Se procesa solo cuando todas las ops de la campaña ya sincronizaron. Seguro offline.
    @MainActor
    static func enqueueFinalize(campaignId: String) async {
        let op = HoistFinalizeOp(opId: UUID().uuidString, campaignId: campaignId)
        await HoistSyncTracker.shared.add(op.opId, campaignId: campaignId, kind: HoistOpKind.finalize)
        await SyncEngine.shared.enqueue(domain: HoistConst.domain, kind: HoistOpKind.finalize, payload: op)
    }

    // MARK: Handlers (idempotentes)

    private static func handlePhoto(_ item: QueueItem) async throws {
        let op: HoistPhotoOp = try item.decode()
        // Si la fila ya existe (registro previo exitoso cuyo `complete` no llegó a correr) no hay nada que hacer.
        let fileURL = item.fileURL
        let haveFile = fileURL.map { FileManager.default.fileExists(atPath: $0.path) } ?? false
        if !haveFile {
            if try await HoistAPI.photoRowExists(campaignId: op.campaignId, storagePath: op.storagePath) {
                await finish(op)
                return
            }
            // Nunca completar sin binario: una foto sin archivo es un error, no un éxito.
            throw NSError(domain: "Hoist", code: 2, userInfo: [NSLocalizedDescriptionKey:
                "Local photo file missing: \(item.filePath ?? "-")"])
        }
        try await HoistAPI.upload(fileURL: fileURL!, storagePath: op.storagePath)

        // La miniatura es opcional: si su archivo ya no está (subida previa), se asume subida.
        if let tf = op.thumbFile, let ts = op.thumbStoragePath {
            let turl = PhotoStore.url(for: tf)
            if FileManager.default.fileExists(atPath: turl.path) {
                try await HoistAPI.upload(fileURL: turl, storagePath: ts)
            }
        }

        if try await !HoistAPI.photoRowExists(campaignId: op.campaignId, storagePath: op.storagePath) {
            // Vincula la foto a su ítem tipado (hoist_item_id, FK nullable): best-effort.
            let itemId = try? await HoistAPI.itemId(campaignId: op.campaignId, itemCode: op.itemCode)
            try await HoistAPI.registerPhoto(HoistRegisterPhotoBody(
                campaignId: op.campaignId, hoistItemId: itemId ?? nil, itemCode: op.itemCode,
                storagePath: op.storagePath, thumbnailPath: op.thumbStoragePath, filename: op.filename,
                captureOrder: op.captureOrder, capturedAt: op.capturedAt))
        }
        await finish(op)
    }

    private static func finish(_ op: HoistPhotoOp) async {
        if let tf = op.thumbFile { PhotoStore.delete(tf) }
        await HoistSyncTracker.shared.remove(op.opId)
    }

    private static func handleItem(_ item: QueueItem) async throws {
        let op: HoistItemOp = try item.decode()
        try await HoistAPI.upsertItem(HoistUpsertItemBody(
            campaignId: op.campaignId, itemCode: op.itemCode, itemType: op.itemType, passed: op.passed,
            measurementValue: op.measurementValue, measurementUnit: op.measurementUnit))
        await HoistSyncTracker.shared.remove(op.opId)
    }

    private static func handleFinalize(_ item: QueueItem) async throws {
        let op: HoistFinalizeOp = try item.decode()
        // Retener hasta que cada op de foto/ítem de la campaña haya sincronizado.
        if await HoistSyncTracker.shared.hasOtherOps(campaignId: op.campaignId, except: op.opId) {
            throw NSError(domain: "Hoist", code: 3, userInfo: [NSLocalizedDescriptionKey:
                "Esperando a que terminen de sincronizar las fotos y datos de la certificación"])
        }
        try await HoistRepository.finalize(campaignId: op.campaignId)
        await HoistSyncTracker.shared.remove(op.opId)
    }
}
