import Foundation

// MARK: - DTOs

struct HoistCampaignRowDTO: Decodable {
    struct TurbineRef: Decodable {
        let name: String?
        let windFarmId: String?
        enum CodingKeys: String, CodingKey { case name; case windFarmId = "wind_farm_id" }
    }
    struct FarmRef: Decodable { let name: String? }
    let id: String
    let name: String?
    let status: String?
    let turbineId: String?
    let windFarmId: String?
    let turbine: TurbineRef?
    let windFarm: FarmRef?
    enum CodingKeys: String, CodingKey {
        case id, name, status, turbine
        case turbineId = "turbine_id", windFarmId = "wind_farm_id", windFarm = "wind_farm"
    }
}

struct HoistItemDTO: Decodable {
    let id: String?
    let itemCode: String?
    let itemType: String?
    let passed: Bool?
    let measurementValue: String?
    let measurementUnit: String?
    enum CodingKeys: String, CodingKey {
        case id, passed
        case itemCode = "item_code", itemType = "item_type"
        case measurementValue = "measurement_value", measurementUnit = "measurement_unit"
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try? c.decode(String.self, forKey: .id)
        itemCode = try? c.decode(String.self, forKey: .itemCode)
        itemType = try? c.decode(String.self, forKey: .itemType)
        passed = try? c.decode(Bool.self, forKey: .passed)
        measurementUnit = try? c.decode(String.self, forKey: .measurementUnit)
        // measurement_value puede venir como texto o como número según la columna.
        if let s = try? c.decode(String.self, forKey: .measurementValue) { measurementValue = s }
        else if let d = try? c.decode(Double.self, forKey: .measurementValue) {
            measurementValue = d == d.rounded() ? String(Int(d)) : String(d)
        } else { measurementValue = nil }
    }
}

struct HoistIdDTO: Decodable { let id: String? }
struct HoistPhotoItemCodeDTO: Decodable {
    let itemCode: String?
    enum CodingKeys: String, CodingKey { case itemCode = "item_code" }
}

struct HoistPhotoDTO: Decodable {
    let id: String?
    let itemCode: String?
    let storagePath: String?
    let thumbnailPath: String?
    let filename: String?
    let captureOrder: Int?
    let capturedAt: String?
    enum CodingKeys: String, CodingKey {
        case id, filename
        case itemCode = "item_code", storagePath = "storage_path", thumbnailPath = "thumbnail_path"
        case captureOrder = "capture_order", capturedAt = "captured_at"
    }
}

/// Upsert de hoist_cert_item. Los nil NO se serializan (igual que Gson en Android), así
/// merge-duplicates nunca pisa columnas gestionadas por la web (metadata, etc.).
struct HoistUpsertItemBody: Encodable {
    let campaignId: String
    let itemCode: String
    let itemType: String
    let passed: Bool?
    let measurementValue: String?
    let measurementUnit: String?
    enum CodingKeys: String, CodingKey {
        case passed
        case campaignId = "campaign_id", itemCode = "item_code", itemType = "item_type"
        case measurementValue = "measurement_value", measurementUnit = "measurement_unit"
    }
}

struct HoistRegisterPhotoBody: Encodable {
    let campaignId: String
    let hoistItemId: String?
    let itemCode: String
    let storagePath: String
    let thumbnailPath: String?
    let filename: String
    let captureOrder: Int
    let capturedAt: String?
    let metadata: [String: String] = [:]
    enum CodingKeys: String, CodingKey {
        case filename, metadata
        case campaignId = "campaign_id", hoistItemId = "hoist_item_id", itemCode = "item_code"
        case storagePath = "storage_path", thumbnailPath = "thumbnail_path"
        case captureOrder = "capture_order", capturedAt = "captured_at"
    }
}

struct HoistSetStatusBody: Encodable {
    let campaignId: String
    let status: String
    enum CodingKeys: String, CodingKey { case campaignId = "p_campaign_id", status = "p_status" }
}

// MARK: - Errores de conectividad

enum HoistNet {
    /// Solo fallos reales de conectividad justifican servir cache (nunca 4xx/5xx ni errores de parseo).
    static func isConnectivity(_ error: Error) -> Bool {
        guard let e = error as? URLError else { return false }
        return e.code != .cancelled
    }
}

// MARK: - API remota (equivale a SupabaseHoistCertApi + SupabaseStorageApi)

enum HoistAPI {
    private static let campaignSelect = "id,name,status,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)"
    private static var client: SupabaseClient { SupabaseClient.shared }
    private static func q(_ n: String, _ v: String) -> URLQueryItem { URLQueryItem(name: n, value: v) }

    /// Solo campañas activas (abiertas o en progreso); las finalizadas se ocultan.
    static func campaignRows() async throws -> [HoistCampaignRowDTO] {
        try await client.get("rest/v1/campaign", query: [
            q("type", "eq.hoist_certification"),
            q("status", "in.(hoist_open,hoist_in_progress)"),
            q("select", campaignSelect),
            q("order", "created_at.desc")
        ])
    }

    static func campaign(id: String) async throws -> HoistCampaignRowDTO? {
        let rows: [HoistCampaignRowDTO] = try await client.get("rest/v1/campaign", query: [
            q("id", "eq.\(id)"), q("select", campaignSelect)
        ])
        return rows.first
    }

    static func photoItemCodes(campaignId: String) async throws -> [HoistPhotoItemCodeDTO] {
        try await client.get("rest/v1/hoist_cert_photo", query: [q("campaign_id", "eq.\(campaignId)"), q("select", "item_code")])
    }

    static func items(campaignId: String) async throws -> [HoistItemDTO] {
        try await client.get("rest/v1/hoist_cert_item", query: [
            q("campaign_id", "eq.\(campaignId)"),
            q("select", "id,item_code,item_type,passed,measurement_value,measurement_unit")
        ])
    }

    static func itemId(campaignId: String, itemCode: String) async throws -> String? {
        let rows: [HoistIdDTO] = try await client.get("rest/v1/hoist_cert_item", query: [
            q("campaign_id", "eq.\(campaignId)"), q("item_code", "eq.\(itemCode)"), q("select", "id")
        ])
        return rows.first?.id
    }

    static func photos(campaignId: String, itemCode: String) async throws -> [HoistPhotoDTO] {
        try await client.get("rest/v1/hoist_cert_photo", query: [
            q("campaign_id", "eq.\(campaignId)"), q("item_code", "eq.\(itemCode)"),
            q("select", "id,item_code,storage_path,thumbnail_path,filename,capture_order,captured_at"),
            q("order", "capture_order.asc")
        ])
    }

    static func photoRowExists(campaignId: String, storagePath: String) async throws -> Bool {
        let rows: [HoistIdDTO] = try await client.get("rest/v1/hoist_cert_photo", query: [
            q("campaign_id", "eq.\(campaignId)"), q("storage_path", "eq.\(storagePath)"), q("select", "id"), q("limit", "1")
        ])
        return !rows.isEmpty
    }

    /// UNIQUE(campaign_id, item_code) → merge-duplicates. 409 se tolera (idempotencia).
    static func upsertItem(_ body: HoistUpsertItemBody) async throws {
        do {
            try await client.sendVoid("POST", "rest/v1/hoist_cert_item",
                                      query: [q("on_conflict", "campaign_id,item_code")],
                                      body: body, prefer: "resolution=merge-duplicates,return=minimal")
        } catch APIError.http(let status, _) where status == 409 { }
    }

    static func registerPhoto(_ body: HoistRegisterPhotoBody) async throws {
        do {
            try await client.sendVoid("POST", "rest/v1/hoist_cert_photo", body: body, prefer: "return=minimal")
        } catch APIError.http(let status, _) where status == 409 { }
    }

    static func deletePhoto(id: String) async throws {
        try await client.delete("rest/v1/hoist_cert_photo", query: [q("id", "eq.\(id)")])
    }

    /// RPC SECURITY DEFINER (RLS de campaign solo deja UPDATE a inspector/supervisor/admin).
    static func setCampaignStatus(campaignId: String, status: String) async throws {
        try await client.rpcVoid("set_field_campaign_status", body: HoistSetStatusBody(campaignId: campaignId, status: status))
    }

    /// Subida con upsert (idempotente; el cliente ya envía x-upsert).
    static func upload(fileURL: URL, storagePath: String) async throws {
        guard let data = try? Data(contentsOf: fileURL) else {
            throw NSError(domain: "Hoist", code: 1, userInfo: [NSLocalizedDescriptionKey: "Archivo local no encontrado: \(fileURL.lastPathComponent)"])
        }
        do {
            try await client.uploadFile(bucket: HoistConst.bucket, path: storagePath, data: data)
        } catch APIError.http(let status, let body) where status == 409 || (status == 400 && (body.localizedCaseInsensitiveContains("duplicate") || body.localizedCaseInsensitiveContains("already exists"))) { }
    }
}
