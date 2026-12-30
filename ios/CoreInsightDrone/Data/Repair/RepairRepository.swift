import Foundation

/// Error de dominio con mensaje ya en español para mostrar al usuario.
struct RepairError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
    init(_ m: String) { message = m }
}

/// Port de RepairRepositoryImpl.kt. Lecturas con fallback a cache SOLO ante errores de conectividad (URLError);
/// errores HTTP/parseo se propagan para no servir datos stale.
final class RepairRepository: @unchecked Sendable {
    static let shared = RepairRepository()
    static let bucket = "inspection-photos"

    private let api = SupabaseClient.shared
    private let store = LocalStore.shared

    // MARK: Conectividad

    private func isOnline() async -> Bool { await MainActor.run { NetworkMonitor.shared.isOnline } }

    /// Equivale al `catch (IOException)` de Android: fallo real de conectividad (no cancelación).
    static func isConnectivity(_ error: Error) -> Bool {
        guard let e = error as? URLError else { return false }
        return e.code != .cancelled
    }

    // MARK: Claves de cache

    private enum Key {
        static let campaigns = "repair.campaigns"
        static func orders(_ quoteId: String) -> String { "repair.orders.\(quoteId)" }
        static func repair(_ id: String) -> String { "repair.repair.\(id)" }
        static func byWorkOrder(_ id: String) -> String { "repair.byWO.\(id)" }
    }

    // MARK: - Campañas

    func getRepairCampaigns() async throws -> [RepairCampaign] {
        do {
            let rows: [RepCampaignRowDTO] = try await api.get("rest/v1/campaign", query: [
                .init(name: "type", value: "eq.repair"),
                .init(name: "quote_id", value: "not.is.null"),
                // Solo activas; las finalizadas (repair_done) quedan ocultas.
                .init(name: "status", value: "in.(repair_open,repair_in_progress)"),
                .init(name: "select", value: "id,name,status,quote_id,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)"),
                .init(name: "order", value: "created_at.desc")
            ])
            let active = rows.filter { !($0.quoteId ?? "").rpTrimmed.isEmpty && $0.status != "repair_done" }
            // Work orders en PARALELO (evita el N+1 secuencial).
            let campaigns: [RepairCampaign] = try await withThrowingTaskGroup(of: (Int, RepairCampaign).self) { group in
                for (i, c) in active.enumerated() {
                    group.addTask { [self] in
                        let wos: [RepWorkOrderDTO]
                        do { wos = try await fetchWorkOrderDTOs(quoteId: c.quoteId!) }
                        catch { if Self.isConnectivity(error) { throw error }; wos = [] }
                        return (i, RepairCampaign(
                            quoteId: c.quoteId!, turbineId: c.turbineId, turbineName: c.turbine?.name,
                            windFarmId: c.windFarmId, windFarmName: c.windFarm?.name,
                            status: c.status ?? "repair_open",
                            defectCount: wos.count,
                            completedCount: wos.filter { $0.repair?.status == "completed" }.count))
                    }
                }
                var out: [(Int, RepairCampaign)] = []
                for try await r in group { out.append(r) }
                return out.sorted { $0.0 < $1.0 }.map(\.1)
            }
            await store.cachePut(Key.campaigns, campaigns)
            return campaigns
        } catch {
            guard Self.isConnectivity(error) else { throw error }
            guard let cached: [RepairCampaign] = await store.cacheGet(Key.campaigns), !cached.isEmpty else { throw error }
            return cached
        }
    }

    // MARK: - Work orders

    private func fetchWorkOrderDTOs(quoteId: String) async throws -> [RepWorkOrderDTO] {
        try await api.get("rest/v1/work_order", query: [
            .init(name: "quote_id", value: "eq.\(quoteId)"),
            .init(name: "select", value: "*,turbine(name,wind_farm_id),defect(type,description,severity,side,distance_from_root,inspection(blade(position,serial_number))),repair(*)"),
            .init(name: "order", value: "created_at.desc")
        ])
    }

    func getWorkOrdersForCampaign(quoteId: String) async throws -> [RepairWorkOrder] {
        do {
            let orders = try await workOrdersFromNetwork(quoteId: quoteId)
            await store.cachePut(Key.orders(quoteId), orders)
            return orders
        } catch {
            guard Self.isConnectivity(error) else { throw error }
            guard let cached: [RepairWorkOrder] = await store.cacheGet(Key.orders(quoteId)), !cached.isEmpty else { throw error }
            return cached
        }
    }

    private func workOrdersFromNetwork(quoteId: String) async throws -> [RepairWorkOrder] {
        let raw = try await fetchWorkOrderDTOs(quoteId: quoteId)

        // Códigos derivados (A1, A2, B1…) como la pantalla ANALYZE web: por pala, ordenados por distance_from_root.
        func letter(_ p: Int?) -> String { p == 1 ? "A" : p == 2 ? "B" : p == 3 ? "C" : "?" }
        var counters: [String: Int] = [:]
        var codeByWO: [String: String] = [:]
        let sorted = raw.enumerated().sorted { l, r in
            let lp = l.element.defect?.inspection?.blade?.position ?? Int.max
            let rp = r.element.defect?.inspection?.blade?.position ?? Int.max
            if lp != rp { return lp < rp }
            let ld = l.element.defect?.distanceFromRoot ?? .greatestFiniteMagnitude
            let rd = r.element.defect?.distanceFromRoot ?? .greatestFiniteMagnitude
            if ld != rd { return ld < rd }
            return l.offset < r.offset   // sort estable
        }.map(\.element)
        for wo in sorted {
            let l = letter(wo.defect?.inspection?.blade?.position)
            let n = (counters[l] ?? 0) + 1
            counters[l] = n
            codeByWO[wo.id] = "\(l)\(n)"
        }

        // Fuente de verdad del código visible = defect.defect_number + defect_identifier (best-effort: columnas pueden no existir).
        var numberById: [String: String] = [:]
        var identById: [String: String] = [:]
        let ids = Array(Set(raw.compactMap(\.defectId)))
        if !ids.isEmpty {
            if let rows: [RepDefectNumberDTO] = try? await api.get("rest/v1/defect", query: [
                .init(name: "id", value: "in.(\(ids.joined(separator: ",")))"),
                .init(name: "select", value: "id,defect_number,defect_identifier")
            ]) {
                for d in rows {
                    if let n = d.defectNumber?.rpNilIfBlank { numberById[d.id] = n }
                    if let i = d.defectIdentifier?.rpNilIfBlank { identById[d.id] = i }
                }
            }
        }

        return raw.map { wo in
            let code = wo.defectId.flatMap { numberById[$0] } ?? codeByWO[wo.id]
            let ident = wo.defectId.flatMap { identById[$0] }
            return RepairWorkOrder(
                workOrderId: wo.id, defectId: wo.defectId, turbineId: wo.turbineId,
                turbineName: wo.turbine?.name, windFarmName: nil, bladeSide: wo.bladeSide,
                bladePosition: wo.defect?.inspection?.blade?.position,
                bladeSerial: wo.defect?.inspection?.blade?.serialNumber,
                defectType: wo.defect?.type, defectDescription: wo.defect?.description,
                defectSeverity: wo.defect?.severity, defectSide: wo.defect?.side,
                defectRadius: wo.defect?.distanceFromRoot,
                defectCode: code, defectIdentifier: ident,
                status: wo.status ?? "open",
                repairId: wo.repair?.id, repairStatus: wo.repair?.status)
        }
    }

    // MARK: - Repair

    private static let offlineNotOpened = "Sin conexión: esta reparación aún no se ha abierto con señal. Ábrela una vez con internet para poder trabajarla offline."

    func startOrGetRepair(workOrderId: String, defectId: String?, turbineId: String?, technicianId: String) async throws -> Repair {
        // Offline: servir el cache al instante (sin esperar timeout).
        if !(await isOnline()) {
            guard let cached = await cachedRepair(forWorkOrder: workOrderId) else { throw RepairError(Self.offlineNotOpened) }
            return cached
        }
        do {
            let existing: [RepRepairDTO] = try await api.get("rest/v1/repair", query: [
                .init(name: "work_order_id", value: "eq.\(workOrderId)"), .init(name: "select", value: "*")
            ])
            let dto: RepRepairDTO
            if let e = existing.first { dto = e } else {
                let created: [RepRepairDTO] = try await api.send("POST", "rest/v1/repair", body:
                    RepCreateRepairRequest(workOrderId: workOrderId, defectId: defectId, turbineId: turbineId, technicianId: technicianId))
                guard let c = created.first else { throw RepairError("Empty repair response") }
                dto = c
            }
            // Sembrar etapas desde el catálogo solo en la primera creación.
            let stages: [RepStageDTO] = try await api.get("rest/v1/repair_stage", query: [
                .init(name: "repair_id", value: "eq.\(dto.id)"), .init(name: "select", value: "*"),
                .init(name: "order", value: "sort_order.asc")
            ])
            if stages.isEmpty {
                // Las opcionales se siembran SIEMPRE (deshabilitadas); filtrar con visibleStages. No insertar/borrar dinámico (CASCADE de fotos).
                let seed = RepairStages.all.map {
                    RepCreateStageRequest(repairId: dto.id, stageCode: $0.code, stageLabel: $0.label,
                                          sortOrder: $0.sortOrder, optional: $0.optional, enabled: !$0.optional)
                }
                try await api.sendVoid("POST", "rest/v1/repair_stage", body: seed, prefer: "return=minimal")
            }
            return try await getRepair(id: dto.id)
        } catch {
            guard Self.isConnectivity(error) else { throw error }
            guard let cached = await cachedRepair(forWorkOrder: workOrderId) else { throw RepairError(Self.offlineNotOpened) }
            return cached
        }
    }

    func getRepair(id repairId: String) async throws -> Repair {
        if !(await isOnline()) {
            guard let cached = await cachedRepair(id: repairId) else {
                throw RepairError("Sin conexión y sin datos en caché para esta reparación.")
            }
            return cached
        }
        do {
            let repairs: [RepRepairDTO] = try await api.get("rest/v1/repair", query: [
                .init(name: "id", value: "eq.\(repairId)"), .init(name: "select", value: "*")
            ])
            guard let dto = repairs.first else { throw RepairError("Repair not found") }
            let stageDTOs: [RepStageDTO] = try await api.get("rest/v1/repair_stage", query: [
                .init(name: "repair_id", value: "eq.\(repairId)"), .init(name: "select", value: "*"),
                .init(name: "order", value: "sort_order.asc")
            ])
            // Una sola llamada para todos los conteos de fotos (sin N+1).
            var counts: [String: Int] = [:]
            if let rows: [RepPhotoStageIdDTO] = try? await api.get("rest/v1/repair_photo", query: [
                .init(name: "repair_id", value: "eq.\(repairId)"), .init(name: "select", value: "repair_stage_id")
            ]) {
                for r in rows { if let s = r.repairStageId { counts[s, default: 0] += 1 } }
            }
            let stages = stageDTOs.map { s -> RepairStage in
                let code = s.stageCode ?? ""
                let cat = RepairStages.catalog(code)
                let isOpt = s.optional ?? cat?.optional ?? false
                return RepairStage(
                    id: s.id, repairId: repairId, stageCode: code,
                    // El catálogo es la fuente de verdad del nombre visible (la BD puede tener el label viejo).
                    stageLabel: cat?.label ?? s.stageLabel ?? "",
                    sortOrder: s.sortOrder ?? 0, note: s.note,
                    status: RepairStageStatus(value: s.status ?? "pending"),
                    photoCount: counts[s.id] ?? 0, z1: s.z1, z2: s.z2,
                    optional: isOpt,
                    // Obligatorias siempre habilitadas; opcionales siguen el flag guardado (default deshabilitada).
                    enabled: isOpt ? (s.enabled ?? false) : true)
            }.sorted { $0.sortOrder < $1.sortOrder }
            let repair = Repair(
                id: dto.id, workOrderId: dto.workOrderId ?? "", defectId: dto.defectId, turbineId: dto.turbineId,
                technicianId: dto.technicianId, status: RepairStatus(value: dto.status ?? "in_progress"),
                currentStage: dto.currentStage, stages: stages)
            await cache(repair)
            return repair
        } catch {
            // Solo conectividad cae al cache; HTTP/parseo se propagan (evita servir etapas opcionales stale).
            guard Self.isConnectivity(error), let cached = await cachedRepair(id: repairId) else { throw error }
            return cached
        }
    }

    // MARK: Cache de reparaciones

    func cache(_ repair: Repair) async {
        await store.cachePut(Key.repair(repair.id), repair)
        await store.cachePut(Key.byWorkOrder(repair.workOrderId), repair.id)
    }

    private func cachedRepair(id: String) async -> Repair? {
        guard var r: Repair = await store.cacheGet(Key.repair(id)) else { return nil }
        // El mapper de cache re-aplica reglas de negocio (no copia flags stale).
        r.stages = r.stages.map(RepairStages.normalized).sorted { $0.sortOrder < $1.sortOrder }
        return r
    }

    private func cachedRepair(forWorkOrder woId: String) async -> Repair? {
        guard let id: String = await store.cacheGet(Key.byWorkOrder(woId)) else { return nil }
        return await cachedRepair(id: id)
    }

    // MARK: - Escrituras best-effort

    /// Offline: no-op (el cambio vive en el estado local; Android hace lo mismo para evitar timeouts).
    func setCurrentStage(repairId: String, stageCode: String) async throws {
        guard await isOnline() else { return }
        try await api.sendVoid("PATCH", "rest/v1/repair", query: [.init(name: "id", value: "eq.\(repairId)")],
                               body: RepUpdateRepairRequest(currentStage: stageCode))
    }

    func updateStageStatus(stageId: String, status: RepairStageStatus) async throws {
        guard await isOnline() else { return }
        try await api.sendVoid("PATCH", "rest/v1/repair_stage", query: [.init(name: "id", value: "eq.\(stageId)")],
                               body: RepUpdateStageRequest(status: status.rawValue))
    }

    /// Nota / Z1 / Z2: online → PATCH; offline o sin conectividad → se encola (idempotente) para no perder el dato.
    func saveStage(stageId: String, patch: RepUpdateStageRequest) async throws {
        if await isOnline() {
            do {
                try await api.sendVoid("PATCH", "rest/v1/repair_stage", query: [.init(name: "id", value: "eq.\(stageId)")], body: patch)
                return
            } catch { if !Self.isConnectivity(error) { throw error } }
        }
        await RepairSync.enqueueStagePatch(.init(stageId: stageId, repairId: nil, codes: nil, patch: patch))
    }

    /// Habilita/deshabilita un grupo opcional en un solo PATCH. No borra filas → las fotos se conservan.
    func setStageGroupEnabled(repairId: String, codes: [String], enabled: Bool) async throws {
        let patch = RepUpdateStageRequest(enabled: enabled)
        if await isOnline() {
            do { try await Self.patchGroup(api, repairId: repairId, codes: codes, patch: patch); return }
            catch { if !Self.isConnectivity(error) { throw error } }
        }
        await RepairSync.enqueueStagePatch(.init(stageId: nil, repairId: repairId, codes: codes, patch: patch))
    }

    static func patchGroup(_ api: SupabaseClient, repairId: String, codes: [String], patch: RepUpdateStageRequest) async throws {
        try await api.sendVoid("PATCH", "rest/v1/repair_stage", query: [
            .init(name: "repair_id", value: "eq.\(repairId)"),
            .init(name: "stage_code", value: "in.(\(codes.joined(separator: ",")))")
        ], body: patch)
    }

    // MARK: - Fotos

    /// Registra la fila repair_photo. Un duplicado (409/400) significa que YA estaba registrada → éxito.
    func registerStagePhoto(_ r: RepRegisterPhotoRequest) async throws {
        do { try await api.sendVoid("POST", "rest/v1/repair_photo", body: r, prefer: "return=minimal") }
        catch APIError.http(let status, _) where status == 409 || status == 400 { return }
    }

    /// Sube a Storage (upsert → idempotente).
    func uploadPhoto(data: Data, storagePath: String) async throws {
        do { try await api.uploadFile(bucket: Self.bucket, path: storagePath, data: data) }
        catch APIError.http(let status, let body)
            where status == 409 || (status == 400 && (body.localizedCaseInsensitiveContains("Duplicate") || body.localizedCaseInsensitiveContains("already exists"))) { return }
    }

    func getStagePhotos(stageId: String) async throws -> [RepairPhoto] {
        // Offline: no hay galería remota; las fotos locales las aporta el ViewModel.
        guard await isOnline() else { return [] }
        let rows: [RepPhotoDTO] = try await api.get("rest/v1/repair_photo", query: [
            .init(name: "repair_stage_id", value: "eq.\(stageId)"),
            .init(name: "select", value: "id,storage_path,thumbnail_path,filename,capture_order,captured_at"),
            .init(name: "order", value: "capture_order.asc")
        ])
        return rows.compactMap { d in
            guard let p = d.storagePath, !p.rpTrimmed.isEmpty else { return nil }
            return RepairPhoto(id: d.id ?? p, storagePath: Self.relative(p), thumbnailPath: d.thumbnailPath.map(Self.relative),
                               localFile: nil, localThumb: nil, filename: d.filename, captureOrder: d.captureOrder ?? 0)
        }
    }

    func deleteStagePhoto(id: String) async throws {
        try await api.delete("rest/v1/repair_photo", query: [.init(name: "id", value: "eq.\(id)")])
    }

    /// Ruta relativa al bucket (quita el prefijo "inspection-photos/" si viene).
    static func relative(_ p: String) -> String {
        p.hasPrefix("\(bucket)/") ? String(p.dropFirst(bucket.count + 1)) : p
    }

    // MARK: - Finalizar

    func finalizeRepair(repairId: String, workOrderId: String) async throws {
        // 1. Completar la sesión de reparación.
        do {
            try await api.sendVoid("PATCH", "rest/v1/repair", query: [.init(name: "id", value: "eq.\(repairId)")],
                                   body: RepUpdateRepairRequest(status: "completed", completedAt: ISO.string()))
        } catch APIError.http(let status, let body) {
            throw RepairError("No se pudo finalizar la reparación (HTTP \(status)\(body.isEmpty ? "" : ": \(body)"))")
        }
        // 2. Resolver defect_id + quote_id.
        let wos: [RepWorkOrderDTO]? = try? await api.get("rest/v1/work_order", query: [
            .init(name: "id", value: "eq.\(workOrderId)"), .init(name: "select", value: "id,quote_id,defect_id,repair(status)")
        ])
        let wo = wos?.first
        // 3. Defecto resuelto + work order completada (best-effort: no deshacer la reparación finalizada).
        if let defectId = wo?.defectId {
            try? await api.sendVoid("PATCH", "rest/v1/defect", query: [.init(name: "id", value: "eq.\(defectId)")],
                                    body: RepUpdateDefectRequest(resolved: true))
        }
        try? await api.sendVoid("PATCH", "rest/v1/work_order", query: [.init(name: "id", value: "eq.\(workOrderId)")],
                                body: RepUpdateStatusRequest(status: "completed"))
        // 4. Estado de la campaña.
        if let quoteId = wo?.quoteId { try? await refreshCampaignStatus(quoteId: quoteId) }
        // Reflejar "completed" en el cache.
        if var cached = await cachedRepair(id: repairId) { cached.status = .completed; await cache(cached) }
    }

    /// todas completas → repair_done; alguna → repair_in_progress; ninguna → repair_open.
    private func refreshCampaignStatus(quoteId: String) async throws {
        let wos = try await fetchWorkOrderDTOs(quoteId: quoteId)
        guard !wos.isEmpty else { return }
        let completed = wos.filter { $0.repair?.status == "completed" }.count
        let status = completed == wos.count ? "repair_done" : completed > 0 ? "repair_in_progress" : "repair_open"
        try await api.sendVoid("PATCH", "rest/v1/campaign", query: [.init(name: "quote_id", value: "eq.\(quoteId)")],
                               body: RepUpdateStatusRequest(status: status))
    }
}
