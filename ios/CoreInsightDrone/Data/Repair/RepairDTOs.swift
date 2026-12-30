import Foundation

// MARK: - DTOs PostgREST (port de data/remote/dto/RepairDtos.kt)

/// PostgREST puede devolver un embed 1-1 como objeto o como arreglo: acepta ambos.
struct RepOneOrMany<T: Decodable>: Decodable {
    let value: T?
    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { value = nil }
        else if let one = try? c.decode(T.self) { value = one }
        else if let many = try? c.decode([T].self) { value = many.first }
        else { value = nil }
    }
}

struct RepTurbineRefDTO: Decodable {
    let name: String?
    let windFarmId: String?
    enum CodingKeys: String, CodingKey { case name; case windFarmId = "wind_farm_id" }
}

struct RepWindFarmRefDTO: Decodable { let name: String? }

struct RepBladeRefDTO: Decodable {
    let position: Int?
    let serialNumber: String?
    enum CodingKeys: String, CodingKey { case position; case serialNumber = "serial_number" }
}
struct RepInspectionRefDTO: Decodable {
    let blade: RepBladeRefDTO?
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        blade = (try? c.decodeIfPresent(RepOneOrMany<RepBladeRefDTO>.self, forKey: .blade))?.value
    }
    enum CodingKeys: String, CodingKey { case blade }
}
struct RepDefectRefDTO: Decodable {
    let type: String?
    let description: String?
    let severity: Int?
    let side: String?
    let distanceFromRoot: Double?
    let inspection: RepInspectionRefDTO?
    enum CodingKeys: String, CodingKey {
        case type, description, severity, side, inspection
        case distanceFromRoot = "distance_from_root"
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        type = try? c.decodeIfPresent(String.self, forKey: .type)
        description = try? c.decodeIfPresent(String.self, forKey: .description)
        severity = try? c.decodeIfPresent(Int.self, forKey: .severity)
        side = try? c.decodeIfPresent(String.self, forKey: .side)
        distanceFromRoot = try? c.decodeIfPresent(Double.self, forKey: .distanceFromRoot)
        inspection = (try? c.decodeIfPresent(RepOneOrMany<RepInspectionRefDTO>.self, forKey: .inspection))?.value
    }
}

struct RepRepairDTO: Decodable {
    let id: String
    let workOrderId: String?
    let defectId: String?
    let turbineId: String?
    let technicianId: String?
    let status: String?
    let currentStage: String?
    enum CodingKeys: String, CodingKey {
        case id, status
        case workOrderId = "work_order_id", defectId = "defect_id", turbineId = "turbine_id"
        case technicianId = "technician_id", currentStage = "current_stage"
    }
}

struct RepWorkOrderDTO: Decodable {
    let id: String
    let quoteId: String?
    let defectId: String?
    let turbineId: String?
    let bladeSide: String?
    let status: String?
    let turbine: RepTurbineRefDTO?
    let defect: RepDefectRefDTO?
    let repair: RepRepairDTO?
    enum CodingKeys: String, CodingKey {
        case id, status, turbine, defect, repair
        case quoteId = "quote_id", defectId = "defect_id", turbineId = "turbine_id", bladeSide = "blade_side"
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        quoteId = try? c.decodeIfPresent(String.self, forKey: .quoteId)
        defectId = try? c.decodeIfPresent(String.self, forKey: .defectId)
        turbineId = try? c.decodeIfPresent(String.self, forKey: .turbineId)
        bladeSide = try? c.decodeIfPresent(String.self, forKey: .bladeSide)
        status = try? c.decodeIfPresent(String.self, forKey: .status)
        turbine = (try? c.decodeIfPresent(RepOneOrMany<RepTurbineRefDTO>.self, forKey: .turbine))?.value
        defect = (try? c.decodeIfPresent(RepOneOrMany<RepDefectRefDTO>.self, forKey: .defect))?.value
        repair = (try? c.decodeIfPresent(RepOneOrMany<RepRepairDTO>.self, forKey: .repair))?.value
    }
}

struct RepCampaignRowDTO: Decodable {
    let id: String
    let name: String?
    let status: String?
    let quoteId: String?
    let turbineId: String?
    let windFarmId: String?
    let turbine: RepTurbineRefDTO?
    let windFarm: RepWindFarmRefDTO?
    enum CodingKeys: String, CodingKey {
        case id, name, status, turbine
        case quoteId = "quote_id", turbineId = "turbine_id", windFarmId = "wind_farm_id", windFarm = "wind_farm"
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try? c.decodeIfPresent(String.self, forKey: .name)
        status = try? c.decodeIfPresent(String.self, forKey: .status)
        quoteId = try? c.decodeIfPresent(String.self, forKey: .quoteId)
        turbineId = try? c.decodeIfPresent(String.self, forKey: .turbineId)
        windFarmId = try? c.decodeIfPresent(String.self, forKey: .windFarmId)
        turbine = (try? c.decodeIfPresent(RepOneOrMany<RepTurbineRefDTO>.self, forKey: .turbine))?.value
        windFarm = (try? c.decodeIfPresent(RepOneOrMany<RepWindFarmRefDTO>.self, forKey: .windFarm))?.value
    }
}

struct RepStageDTO: Decodable {
    let id: String
    let repairId: String?
    let stageCode: String?
    let stageLabel: String?
    let sortOrder: Int?
    let note: String?
    let status: String?
    let z1: Double?
    let z2: Double?
    let optional: Bool?
    let enabled: Bool?
    enum CodingKeys: String, CodingKey {
        case id, note, status, z1, z2, optional, enabled
        case repairId = "repair_id", stageCode = "stage_code", stageLabel = "stage_label", sortOrder = "sort_order"
    }
}

struct RepDefectNumberDTO: Decodable {
    let id: String
    let defectNumber: String?
    let defectIdentifier: String?
    enum CodingKeys: String, CodingKey {
        case id
        case defectNumber = "defect_number", defectIdentifier = "defect_identifier"
    }
}

struct RepPhotoStageIdDTO: Decodable {
    let repairStageId: String?
    enum CodingKeys: String, CodingKey { case repairStageId = "repair_stage_id" }
}

struct RepPhotoDTO: Decodable {
    let id: String?
    let storagePath: String?
    let thumbnailPath: String?
    let filename: String?
    let captureOrder: Int?
    enum CodingKeys: String, CodingKey {
        case id, filename
        case storagePath = "storage_path", thumbnailPath = "thumbnail_path", captureOrder = "capture_order"
    }
}

// MARK: Requests (los nil se omiten al codificar, igual que Gson)

struct RepCreateRepairRequest: Encodable {
    let workOrderId: String
    let defectId: String?
    let turbineId: String?
    let technicianId: String
    var status = "in_progress"
    enum CodingKeys: String, CodingKey {
        case status
        case workOrderId = "work_order_id", defectId = "defect_id", turbineId = "turbine_id", technicianId = "technician_id"
    }
}

struct RepUpdateRepairRequest: Encodable {
    var currentStage: String? = nil
    var status: String? = nil
    var completedAt: String? = nil
    enum CodingKeys: String, CodingKey { case status; case currentStage = "current_stage", completedAt = "completed_at" }
}

struct RepCreateStageRequest: Encodable {
    let repairId: String
    let stageCode: String
    let stageLabel: String
    let sortOrder: Int
    var status = "pending"
    var optional: Bool
    var enabled: Bool
    enum CodingKeys: String, CodingKey {
        case status, optional, enabled
        case repairId = "repair_id", stageCode = "stage_code", stageLabel = "stage_label", sortOrder = "sort_order"
    }
}

struct RepUpdateStageRequest: Codable {
    var note: String? = nil
    var status: String? = nil
    var z1: Double? = nil
    var z2: Double? = nil
    var enabled: Bool? = nil
}

struct RepRegisterPhotoRequest: Encodable {
    let repairId: String
    let repairStageId: String
    let stageCode: String
    let storagePath: String
    let thumbnailPath: String?
    let filename: String
    let captureOrder: Int
    let capturedAt: String?
    enum CodingKeys: String, CodingKey {
        case filename
        case repairId = "repair_id", repairStageId = "repair_stage_id", stageCode = "stage_code"
        case storagePath = "storage_path", thumbnailPath = "thumbnail_path"
        case captureOrder = "capture_order", capturedAt = "captured_at"
    }
}

struct RepUpdateDefectRequest: Encodable { let resolved: Bool }
struct RepUpdateStatusRequest: Encodable { let status: String }
