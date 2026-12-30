import Foundation

/// Lecturas con cache offline (equivale a HoistCertRepositoryImpl + HoistCertCacheDao).
/// Regla: el fallback a cache SOLO ocurre ante errores de conectividad; HTTP 4xx/5xx o errores de
/// parseo se propagan para no servir datos viejos pisando datos frescos.
enum HoistRepository {
    private static let campaignsKey = "hoist.campaigns"
    private static func detailKey(_ id: String) -> String { "hoist.detail.\(id)" }
    private static var store: LocalStore { LocalStore.shared }

    struct OfflineError: LocalizedError {
        var errorDescription: String? { "Sin conexión y sin datos en caché para esta certificación." }
    }

    // MARK: Campañas

    static func campaigns() async throws -> [HoistCertCampaign] {
        do {
            let rows = try await HoistAPI.campaignRows()
            let active = rows.filter { $0.status != "hoist_done" }
            // Conteo de fotos en paralelo (evita N+1 secuencial).
            let result = try await withThrowingTaskGroup(of: (Int, Int).self) { group -> [HoistCertCampaign] in
                for (i, c) in active.enumerated() {
                    group.addTask {
                        do { return (i, try await HoistAPI.photoItemCodes(campaignId: c.id).count) }
                        catch { if HoistNet.isConnectivity(error) { throw error }; return (i, 0) }
                    }
                }
                var counts: [Int: Int] = [:]
                for try await (i, n) in group { counts[i] = n }
                return active.enumerated().map { i, c in
                    HoistCertCampaign(campaignId: c.id, name: c.name, turbineId: c.turbineId,
                                      turbineName: c.turbine?.name, windFarmId: c.windFarmId,
                                      windFarmName: c.windFarm?.name, status: c.status ?? "hoist_open",
                                      photoCount: counts[i] ?? 0)
                }
            }
            await store.cachePut(campaignsKey, result)
            return result
        } catch {
            guard HoistNet.isConnectivity(error) else { throw error }
            let cached: [HoistCertCampaign] = await store.cacheGet(campaignsKey) ?? []
            if cached.isEmpty { throw error }
            return cached
        }
    }

    // MARK: Certificación (detalle)

    static func cert(campaignId: String) async throws -> HoistCert {
        // Offline: servir cache al instante en vez de esperar un timeout.
        if !(await NetworkMonitor.shared.isOnlineNow()) {
            guard let cached = await cachedCert(campaignId) else { throw OfflineError() }
            return cached
        }
        do {
            guard let dto = try await HoistAPI.campaign(id: campaignId) else {
                throw NSError(domain: "Hoist", code: 404, userInfo: [NSLocalizedDescriptionKey: "Hoist campaign not found"])
            }
            var counts: [String: Int] = [:]
            do { for r in try await HoistAPI.photoItemCodes(campaignId: campaignId) { if let c = r.itemCode { counts[c, default: 0] += 1 } } }
            catch { if HoistNet.isConnectivity(error) { throw error } }
            var state: [String: HoistItemDTO] = [:]
            do { for s in try await HoistAPI.items(campaignId: campaignId) { if let c = s.itemCode { state[c] = s } } }
            catch { if HoistNet.isConnectivity(error) { throw error } }

            // Los ítems salen del catálogo fijo (fuente de verdad de label / tipo / unidad).
            let items = HoistCertItems.all.map { cat in
                let st = state[cat.code]
                return HoistCertItem(itemCode: cat.code, itemLabel: cat.label, parentCode: cat.parentCode,
                                     itemType: cat.type, capturable: cat.capturable, level: cat.level,
                                     sortOrder: cat.sortOrder, passed: st?.passed,
                                     measurementValue: st?.measurementValue,
                                     measurementUnit: cat.unit ?? st?.measurementUnit,
                                     photoCount: cat.capturable ? (counts[cat.code] ?? 0) : 0)
            }
            let cert = HoistCert(id: dto.id, turbineId: dto.turbineId, turbineName: dto.turbine?.name,
                                 status: .from(dto.status), items: items)
            await store.cachePut(detailKey(cert.id), cert)
            return cert
        } catch {
            guard HoistNet.isConnectivity(error), let cached = await cachedCert(campaignId) else { throw error }
            return cached
        }
    }

    /// Persiste el estado local (cambios optimistas) para que sobreviva a reabrir offline.
    static func saveCache(_ cert: HoistCert) async { await store.cachePut(detailKey(cert.id), cert) }

    /// Lectura de cache re-aplicando el catálogo (label/tipo/capturable/unidad) sobre datos posiblemente viejos.
    private static func cachedCert(_ id: String) async -> HoistCert? {
        guard var c: HoistCert = await store.cacheGet(detailKey(id)) else { return nil }
        c.items = c.items.map { it in
            guard let cat = HoistCertItems.byCode(it.itemCode) else { return it }
            return HoistCertItem(itemCode: it.itemCode, itemLabel: cat.label, parentCode: cat.parentCode,
                                 itemType: cat.type, capturable: cat.capturable, level: cat.level,
                                 sortOrder: cat.sortOrder, passed: it.passed, measurementValue: it.measurementValue,
                                 measurementUnit: cat.unit ?? it.measurementUnit, photoCount: it.photoCount)
        }
        return c
    }

    // MARK: Fotos de un ítem

    static func itemPhotos(campaignId: String, itemCode: String) async throws -> [HoistCertPhoto] {
        // Offline no hay galería remota; las locales optimistas las maneja el ViewModel.
        if !(await NetworkMonitor.shared.isOnlineNow()) { return [] }
        return try await HoistAPI.photos(campaignId: campaignId, itemCode: itemCode)
            .filter { !($0.storagePath ?? "").isEmpty }
            .map { dto in
                HoistCertPhoto(id: dto.id ?? dto.storagePath!, storagePath: relative(dto.storagePath!),
                               thumbnailPath: dto.thumbnailPath.map(relative), localFile: nil,
                               filename: dto.filename, captureOrder: dto.captureOrder ?? 0)
            }
    }

    static func deletePhoto(id: String) async throws { try await HoistAPI.deletePhoto(id: id) }

    private static func relative(_ path: String) -> String {
        path.hasPrefix("\(HoistConst.bucket)/") ? String(path.dropFirst(HoistConst.bucket.count + 1)) : path
    }

    // MARK: Estado de campaña

    /// Best-effort e idempotente: solo promueve open → in_progress. Se omite offline.
    static func markInProgress(campaignId: String) async {
        guard await NetworkMonitor.shared.isOnlineNow() else { return }
        guard let current = try? await HoistAPI.campaign(id: campaignId)?.status, current == "hoist_open" else { return }
        try? await HoistAPI.setCampaignStatus(campaignId: campaignId, status: "hoist_in_progress")
    }

    static func finalize(campaignId: String) async throws {
        do { try await HoistAPI.setCampaignStatus(campaignId: campaignId, status: "hoist_done") }
        catch APIError.http(let code, let body) {
            throw NSError(domain: "Hoist", code: code, userInfo: [NSLocalizedDescriptionKey:
                "No se pudo finalizar la certificación (HTTP \(code)\(body.isEmpty ? "" : ": \(body)"))"])
        }
    }
}
