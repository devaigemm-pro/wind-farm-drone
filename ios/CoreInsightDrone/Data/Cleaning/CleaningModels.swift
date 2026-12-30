import Foundation

// MARK: - Dominio (equivale a domain/model/Cleaning.kt)

/// Campaña de limpieza (tabla campaign, type = 'cleaning'). La crea la web; la app solo la lee,
/// escribe fotos y cambia su estado.
struct CleaningCampaign: Codable, Hashable, Identifiable {
    var campaignId: String
    var name: String?
    var turbineId: String?
    var turbineName: String?
    var windFarmId: String?
    var windFarmName: String?
    var status: String
    var photoCount: Int = 0

    var id: String { campaignId }

    /// "Parque Turbina" (o el nombre de la campaña / "Turbina" si no hay datos).
    var title: String {
        let t = [windFarmName, turbineName]
            .compactMap { $0?.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        if !t.isEmpty { return t }
        return name ?? "Turbina"
    }

    var statusLabel: String {
        switch status {
        case "cleaning_open": return "Abierta"
        case "cleaning_in_progress": return "En progreso"
        case "cleaning_done": return "Finalizada"
        default: return status
        }
    }
}

enum CleaningStatus: String, Codable {
    case open = "cleaning_open"
    case inProgress = "cleaning_in_progress"
    case done = "cleaning_done"
    static func from(_ v: String?) -> CleaningStatus { v.flatMap(CleaningStatus.init(rawValue:)) ?? .open }
}

enum CleaningZoneStatus: String, Codable {
    case pending, inProgress = "in_progress", done
    static func from(_ v: String?) -> CleaningZoneStatus { v.flatMap(CleaningZoneStatus.init(rawValue:)) ?? .pending }
}

/// Una zona de la sesión (modelo de ejecución, enriquecido desde el catálogo).
/// Las zonas contenedoras ("palas", "nacelle") son solo encabezados: `capturable == false`.
struct CleaningZone: Codable, Hashable, Identifiable {
    var zoneCode: String
    var zoneLabel: String
    var parentCode: String?
    var capturable: Bool
    var sortOrder: Int
    var status: CleaningZoneStatus = .pending
    var photoCount: Int = 0

    var id: String { zoneCode }
    var isHeader: Bool { !capturable }
}

/// Limpieza de una campaña: campaña + zonas con conteo de fotos (equivale a `Cleaning` en Android).
struct CleaningDetail: Codable, Hashable {
    var id: String            // = campaignId
    var turbineId: String?
    var turbineName: String?
    var status: CleaningStatus
    var zones: [CleaningZone] = []
}

/// Foto de una zona (remota ya registrada, o local pendiente de sincronizar).
struct CleaningPhotoItem: Hashable, Identifiable {
    static let localPrefix = "local:"
    var id: String
    var storagePath: String?       // ruta relativa al bucket
    var thumbnailPath: String?
    var localFile: String?         // foto local (PhotoStore)
    var localThumb: String?
    var filename: String?
    var captureOrder: Int

    var isLocal: Bool { id.hasPrefix(Self.localPrefix) }
}

/// Catálogo fijo y jerárquico de zonas (fuente de verdad de etiquetas por zone_code).
struct CleaningZoneCatalog {
    let code: String
    let label: String
    let parentCode: String?
    let capturable: Bool
    let sortOrder: Int
}

enum CleaningZones {
    static let all: [CleaningZoneCatalog] = [
        // Palas (contenedor)
        .init(code: "palas", label: "Palas", parentCode: nil, capturable: false, sortOrder: 1),
        .init(code: "palas_a", label: "Pala A", parentCode: "palas", capturable: true, sortOrder: 2),
        .init(code: "palas_b", label: "Pala B", parentCode: "palas", capturable: true, sortOrder: 3),
        .init(code: "palas_c", label: "Pala C", parentCode: "palas", capturable: true, sortOrder: 4),
        // Nacelle (contenedor)
        .init(code: "nacelle", label: "Nacelle", parentCode: nil, capturable: false, sortOrder: 5),
        .init(code: "nacelle_techo", label: "Nacelle · Lado superior (techo)", parentCode: "nacelle", capturable: true, sortOrder: 6),
        .init(code: "nacelle_derecho", label: "Nacelle · Lado derecho", parentCode: "nacelle", capturable: true, sortOrder: 7),
        .init(code: "nacelle_inferior", label: "Nacelle · Lado inferior", parentCode: "nacelle", capturable: true, sortOrder: 8),
        .init(code: "nacelle_izquierdo", label: "Nacelle · Lado izquierdo", parentCode: "nacelle", capturable: true, sortOrder: 9),
        .init(code: "nacelle_trasero", label: "Nacelle · Lado trasero", parentCode: "nacelle", capturable: true, sortOrder: 10),
        // Zonas hoja
        .init(code: "hub", label: "Hub", parentCode: nil, capturable: true, sortOrder: 11),
        .init(code: "torre", label: "Torre", parentCode: nil, capturable: true, sortOrder: 12)
    ]

    static func byCode(_ code: String) -> CleaningZoneCatalog? { all.first { $0.code == code } }
}

// MARK: - DTOs (equivale a CleaningDtos.kt)

struct CleaningTurbineRefDTO: Decodable { let name: String? }
struct CleaningWindFarmRefDTO: Decodable { let name: String? }

struct CleaningCampaignRowDTO: Decodable {
    let id: String
    let name: String?
    let status: String?
    let turbineId: String?
    let windFarmId: String?
    let turbine: CleaningTurbineRefDTO?
    let windFarm: CleaningWindFarmRefDTO?

    enum CodingKeys: String, CodingKey {
        case id, name, status, turbine
        case turbineId = "turbine_id"
        case windFarmId = "wind_farm_id"
        case windFarm = "wind_farm"
    }
}

struct CleaningPhotoZoneCodeDTO: Decodable {
    let zoneCode: String?
    enum CodingKeys: String, CodingKey { case zoneCode = "zone_code" }
}

struct CleaningPhotoDTO: Decodable {
    let id: String?
    let zoneCode: String?
    let storagePath: String?
    let thumbnailPath: String?
    let filename: String?
    let captureOrder: Int?
    let capturedAt: String?

    enum CodingKeys: String, CodingKey {
        case id, filename
        case zoneCode = "zone_code"
        case storagePath = "storage_path"
        case thumbnailPath = "thumbnail_path"
        case captureOrder = "capture_order"
        case capturedAt = "captured_at"
    }
}

struct CleaningRegisterPhotoBody: Encodable {
    let campaignId: String
    let zoneCode: String
    let storagePath: String
    let thumbnailPath: String?
    let filename: String
    let captureOrder: Int
    let capturedAt: String?
    /// metadata inicial = {} (la web maneja selected_for_report, no la app).
    let metadata: [String: String] = [:]

    enum CodingKeys: String, CodingKey {
        case campaignId = "campaign_id", zoneCode = "zone_code", storagePath = "storage_path"
        case thumbnailPath = "thumbnail_path", filename, captureOrder = "capture_order"
        case capturedAt = "captured_at", metadata
    }
}

struct CleaningSetStatusBody: Encodable {
    let campaignId: String
    let status: String
    enum CodingKeys: String, CodingKey { case campaignId = "p_campaign_id", status = "p_status" }
}
