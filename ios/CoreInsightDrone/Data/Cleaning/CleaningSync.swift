import Foundation

// MARK: - Diario local de fotos pendientes

/// Foto capturada/importada aún NO sincronizada. Es la fuente de verdad local para:
///  - contador de "fotos por sincronizar" (Android: register_photo ops pendientes),
///  - mostrar fotos optimistas tras reabrir la zona (offline),
///  - retener el "finalizar" hasta que todas las fotos de la campaña estén sincronizadas
///    (Android: getUnsyncedPhotoOpsForCampaign).
struct CleaningLocalPhoto: Codable, Hashable {
    var id: String            // = filename (único)
    var campaignId: String
    var zoneCode: String
    var captureOrder: Int
    var filename: String
    var localFile: String
    var localThumb: String?
    var storagePath: String
    var thumbnailPath: String?
    var capturedAt: String
}

/// Lectura-modificación-escritura serializada sobre el cache JSON de LocalStore.
actor CleaningJournal {
    static let shared = CleaningJournal()
    private let key = "cleaning.journal"

    private func load() async -> [CleaningLocalPhoto] {
        (await LocalStore.shared.cacheGet(key, as: [CleaningLocalPhoto].self)) ?? []
    }

    func add(_ p: CleaningLocalPhoto) async {
        var all = await load()
        all.removeAll { $0.id == p.id }
        all.append(p)
        await LocalStore.shared.cachePut(key, all)
    }

    func remove(id: String) async {
        var all = await load()
        all.removeAll { $0.id == id }
        await LocalStore.shared.cachePut(key, all)
    }

    func unsynced(campaignId: String? = nil) async -> [CleaningLocalPhoto] {
        let all = await load()
        guard let campaignId else { return all }
        return all.filter { $0.campaignId == campaignId }
    }

    func unsyncedCount() async -> Int { await load().count }
}

// MARK: - Cola offline (equivale a CleaningUploadManager + CleaningSyncWorker)

struct CleaningPhotoOp: Codable {
    var photoId: String
    var campaignId: String
    var zoneCode: String
    var captureOrder: Int
    var storagePath: String
    var thumbnailPath: String?
    var thumbnailFile: String?
    var filename: String
    var capturedAt: String?
}

struct CleaningFinalizeOp: Codable { var campaignId: String }

enum CleaningSync {
    static let bucket = "inspection-photos"
    static let photoKind = "cleaning.photo"
    static let finalizeKind = "cleaning.finalize"

    /// Registra los handlers en SyncEngine (se llama al arrancar la app).
    @MainActor
    static func register() {
        SyncEngine.shared.register(kind: photoKind) { item in
            let op: CleaningPhotoOp = try item.decode()
            try await process(photo: op, mainFile: item.filePath)
        }
        SyncEngine.shared.register(kind: finalizeKind) { item in
            let op: CleaningFinalizeOp = try item.decode()
            try await process(finalize: op)
        }
    }

    /// Una operación = subir foto + miniatura + registrar fila. Idempotente.
    private static func process(photo op: CleaningPhotoOp, mainFile: String?) async throws {
        guard let mainFile, let data = try? Data(contentsOf: PhotoStore.url(for: mainFile)), !data.isEmpty else {
            // Nunca se completa una foto sin su binario: es un error, no un éxito.
            throw CleaningError.message("Archivo local de la foto no encontrado: \(mainFile ?? "-")")
        }
        try await CleaningRepository.uploadPhoto(data: data, storagePath: op.storagePath)

        // Miniatura opcional: si falta el archivo se omite sin bloquear.
        var thumbPath = op.thumbnailPath
        if let tp = op.thumbnailPath, let tf = op.thumbnailFile,
           let tdata = try? Data(contentsOf: PhotoStore.url(for: tf)), !tdata.isEmpty {
            try await CleaningRepository.uploadPhoto(data: tdata, storagePath: tp)
        } else {
            thumbPath = nil
        }

        try await CleaningRepository.registerZonePhoto(
            campaignId: op.campaignId, zoneCode: op.zoneCode, storagePath: op.storagePath,
            thumbnailPath: thumbPath, filename: op.filename, captureOrder: op.captureOrder,
            capturedAt: op.capturedAt)

        await CleaningJournal.shared.remove(id: op.photoId)
        if let tf = op.thumbnailFile { PhotoStore.delete(tf) }
    }

    /// El finalize espera a que TODAS las fotos de la campaña estén sincronizadas.
    private static func process(finalize op: CleaningFinalizeOp) async throws {
        let remaining = await CleaningJournal.shared.unsynced(campaignId: op.campaignId).count
        if remaining > 0 { throw CleaningError.message("Esperando \(remaining) foto(s) por sincronizar antes de finalizar") }
        try await CleaningRepository.finalizeCleaning(campaignId: op.campaignId)
    }

    // MARK: API de encolado

    /// Guarda la foto localmente (+ miniatura), la anota en el diario y la encola.
    /// Devuelve la foto optimista lista para mostrar.
    @MainActor
    static func enqueuePhoto(jpeg: Data, campaignId: String, zoneCode: String, captureOrder: Int) async throws -> CleaningPhotoItem {
        let now = Date()
        let capturedAt = ISO.string(now)
        let ms = Int64(now.timeIntervalSince1970 * 1000)
        let filename = "\(zoneCode)_\(String(format: "%03d", captureOrder))_\(ms).jpg"
        let localName = "cleaning_\(campaignId)_\(filename)"
        let thumbName = "cleaning_thumb_\(campaignId)_\(filename)"

        // Trabajo pesado (escritura + miniatura) fuera del hilo principal.
        let thumbSaved: Bool = try await Task.detached(priority: .userInitiated) {
            try PhotoStore.save(jpeg: jpeg, name: localName)
            guard let t = PhotoStore.thumbnail(from: jpeg) else { return false }
            return (try? PhotoStore.save(jpeg: t, name: thumbName)) != nil
        }.value

        let storagePath = "cleaning/\(campaignId)/\(zoneCode)/\(filename)"
        let thumbStorage = thumbSaved ? "cleaning/\(campaignId)/\(zoneCode)/thumb_\(filename)" : nil

        await CleaningJournal.shared.add(CleaningLocalPhoto(
            id: filename, campaignId: campaignId, zoneCode: zoneCode, captureOrder: captureOrder,
            filename: filename, localFile: localName, localThumb: thumbSaved ? thumbName : nil,
            storagePath: storagePath, thumbnailPath: thumbStorage, capturedAt: capturedAt))

        await SyncEngine.shared.enqueue(
            domain: "cleaning", kind: photoKind,
            payload: CleaningPhotoOp(photoId: filename, campaignId: campaignId, zoneCode: zoneCode,
                                     captureOrder: captureOrder, storagePath: storagePath,
                                     thumbnailPath: thumbStorage, thumbnailFile: thumbSaved ? thumbName : nil,
                                     filename: filename, capturedAt: capturedAt),
            filePath: localName)

        return CleaningPhotoItem(
            id: "\(CleaningPhotoItem.localPrefix)\(zoneCode)#\(captureOrder)",
            storagePath: storagePath, thumbnailPath: thumbStorage,
            localFile: localName, localThumb: thumbSaved ? thumbName : nil,
            filename: filename, captureOrder: captureOrder)
    }

    /// Encola el cierre de la limpieza (seguro offline).
    @MainActor
    static func enqueueFinalize(campaignId: String) async {
        await SyncEngine.shared.enqueue(domain: "cleaning", kind: finalizeKind,
                                        payload: CleaningFinalizeOp(campaignId: campaignId))
    }
}

enum CleaningError: LocalizedError {
    case message(String)
    var errorDescription: String? { if case .message(let m) = self { return m } else { return nil } }
}
