import SwiftUI
import Combine

@MainActor
final class HoistDetailViewModel: ObservableObject {
    let campaignId: String
    let turbineName: String

    @Published var isLoading = false
    @Published var isCapturing = false
    @Published var isFinalizing = false
    @Published var finalized = false
    @Published var finalizedOffline = false
    @Published var hoist: HoistCert?
    @Published var currentItemIndex = 0
    @Published private(set) var pendingSync = 0
    @Published private(set) var isSyncing = false
    @Published var itemPhotos: [HoistCertPhoto] = []
    @Published var photosLoading = false
    @Published var thumbStripVisible = true
    @Published var measurementDraft = ""
    @Published var toast: String?

    private var bag = Set<AnyCancellable>()
    private var started = false
    private var inFlight = 0
    private var photosTask: Task<Void, Never>?
    private var measurementTask: Task<Void, Never>?

    init(campaignId: String, turbineName: String) {
        self.campaignId = campaignId
        self.turbineName = turbineName
        HoistSyncTracker.shared.$outstanding
            .map { $0.values.filter { $0.kind == HoistOpKind.photo }.count }
            .removeDuplicates()
            .sink { [weak self] count in
                guard let self else { return }
                let prev = self.pendingSync
                self.pendingSync = count
                if count < prev { self.refreshCounts() }
            }
            .store(in: &bag)
        SyncEngine.shared.$isSyncing
            .removeDuplicates()
            .sink { [weak self] in self?.isSyncing = $0 }
            .store(in: &bag)
    }

    // MARK: Derivados

    var items: [HoistCertItem] { hoist?.items ?? [] }
    var currentItem: HoistCertItem? { items.indices.contains(currentItemIndex) ? items[currentItemIndex] : nil }
    var isFirstItem: Bool { currentItemIndex <= (items.firstIndex { $0.capturable } ?? 0) }
    var isLastItem: Bool { hoist != nil && currentItemIndex >= (items.lastIndex { $0.capturable } ?? 0) }
    /// Certificación ya finalizada: solo revisión.
    var isReadOnly: Bool { hoist?.status == .done }
    var syncInProgress: Bool { pendingSync > 0 }
    var canCapture: Bool { !isCapturing && !finalized && !isReadOnly && currentItem?.itemType == .photo }

    // MARK: Carga

    func start() async {
        guard !started else { return }
        started = true
        await HoistSyncTracker.shared.ensureLoaded()
        SyncEngine.shared.kick()
        await loadHoist()
    }

    private func loadHoist() async {
        isLoading = true
        do {
            let h = try await HoistRepository.cert(campaignId: campaignId)
            // Aterriza en el primer ítem capturable (salta cabeceras de paso/subgrupo).
            let first = max(h.items.firstIndex { $0.capturable } ?? 0, 0)
            hoist = h
            currentItemIndex = first
            measurementDraft = h.items.indices.contains(first) ? (h.items[first].measurementValue ?? "") : ""
            isLoading = false
            if h.items.indices.contains(first) { loadItemPhotos(h.items[first].itemCode) }
        } catch {
            isLoading = false
            toast = error.localizedDescription
        }
    }

    /// Relee la certificación para refrescar conteos/estado. Un contador de fotos NUNCA baja (maxOf):
    /// el conteo de BD puede ir rezagado respecto al bump optimista.
    private func refreshCounts() {
        Task {
            if let fresh = try? await HoistRepository.cert(campaignId: campaignId), var current = hoist {
                current.items = current.items.map { item in
                    guard let f = fresh.items.first(where: { $0.itemCode == item.itemCode }) else { return item }
                    var m = item
                    m.photoCount = max(item.photoCount, f.photoCount)
                    m.passed = f.passed ?? item.passed
                    m.measurementValue = f.measurementValue ?? item.measurementValue
                    return m
                }
                hoist = current
            }
            if let code = currentItem?.itemCode { loadItemPhotos(code, preserveLocal: true) }
        }
    }

    // MARK: Navegación entre ítems (salta cabeceras)

    func goToItem(_ requested: Int) {
        guard hoist != nil, !items.isEmpty else { return }
        let forward = requested >= currentItemIndex
        var index = requested
        while items.indices.contains(index) && !items[index].capturable { index += forward ? 1 : -1 }
        guard items.indices.contains(index) else { return }

        flushMeasurementDraft()   // guarda el borrador antes de salir del ítem actual

        let item = items[index]
        let same = index == currentItemIndex
        currentItemIndex = index
        thumbStripVisible = same ? !thumbStripVisible : true
        measurementDraft = item.measurementValue ?? ""
        loadItemPhotos(item.itemCode)
    }

    func nextItem() { goToItem(currentItemIndex + 1) }
    func previousItem() { goToItem(currentItemIndex - 1) }

    private func loadItemPhotos(_ itemCode: String, preserveLocal: Bool = false) {
        let kept = preserveLocal ? itemPhotos.filter { $0.isLocal } : []
        itemPhotos = kept
        photosLoading = true
        photosTask?.cancel()
        photosTask = Task {
            let remote = try? await HoistRepository.itemPhotos(campaignId: campaignId, itemCode: itemCode)
            guard !Task.isCancelled, currentItem?.itemCode == itemCode else { return }
            if let remote {
                let orders = Set(remote.map(\.captureOrder))
                itemPhotos = remote + kept.filter { !orders.contains($0.captureOrder) }
            } else {
                itemPhotos = kept
            }
            photosLoading = false
        }
    }

    // MARK: CHECK

    func setCheckPassed(_ passed: Bool) {
        guard !isReadOnly, let item = currentItem, item.itemType == .check else { return }
        applyItemState(item, passed: passed, measurementValue: nil)
    }

    // MARK: MEASUREMENT (auto-guardado con debounce de 700 ms)

    func updateMeasurementDraft(_ text: String) {
        guard !isReadOnly else { return }
        measurementDraft = text
        measurementTask?.cancel()
        measurementTask = Task {
            try? await Task.sleep(nanoseconds: 700_000_000)
            guard !Task.isCancelled else { return }
            persistMeasurementDraft()
        }
    }

    private func flushMeasurementDraft() {
        measurementTask?.cancel()
        persistMeasurementDraft()
    }

    private func persistMeasurementDraft() {
        guard !isReadOnly, let item = currentItem, item.itemType == .measurement else { return }
        let value = measurementDraft.trimmingCharacters(in: .whitespaces)
        if value == (item.measurementValue ?? "").trimmingCharacters(in: .whitespaces) { return }
        applyItemState(item, passed: nil, measurementValue: value.isEmpty ? nil : value)
    }

    /// Actualiza el ítem de forma optimista, promueve la campaña y encola el upsert (offline-first).
    private func applyItemState(_ item: HoistCertItem, passed: Bool?, measurementValue: String?) {
        guard var h = hoist else { return }
        h.items = h.items.map { it in
            guard it.itemCode == item.itemCode else { return it }
            var m = it
            if item.itemType == .check { m.passed = passed }
            if item.itemType == .measurement { m.measurementValue = measurementValue }
            return m
        }
        hoist = h
        let snapshot = h
        let campaignId = campaignId
        Task {
            // Encolar primero: el finalize se retiene mientras haya ops de la campaña sin sincronizar.
            await HoistSync.enqueueItemState(
                campaignId: campaignId, itemCode: item.itemCode, itemType: item.itemType.rawValue,
                passed: item.itemType == .check ? passed : nil,
                measurementValue: item.itemType == .measurement ? measurementValue : nil,
                measurementUnit: item.itemType == .measurement ? item.measurementUnit : nil)
            await HoistRepository.saveCache(snapshot)
            await HoistRepository.markInProgress(campaignId: campaignId)
        }
    }

    // MARK: Fotos (captura / importación)

    /// Recibe un JPEG (cámara o fototeca): lo guarda local, lo muestra al instante y lo encola.
    func addPhoto(_ jpeg: Data) {
        guard !isReadOnly, var h = hoist, let item = currentItem, item.capturable else { return }
        // Orden y bump optimista son síncronos: capturas rápidas seguidas no repiten orden.
        let order = item.photoCount + 1
        let local: HoistSync.LocalPhoto
        do {
            local = try HoistSync.savePhotoLocally(jpeg: jpeg, campaignId: campaignId, itemCode: item.itemCode, order: order)
        } catch {
            toast = "No se pudo guardar la foto: \(error.localizedDescription)"
            return
        }
        h.items = h.items.map { it in
            guard it.itemCode == item.itemCode else { return it }
            var m = it; m.photoCount += 1; return m
        }
        hoist = h
        itemPhotos.append(HoistCertPhoto(id: "\(HoistConst.localPhotoPrefix)\(item.itemCode)#\(order)",
                                         storagePath: nil, thumbnailPath: nil, localFile: local.localFile,
                                         filename: local.filename, captureOrder: order))
        thumbStripVisible = true

        let snapshot = h
        let campaignId = campaignId
        inFlight += 1
        isCapturing = true
        Task {
            await HoistSync.enqueuePhoto(local, jpeg: jpeg, campaignId: campaignId, itemCode: item.itemCode, order: order)
            await HoistRepository.saveCache(snapshot)
            await HoistRepository.markInProgress(campaignId: campaignId)
            inFlight -= 1
            isCapturing = inFlight > 0
        }
    }

    func deleteItemPhoto(_ photo: HoistCertPhoto) {
        guard !isReadOnly, let item = currentItem else { return }
        if syncInProgress {
            toast = "Espera a que terminen de sincronizar las fotos antes de eliminar."
            return
        }
        Task {
            do {
                try await HoistRepository.deletePhoto(id: photo.id)
                if var h = hoist {
                    h.items = h.items.map { it in
                        guard it.itemCode == item.itemCode else { return it }
                        var m = it; m.photoCount = max(it.photoCount - 1, 0); return m
                    }
                    hoist = h
                    await HoistRepository.saveCache(h)
                }
                itemPhotos.removeAll { $0.id == photo.id }
                loadItemPhotos(item.itemCode)
            } catch {
                toast = "No se pudo eliminar la foto: \(error.localizedDescription)"
            }
        }
    }

    // MARK: Finalizar

    func finalizeHoist() {
        guard !isReadOnly else { return }
        flushMeasurementDraft()
        // Toda HOJA debe estar completa (regla según el tipo).
        let incomplete = items.filter { $0.capturable && !$0.isComplete }
        if !incomplete.isEmpty {
            toast = "Faltan ítems por completar: " + incomplete.map(\.itemLabel).joined(separator: ", ")
            return
        }
        Task {
            isFinalizing = true
            await HoistSync.enqueueFinalize(campaignId: campaignId)
            let online = NetworkMonitor.shared.isOnline
            isFinalizing = false
            finalizedOffline = !online || pendingSync > 0
            finalized = true
            toast = finalizedOffline
                ? "Certificación finalizada. Se sincronizará al recuperar conexión."
                : "Certificación finalizada"
        }
    }
}
