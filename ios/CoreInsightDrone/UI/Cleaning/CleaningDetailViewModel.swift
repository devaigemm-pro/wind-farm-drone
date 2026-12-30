import SwiftUI
import Combine

/// Detalle de una campaña de limpieza: zonas, captura/importación por zona, revisión y cierre.
@MainActor
final class CleaningDetailViewModel: ObservableObject {
    let campaignId: String
    let turbineName: String

    @Published var cleaning: CleaningDetail?
    @Published var isLoading = false
    @Published var capturingCount = 0
    @Published var isFinalizing = false
    @Published var finalized = false
    @Published var finalizedOffline = false
    @Published var currentZoneIndex = 0
    @Published var pendingSync = 0
    @Published var isSyncing = false
    @Published var zonePhotos: [CleaningPhotoItem] = []
    @Published var photosLoading = false
    @Published var thumbStripVisible = true
    @Published var error: String?

    private var bag = Set<AnyCancellable>()
    private var photosTask: Task<Void, Never>?

    init(campaignId: String, turbineName: String) {
        self.campaignId = campaignId
        self.turbineName = turbineName
        SyncEngine.shared.$pendingByDomain
            .sink { [weak self] _ in Task { @MainActor [weak self] in await self?.onQueueChanged() } }
            .store(in: &bag)
        SyncEngine.shared.$isSyncing
            .sink { [weak self] s in Task { @MainActor [weak self] in self?.isSyncing = s } }
            .store(in: &bag)
        Task { await loadCleaning() }
        SyncEngine.shared.kick()
    }

    // MARK: Derivados (equivalen a CleaningDetailUiState)

    var visibleZones: [CleaningZone] { cleaning?.zones ?? [] }
    var currentZone: CleaningZone? { visibleZones.indices.contains(currentZoneIndex) ? visibleZones[currentZoneIndex] : nil }
    var isCapturing: Bool { capturingCount > 0 }
    var isFirstZone: Bool { currentZoneIndex <= (visibleZones.firstIndex { $0.capturable } ?? 0) }
    var isLastZone: Bool {
        guard cleaning != nil, let last = visibleZones.lastIndex(where: { $0.capturable }) else { return false }
        return currentZoneIndex >= last
    }
    /// Modo solo lectura: la limpieza ya está finalizada (se puede revisar, no editar).
    var isReadOnly: Bool { cleaning?.status == .done }
    var syncInProgress: Bool { pendingSync > 0 }
    var capturableTotal: Int { visibleZones.filter(\.capturable).count }
    var capturablePosition: Int { visibleZones.prefix(currentZoneIndex + 1).filter(\.capturable).count }
    var canCapture: Bool { !isCapturing && !finalized && !isReadOnly && (currentZone?.capturable ?? false) }

    // MARK: Sincronización

    private var lastPending = 0
    private func onQueueChanged() async {
        let count = await CleaningJournal.shared.unsyncedCount()
        let prev = lastPending
        lastPending = count
        pendingSync = count
        if count < prev || (count == 0 && prev > 0) { await refreshZoneCounts() }
    }

    /// Relee la limpieza para actualizar los conteos por zona sin dejar que el badge BAJE
    /// (el conteo remoto puede ir rezagado respecto al bump optimista local).
    private func refreshZoneCounts() async {
        if let fresh = try? await CleaningRepository.getCleaning(campaignId: campaignId), var current = cleaning {
            current.zones = current.zones.map { zone in
                guard let f = fresh.zones.first(where: { $0.zoneCode == zone.zoneCode }) else { return zone }
                var z = zone
                z.photoCount = max(zone.photoCount, f.photoCount)
                z.status = f.status
                return z
            }
            cleaning = current
        }
        if let z = currentZone { loadZonePhotos(z.zoneCode) }
    }

    // MARK: Carga

    private func loadCleaning() async {
        isLoading = true
        pendingSync = await CleaningJournal.shared.unsyncedCount()
        lastPending = pendingSync
        do {
            let c = try await CleaningRepository.getCleaning(campaignId: campaignId)
            // Aterriza en la primera zona capturable (salta encabezados contenedores).
            let first = max(0, c.zones.firstIndex { $0.capturable } ?? 0)
            cleaning = c
            currentZoneIndex = first
            isLoading = false
            if let z = c.zones.indices.contains(first) ? c.zones[first] : nil { loadZonePhotos(z.zoneCode) }
        } catch {
            isLoading = false
            self.error = error.localizedDescription
        }
    }

    // MARK: Navegación entre zonas (salta encabezados)

    func goToZone(_ requested: Int) {
        guard cleaning != nil else { return }
        let visible = visibleZones
        guard !visible.isEmpty else { return }
        let forward = requested >= currentZoneIndex
        var index = requested
        while visible.indices.contains(index) && !visible[index].capturable { index += forward ? 1 : -1 }
        guard visible.indices.contains(index) else { return }
        let same = index == currentZoneIndex
        currentZoneIndex = index
        thumbStripVisible = same ? !thumbStripVisible : true
        loadZonePhotos(visible[index].zoneCode)
    }
    func nextZone() { goToZone(currentZoneIndex + 1) }
    func previousZone() { goToZone(currentZoneIndex - 1) }

    // MARK: Fotos de la zona

    private func localPhotos(_ zoneCode: String) async -> [CleaningPhotoItem] {
        await CleaningJournal.shared.unsynced(campaignId: campaignId)
            .filter { $0.zoneCode == zoneCode }
            .sorted { $0.captureOrder < $1.captureOrder }
            .map {
                CleaningPhotoItem(id: "\(CleaningPhotoItem.localPrefix)\($0.zoneCode)#\($0.captureOrder)",
                                  storagePath: $0.storagePath, thumbnailPath: $0.thumbnailPath,
                                  localFile: $0.localFile, localThumb: $0.localThumb,
                                  filename: $0.filename, captureOrder: $0.captureOrder)
            }
    }

    /// Muestra primero las fotos locales pendientes y luego mezcla las remotas.
    private func loadZonePhotos(_ zoneCode: String) {
        photosTask?.cancel()
        photosLoading = true
        photosTask = Task { [weak self] in
            guard let self else { return }
            let firstLocal = await self.localPhotos(zoneCode)
            if Task.isCancelled { return }
            self.zonePhotos = firstLocal
            let remote = (try? await CleaningRepository.getZonePhotos(campaignId: self.campaignId, zoneCode: zoneCode)) ?? []
            if Task.isCancelled { return }
            let local = await self.localPhotos(zoneCode)
            let remoteNames = Set(remote.compactMap(\.filename))
            self.zonePhotos = remote + local.filter { !remoteNames.contains($0.filename ?? "") }
            self.photosLoading = false
        }
    }

    func deleteZonePhoto(_ photo: CleaningPhotoItem) {
        guard !isReadOnly, let zone = currentZone else { return }
        if syncInProgress || photo.isLocal {
            error = "Espera a que terminen de sincronizar las fotos antes de eliminar."
            return
        }
        Task {
            do {
                try await CleaningRepository.deleteZonePhoto(photoId: photo.id)
                if var c = cleaning {
                    c.zones = c.zones.map { z in
                        var z = z
                        if z.zoneCode == zone.zoneCode { z.photoCount = max(0, z.photoCount - 1) }
                        return z
                    }
                    cleaning = c
                }
                zonePhotos.removeAll { $0.id == photo.id }
                loadZonePhotos(zone.zoneCode)
            } catch {
                self.error = "No se pudo eliminar la foto: \(error.localizedDescription)"
            }
        }
    }

    // MARK: Captura / importación

    /// Guarda la foto local, la encola y la muestra de inmediato (offline-first).
    func addPhoto(_ jpeg: Data) {
        guard !isReadOnly, let zone = currentZone, zone.capturable else { return }
        // El orden y el badge se reservan de forma síncrona para que varias capturas seguidas no choquen.
        let order = zone.photoCount + 1
        bumpCount(zone.zoneCode, by: 1, status: .inProgress)
        capturingCount += 1
        let campaignId = self.campaignId
        Task {
            defer { capturingCount -= 1 }
            do {
                let item = try await CleaningSync.enqueuePhoto(jpeg: jpeg, campaignId: campaignId,
                                                               zoneCode: zone.zoneCode, captureOrder: order)
                // La primera captura promueve open → in_progress (best-effort).
                await CleaningRepository.markInProgress(campaignId: campaignId)
                if currentZone?.zoneCode == zone.zoneCode {
                    if !zonePhotos.contains(where: { $0.filename == item.filename }) { zonePhotos.append(item) }
                    thumbStripVisible = true
                }
            } catch {
                bumpCount(zone.zoneCode, by: -1, status: nil)
                self.error = error.localizedDescription
            }
        }
    }

    func importFailed(_ message: String) { error = message }

    private func bumpCount(_ code: String, by delta: Int, status: CleaningZoneStatus?) {
        guard var c = cleaning else { return }
        c.zones = c.zones.map { z in
            guard z.zoneCode == code else { return z }
            var z = z
            z.photoCount = max(0, z.photoCount + delta)
            if let status { z.status = status }
            return z
        }
        cleaning = c
    }

    // MARK: Finalizar

    func finalizeCleaning() {
        guard !isReadOnly else { return }
        // Cada zona capturable necesita al menos una foto.
        let missing = visibleZones.filter { $0.capturable && $0.photoCount == 0 }
        if !missing.isEmpty {
            error = "Faltan fotos en: " + missing.map(\.zoneLabel).joined(separator: ", ")
            return
        }
        Task {
            isFinalizing = true
            // Offline-first: la operación corre solo cuando todas las fotos de la campaña se sincronizaron.
            await CleaningSync.enqueueFinalize(campaignId: campaignId)
            let online = NetworkMonitor.shared.isOnline
            isFinalizing = false
            finalizedOffline = !online || pendingSync > 0
            finalized = true
        }
    }

    func clearError() { error = nil }
}
