import Foundation

/// Repositorio de Limpieza (equivale a CleaningRepositoryImpl + SupabaseCleaningApi).
/// Lecturas offline-first: red → cache; el fallback a cache SOLO ocurre ante fallos de conectividad
/// (no ante errores de parseo / HTTP 4xx-5xx / RLS, que deben mostrarse en vez de servir datos viejos).
enum CleaningRepository {
    private static var client: SupabaseClient { SupabaseClient.shared }
    private static let bucket = CleaningSync.bucket

    private static let campaignSelect = "id,name,status,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)"
    private static let campaignsKey = "cleaning.campaigns"
    private static func detailKey(_ id: String) -> String { "cleaning.detail.\(id)" }

    /// Equivalente a java.io.IOException: fallo real de conectividad.
    static func isConnectivityError(_ e: Error) -> Bool {
        guard let u = e as? URLError else { return false }
        switch u.code {
        case .notConnectedToInternet, .networkConnectionLost, .timedOut, .cannotFindHost,
             .cannotConnectToHost, .dnsLookupFailed, .dataNotAllowed, .internationalRoamingOff,
             .secureConnectionFailed, .cannotLoadFromNetwork:
            return true
        default:
            return false
        }
    }

    // MARK: Campañas

    static func getCleaningCampaigns() async throws -> [CleaningCampaign] {
        let pendingByCampaign = Dictionary(grouping: await CleaningJournal.shared.unsynced(), by: \.campaignId)
            .mapValues(\.count)

        // Sin red: servir cache al instante en vez de esperar un timeout.
        if !(await NetworkMonitor.shared.isOnlineNow()) {
            if let cached = await LocalStore.shared.cacheGet(campaignsKey, as: [CleaningCampaign].self) {
                return withPending(cached, pendingByCampaign)
            }
        }
        do {
            let rows: [CleaningCampaignRowDTO] = try await client.get("rest/v1/campaign", query: [
                URLQueryItem(name: "type", value: "eq.cleaning"),
                // Solo activas; las finalizadas (cleaning_done) se ocultan.
                URLQueryItem(name: "status", value: "in.(cleaning_open,cleaning_in_progress)"),
                URLQueryItem(name: "select", value: campaignSelect),
                URLQueryItem(name: "order", value: "created_at.desc")
            ])
            // Conteo de fotos en paralelo (evita N+1 secuencial).
            let campaigns = await withTaskGroup(of: (Int, CleaningCampaign).self) { group -> [CleaningCampaign] in
                let active = rows.filter { $0.status != "cleaning_done" }
                for (i, c) in active.enumerated() {
                    group.addTask {
                        let photos = (try? await client.count("rest/v1/cleaning_photo",
                                                              query: [URLQueryItem(name: "campaign_id", value: "eq.\(c.id)")])) ?? 0
                        return (i, CleaningCampaign(
                            campaignId: c.id, name: c.name, turbineId: c.turbineId,
                            turbineName: c.turbine?.name, windFarmId: c.windFarmId,
                            windFarmName: c.windFarm?.name, status: c.status ?? "cleaning_open",
                            photoCount: photos))
                    }
                }
                var out: [(Int, CleaningCampaign)] = []
                for await r in group { out.append(r) }
                return out.sorted { $0.0 < $1.0 }.map(\.1)
            }
            await LocalStore.shared.cachePut(campaignsKey, campaigns)   // cache = conteo del servidor
            return withPending(campaigns, pendingByCampaign)
        } catch {
            guard isConnectivityError(error) else { throw error }
            guard let cached = await LocalStore.shared.cacheGet(campaignsKey, as: [CleaningCampaign].self),
                  !cached.isEmpty else { throw error }
            return withPending(cached, pendingByCampaign)
        }
    }

    private static func withPending(_ list: [CleaningCampaign], _ pending: [String: Int]) -> [CleaningCampaign] {
        list.map { var c = $0; c.photoCount += pending[c.campaignId] ?? 0; return c }
    }

    // MARK: Detalle (zonas)

    static func getCleaning(campaignId: String) async throws -> CleaningDetail {
        let pendingByZone = Dictionary(grouping: await CleaningJournal.shared.unsynced(campaignId: campaignId), by: \.zoneCode)
            .mapValues(\.count)

        // Sin red: cache al instante.
        if !(await NetworkMonitor.shared.isOnlineNow()) {
            guard let cached = await LocalStore.shared.cacheGet(detailKey(campaignId), as: CleaningDetail.self) else {
                throw CleaningError.message("Sin conexión y sin datos en caché para esta limpieza.")
            }
            return applyCatalog(cached, pendingByZone)
        }
        do {
            let rows: [CleaningCampaignRowDTO] = try await client.get("rest/v1/campaign", query: [
                URLQueryItem(name: "id", value: "eq.\(campaignId)"),
                URLQueryItem(name: "select", value: campaignSelect)
            ])
            guard let dto = rows.first else { throw CleaningError.message("Cleaning campaign not found") }

            // Una sola llamada con todos los zone_code → conteos en memoria.
            var countsByZone: [String: Int]
            do {
                let codes: [CleaningPhotoZoneCodeDTO] = try await client.get("rest/v1/cleaning_photo", query: [
                    URLQueryItem(name: "campaign_id", value: "eq.\(campaignId)"),
                    URLQueryItem(name: "select", value: "zone_code")
                ])
                countsByZone = Dictionary(grouping: codes.compactMap(\.zoneCode), by: { $0 }).mapValues(\.count)
            } catch {
                // Conteos no disponibles: reutiliza los del cache si existen (no pisa con ceros).
                let cached = await LocalStore.shared.cacheGet(detailKey(campaignId), as: CleaningDetail.self)
                countsByZone = Dictionary(uniqueKeysWithValues: (cached?.zones ?? []).map { ($0.zoneCode, $0.photoCount) })
            }

            // Zonas desde el catálogo fijo (fuente de verdad de etiquetas).
            let zones = CleaningZones.all.map { cat -> CleaningZone in
                let count = cat.capturable ? (countsByZone[cat.code] ?? 0) : 0
                return CleaningZone(zoneCode: cat.code, zoneLabel: cat.label, parentCode: cat.parentCode,
                                    capturable: cat.capturable, sortOrder: cat.sortOrder,
                                    status: count > 0 ? .inProgress : .pending, photoCount: count)
            }
            let detail = CleaningDetail(id: dto.id, turbineId: dto.turbineId, turbineName: dto.turbine?.name,
                                        status: CleaningStatus.from(dto.status), zones: zones)
            await LocalStore.shared.cachePut(detailKey(campaignId), detail)   // cache = conteo del servidor
            return applyCatalog(detail, pendingByZone)
        } catch {
            guard isConnectivityError(error),
                  let cached = await LocalStore.shared.cacheGet(detailKey(campaignId), as: CleaningDetail.self)
            else { throw error }
            return applyCatalog(cached, pendingByZone)
        }
    }

    /// El catálogo manda sobre etiqueta/capturable cacheados, y las fotos locales pendientes se suman al conteo.
    private static func applyCatalog(_ d: CleaningDetail, _ pendingByZone: [String: Int]) -> CleaningDetail {
        var out = d
        out.zones = d.zones.map { z in
            var z = z
            if let cat = CleaningZones.byCode(z.zoneCode) {
                z.zoneLabel = cat.label; z.parentCode = cat.parentCode
                z.capturable = cat.capturable; z.sortOrder = cat.sortOrder
            }
            if z.capturable {
                z.photoCount += pendingByZone[z.zoneCode] ?? 0
                if z.photoCount > 0 && z.status == .pending { z.status = .inProgress }
            }
            return z
        }
        return out
    }

    // MARK: Fotos

    /// Fotos remotas de la zona. Sin red devuelve vacío (las locales las aporta el diario).
    static func getZonePhotos(campaignId: String, zoneCode: String) async throws -> [CleaningPhotoItem] {
        if !(await NetworkMonitor.shared.isOnlineNow()) { return [] }
        let dtos: [CleaningPhotoDTO] = try await client.get("rest/v1/cleaning_photo", query: [
            URLQueryItem(name: "campaign_id", value: "eq.\(campaignId)"),
            URLQueryItem(name: "zone_code", value: "eq.\(zoneCode)"),
            URLQueryItem(name: "select", value: "id,zone_code,storage_path,thumbnail_path,filename,capture_order,captured_at"),
            URLQueryItem(name: "order", value: "capture_order.asc")
        ])
        return dtos
            .filter { !($0.storagePath ?? "").trimmingCharacters(in: .whitespaces).isEmpty }
            .map { dto in
                CleaningPhotoItem(id: dto.id ?? dto.storagePath!, storagePath: relative(dto.storagePath!),
                                  thumbnailPath: dto.thumbnailPath.map(relative), localFile: nil, localThumb: nil,
                                  filename: dto.filename, captureOrder: dto.captureOrder ?? 0)
            }
    }

    /// Ruta relativa al bucket (quita el prefijo "inspection-photos/" si viene incluido).
    private static func relative(_ p: String) -> String {
        p.hasPrefix("\(bucket)/") ? String(p.dropFirst(bucket.count + 1)) : p
    }

    static func deleteZonePhoto(photoId: String) async throws {
        try await client.delete("rest/v1/cleaning_photo", query: [URLQueryItem(name: "id", value: "eq.\(photoId)")])
    }

    /// Sube el binario (upsert → idempotente; "ya existe" cuenta como éxito).
    static func uploadPhoto(data: Data, storagePath: String) async throws {
        do {
            try await client.uploadFile(bucket: bucket, path: storagePath, data: data)
        } catch APIError.http(let status, let body) {
            let exists = status == 409 ||
                (status == 400 && (body.localizedCaseInsensitiveContains("Duplicate") ||
                                   body.localizedCaseInsensitiveContains("already exists")))
            if !exists { throw APIError.http(status: status, body: body) }
        }
    }

    /// Registra la fila. Un duplicado (409/400) significa que YA estaba registrada → éxito (idempotencia).
    static func registerZonePhoto(campaignId: String, zoneCode: String, storagePath: String, thumbnailPath: String?,
                                  filename: String, captureOrder: Int, capturedAt: String?) async throws {
        let body = CleaningRegisterPhotoBody(campaignId: campaignId, zoneCode: zoneCode, storagePath: storagePath,
                                             thumbnailPath: thumbnailPath, filename: filename,
                                             captureOrder: captureOrder, capturedAt: capturedAt)
        do {
            try await client.sendVoid("POST", "rest/v1/cleaning_photo", body: body, prefer: "return=minimal")
        } catch APIError.http(let status, let b) {
            if status != 409 && status != 400 { throw APIError.http(status: status, body: b) }
        }
    }

    // MARK: Estado de la campaña (RPC set_field_campaign_status)

    /// Promueve open → in_progress. Best-effort e idempotente; se omite sin red.
    static func markInProgress(campaignId: String) async {
        guard await NetworkMonitor.shared.isOnlineNow() else { return }
        let rows: [CleaningCampaignRowDTO]? = try? await client.get("rest/v1/campaign", query: [
            URLQueryItem(name: "id", value: "eq.\(campaignId)"),
            URLQueryItem(name: "select", value: campaignSelect)
        ])
        if rows?.first?.status == "cleaning_open" {
            try? await client.rpcVoid("set_field_campaign_status",
                                      body: CleaningSetStatusBody(campaignId: campaignId, status: "cleaning_in_progress"))
        }
    }

    static func finalizeCleaning(campaignId: String) async throws {
        do {
            try await client.rpcVoid("set_field_campaign_status",
                                     body: CleaningSetStatusBody(campaignId: campaignId, status: "cleaning_done"))
        } catch APIError.http(let status, let body) {
            throw CleaningError.message("No se pudo finalizar la limpieza (HTTP \(status)\(body.isEmpty ? "" : ": \(body)"))")
        }
        // La campaña finalizada sale de la lista cacheada.
        if var list = await LocalStore.shared.cacheGet(campaignsKey, as: [CleaningCampaign].self) {
            list.removeAll { $0.campaignId == campaignId }
            await LocalStore.shared.cachePut(campaignsKey, list)
        }
    }
}
