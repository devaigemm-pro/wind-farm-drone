import Foundation
import Combine

/// Port de RepairDetailViewModel.kt. Detalle de una reparación: etapas, fotos, Z1/Z2, nota, finalizar.
@MainActor
final class RepairDetailViewModel: ObservableObject {
    let repairId: String
    let workOrderId: String
    let defectName: String
    let defectSide: String?

    @Published var isLoading = false
    @Published var isCapturing = false
    @Published var isFinalizing = false
    @Published var finalized = false
    @Published var finalizedOffline = false
    @Published var repair: Repair?
    @Published var currentStageIndex = 0
    @Published var noteDraft = ""
    @Published var z1Draft = ""
    @Published var z2Draft = ""
    @Published var pendingSync = 0
    @Published var isSyncing = false
    @Published var stagePhotos: [RepairPhoto] = []
    @Published var photosLoading = false
    @Published var thumbStripVisible = true
    @Published var error: String?

    private let repo = RepairRepository.shared
    private let tracker = RepairPendingTracker.shared
    private var started = false
    private var bag = Set<AnyCancellable>()
    private var zAutoSaveJob: Task<Void, Never>?
    private var noteAutoSaveJob: Task<Void, Never>?
    private var photoChain: Task<Void, Never>?

    init(repairId: String, workOrderId: String, defectName: String, defectSide: String?) {
        self.repairId = repairId
        self.workOrderId = workOrderId
        self.defectName = defectName
        self.defectSide = defectSide
    }

    // MARK: Derivados

    var visibleStages: [RepairStage] { RepairStages.visible(repair?.stages ?? []) }
    var currentStage: RepairStage? { visibleStages.indices.contains(currentStageIndex) ? visibleStages[currentStageIndex] : nil }
    var isReadOnly: Bool { repair?.status == .completed }
    var isDamageAnalysisStage: Bool { currentStage?.stageCode == "analisis_falla" }
    var damageMidpoint: Double? { RepairZ.midpoint(z1Draft, z2Draft) }
    var isFirstStage: Bool { currentStageIndex == 0 }
    var isLastStage: Bool { repair != nil && currentStageIndex == visibleStages.count - 1 }
    /// Bloquea eliminar mientras haya fotos reprocesándose.
    var syncInProgress: Bool { pendingSync > 0 }

    // MARK: Ciclo de vida

    func start() {
        guard !started else { return }
        started = true
        observeSync()
        Task { await loadRepair() }
    }

    func stop() {
        zAutoSaveJob?.cancel(); noteAutoSaveJob?.cancel()
        // Persistir lo escrito antes de salir.
        if !isReadOnly { persistNoteDraft(); persistZDraft() }
    }

    /// Cuenta FOTOS reprocesables (no filas de cola). Al bajar el contador se refrescan los conteos por etapa.
    private func observeSync() {
        let engine = SyncEngine.shared
        engine.$pendingByDomain.removeDuplicates().sink { [weak self] _ in
            Task { @MainActor in await self?.refreshPending() }
        }.store(in: &bag)
        engine.$isSyncing.sink { [weak self] v in self?.isSyncing = v }.store(in: &bag)
        Task { await refreshPending() }
        // Reactivar cola con restos de una sesión offline previa.
        engine.kick()
    }

    private func refreshPending() async {
        let count = await tracker.count()
        let prev = pendingSync
        pendingSync = count
        if count < prev { await refreshStageCounts() }
    }

    /// Relee la reparación para actualizar conteos. Mezcla solo photoCount (maxOf: nunca baja → sin parpadeo) y status.
    private func refreshStageCounts() async {
        guard let fresh = try? await repo.getRepair(id: repairId), var current = repair else { return }
        current.stages = current.stages.map { s in
            guard let f = fresh.stages.first(where: { $0.id == s.id }) else { return s }
            var m = s
            m.photoCount = max(s.photoCount, f.photoCount)
            m.status = f.status
            return m
        }
        repair = current
        if let st = currentStage { await loadStagePhotos(stageId: st.id) }
    }

    private func loadRepair() async {
        isLoading = true
        do {
            let r = try await repo.getRepair(id: repairId)
            let visible = RepairStages.visible(r.stages)
            // Revisión (completada) → primera etapa. Edición → retomar la última trabajada.
            let idx = r.status == .completed ? 0 : (visible.firstIndex { $0.stageCode == r.currentStage } ?? 0)
            repair = r
            currentStageIndex = idx
            applyDrafts(from: visible.indices.contains(idx) ? visible[idx] : nil)
            isLoading = false
            if visible.indices.contains(idx) { await loadStagePhotos(stageId: visible[idx].id) }
        } catch {
            isLoading = false
            self.error = error.localizedDescription
        }
    }

    private func applyDrafts(from stage: RepairStage?) {
        noteDraft = stage?.note ?? ""
        z1Draft = stage?.z1.map(RepairZ.format) ?? ""
        z2Draft = stage?.z2.map(RepairZ.format) ?? ""
    }

    private func cacheRepair() {
        guard let r = repair else { return }
        Task { await repo.cache(r) }
    }

    // MARK: Navegación

    func goToStage(_ requested: Int) {
        guard repair != nil else { return }
        let visible = visibleStages
        guard !visible.isEmpty else { return }
        // Saltar etapas bloqueadas en el sentido del movimiento (indicador visible, no navegable).
        let forward = requested >= currentStageIndex
        var index = requested
        while visible.indices.contains(index) && RepairStages.isLocked(visible[index]) { index += forward ? 1 : -1 }
        guard visible.indices.contains(index) else { return }

        let readOnly = isReadOnly
        // Navegación libre; la completitud de fotos se valida solo al finalizar.
        if !readOnly { persistNoteDraft(); persistZDraft() }
        let stage = visible[index]
        let same = index == currentStageIndex
        currentStageIndex = index
        applyDrafts(from: stage)
        // Reclick en la actual alterna la tira; otra etapa siempre la muestra.
        thumbStripVisible = same ? !thumbStripVisible : true
        Task { await loadStagePhotos(stageId: stage.id) }
        if !readOnly { Task { try? await repo.setCurrentStage(repairId: repairId, stageCode: stage.stageCode) } }
    }

    func nextStage() { goToStage(currentStageIndex + 1) }
    func previousStage() { goToStage(currentStageIndex - 1) }

    // MARK: Fotos de la etapa

    /// Mezcla remotas ↔ locales por captureOrder, PREFIRIENDO el archivo local mientras exista
    /// (el binario remoto puede no haber terminado de subir → 404). Locales sin remota se conservan.
    private func loadStagePhotos(stageId: String) async {
        photosLoading = true
        let pending = await tracker.photos(stageId: stageId)
        let locals = pending.map { p in
            RepairPhoto(id: "\(RepairPhoto.localPrefix)\(p.stageId)#\(p.captureOrder)", storagePath: nil, thumbnailPath: nil,
                        localFile: p.localFile, localThumb: p.thumbLocal, filename: p.filename, captureOrder: p.captureOrder)
        }
        let remote = (try? await repo.getStagePhotos(stageId: stageId)) ?? []
        // La etapa pudo cambiar mientras esperábamos la red.
        guard currentStage?.id == stageId else { return }
        let localByOrder = Dictionary(locals.map { ($0.captureOrder, $0) }, uniquingKeysWith: { a, _ in a })
        let exists = { (p: RepairPhoto) -> Bool in
            p.localFile.map { FileManager.default.fileExists(atPath: PhotoStore.url(for: $0).path) } ?? false
        }
        let merged = remote.map { r -> RepairPhoto in
            if let l = localByOrder[r.captureOrder], exists(l) { return l }
            return r
        }
        let covered = Set(remote.map(\.captureOrder))
        let stillPending = locals.filter { !covered.contains($0.captureOrder) }
        stagePhotos = (merged + stillPending).sorted { $0.captureOrder < $1.captureOrder }
        photosLoading = false
    }

    func deleteStagePhoto(_ photo: RepairPhoto) {
        guard !isReadOnly else { return }
        if syncInProgress || photo.isLocal {
            error = "Espera a que terminen de sincronizar las fotos antes de eliminar."
            return
        }
        guard let stage = currentStage else { return }
        Task {
            do {
                try await repo.deleteStagePhoto(id: photo.id)
                if var r = repair {
                    r.stages = r.stages.map { s in
                        guard s.id == stage.id else { return s }
                        var m = s; m.photoCount = max(0, s.photoCount - 1); return m
                    }
                    repair = r
                }
                stagePhotos.removeAll { $0.id == photo.id }
                cacheRepair()
                await loadStagePhotos(stageId: stage.id)
            } catch {
                self.error = "No se pudo eliminar la foto: \(error.localizedDescription)"
            }
        }
    }

    // MARK: Grupo opcional (candado)

    /// Activa/desactiva un grupo opcional por el código de su header ("lam_int" | "nucleo").
    /// Activar revela sus sub-etapas; desactivar las oculta (no se borran filas ni fotos).
    func toggleOptionalGroup(headerCode: String, on: Bool) {
        guard !isReadOnly, var r = repair, let codes = RepairStages.groupCodes(forHeader: headerCode) else { return }
        let alreadyOn = r.stages.contains { $0.stageCode == headerCode && $0.enabled }
        if alreadyOn == on { return }
        let currentCode = currentStage?.stageCode
        r.stages = r.stages.map { s in
            guard codes.contains(s.stageCode) else { return s }
            var m = s; m.enabled = on; return m
        }
        let newVisible = RepairStages.visible(r.stages)
        let newIndex: Int
        if on {
            // Al habilitar se queda SELECCIONADO el header (no saltar a la sub-etapa: ocultaría la fila tocada).
            newIndex = max(0, newVisible.firstIndex { $0.stageCode == headerCode } ?? 0)
        } else {
            newIndex = newVisible.firstIndex { $0.stageCode == currentCode }
                ?? max(0, newVisible.firstIndex { $0.stageCode == headerCode } ?? 0)
        }
        repair = r
        currentStageIndex = newIndex
        thumbStripVisible = true
        cacheRepair()
        if newVisible.indices.contains(newIndex) {
            applyDrafts(from: newVisible[newIndex])
            Task { await loadStagePhotos(stageId: newVisible[newIndex].id) }
        }
        let rid = repairId
        Task { try? await repo.setStageGroupEnabled(repairId: rid, codes: codes, enabled: on) }
    }

    // MARK: Nota (auto-save con debounce)

    func updateNoteDraft(_ text: String) {
        noteDraft = text
        guard !isReadOnly else { return }
        noteAutoSaveJob?.cancel()
        noteAutoSaveJob = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 700_000_000)
            guard !Task.isCancelled else { return }
            self?.persistNoteDraft()
        }
    }

    func persistNoteDraft() {
        guard !isReadOnly, let stage = currentStage else { return }
        let note = noteDraft
        if note == (stage.note ?? "") { return }
        updateLocal(stageId: stage.id) { $0.note = note }
        Task {
            do { try await repo.saveStage(stageId: stage.id, patch: RepUpdateStageRequest(note: note)) }
            catch { self.error = "No se pudo guardar la nota: \(error.localizedDescription)" }
        }
    }

    // MARK: Z1/Z2 (etapa 2) con auto-save 700 ms

    func updateZ1Draft(_ t: String) { z1Draft = t; scheduleZAutoSave() }
    func updateZ2Draft(_ t: String) { z2Draft = t; scheduleZAutoSave() }

    private func scheduleZAutoSave() {
        zAutoSaveJob?.cancel()
        zAutoSaveJob = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 700_000_000)
            guard !Task.isCancelled else { return }
            self?.persistZDraft()
        }
    }

    func persistZDraft() {
        guard !isReadOnly, let stage = currentStage, stage.stageCode == "analisis_falla" else { return }
        let z1 = RepairZ.parse(z1Draft), z2 = RepairZ.parse(z2Draft)
        if z1 == stage.z1 && z2 == stage.z2 { return }
        updateLocal(stageId: stage.id) { $0.z1 = z1; $0.z2 = z2 }
        Task {
            do { try await repo.saveStage(stageId: stage.id, patch: RepUpdateStageRequest(z1: z1, z2: z2)) }
            catch { self.error = "No se pudieron guardar Z1/Z2: \(error.localizedDescription)" }
        }
    }

    private func updateLocal(stageId: String, _ change: (inout RepairStage) -> Void) {
        guard var r = repair else { return }
        r.stages = r.stages.map { s in
            guard s.id == stageId else { return s }
            var m = s; change(&m); return m
        }
        repair = r
        cacheRepair()
    }

    // MARK: Captura / importación

    /// Foto (JPEG) para la etapa actual. Se serializan para que cada una vea el photoCount bumpeado de la anterior.
    func addPhoto(jpeg: Data) {
        guard !isReadOnly else { return }
        let prev = photoChain
        photoChain = Task { [weak self] in
            await prev?.value
            await self?.processPhoto(jpeg)
        }
    }

    private func processPhoto(_ jpeg: Data) async {
        guard let stage = currentStage else { return }
        isCapturing = true
        // Orden nuevo sin colisión aunque se haya borrado una foto intermedia.
        let maxOrder = max(stage.photoCount, stagePhotos.map(\.captureOrder).max() ?? 0)
        let nextOrder = maxOrder + 1
        do {
            let p = try await RepairSync.addPhoto(jpeg: jpeg, repairId: repairId, stageId: stage.id,
                                                  stageCode: stage.stageCode, captureOrder: nextOrder)
            // Estado remoto best-effort; el bump local no depende de él.
            Task { try? await repo.updateStageStatus(stageId: stage.id, status: .inProgress) }
            updateLocal(stageId: stage.id) { $0.photoCount += 1; $0.status = .inProgress }
            pendingSync = await tracker.count()
            // Miniatura local inmediata, antes de que suba.
            if currentStage?.id == stage.id {
                stagePhotos.append(RepairPhoto(id: "\(RepairPhoto.localPrefix)\(stage.id)#\(nextOrder)", storagePath: nil,
                                               thumbnailPath: nil, localFile: p.localFile, localThumb: p.thumbLocal,
                                               filename: p.filename, captureOrder: nextOrder))
                thumbStripVisible = true
            }
        } catch {
            self.error = error.localizedDescription
        }
        isCapturing = false
    }

    // MARK: Finalizar

    func finalizeRepair() {
        guard !isReadOnly else { return }
        // Cada etapa visible y no bloqueada necesita ≥1 foto. El header bloqueado es solo indicador.
        let missing = visibleStages.filter { !RepairStages.isLocked($0) && $0.photoCount == 0 }
        if !missing.isEmpty {
            error = "Faltan fotos en: " + missing.map(\.stageLabel).joined(separator: ", ")
            return
        }
        Task {
            isFinalizing = true
            zAutoSaveJob?.cancel(); noteAutoSaveJob?.cancel()
            // Best-effort: guardar nota/Z y marcar la última etapa como hecha.
            persistNoteDraft(); persistZDraft()
            if let st = currentStage { try? await repo.updateStageStatus(stageId: st.id, status: .done) }
            // Offline-first: se encola; el handler espera a que todas las fotos estén sincronizadas.
            await RepairSync.enqueueFinalize(repairId: repairId, workOrderId: workOrderId)
            let online = NetworkMonitor.shared.isOnline
            isFinalizing = false
            finalizedOffline = !online || pendingSync > 0
            finalized = true
        }
    }

    func clearError() { error = nil }
}
