import Foundation

// MARK: - Dominio de Reparación (port de domain/model/Repair.kt)

/// Campaña de reparación (quote aprobado con fila campaign type=repair).
struct RepairCampaign: Codable, Hashable, Identifiable, Sendable {
    let quoteId: String
    let turbineId: String?
    let turbineName: String?
    let windFarmId: String?
    let windFarmName: String?
    let status: String
    let defectCount: Int
    let completedCount: Int
    var id: String { quoteId }

    /// "{parque} {turbina}" o "Turbina" si ambos vacíos (igual que RepairCampaignAdapter).
    var title: String {
        let t = [windFarmName, turbineName].compactMap { $0?.rpTrimmed.rpNilIfEmpty }.joined(separator: " ")
        return t.isEmpty ? "Turbina" : t
    }
}

/// Defecto a reparar (work order) dentro de una campaña.
struct RepairWorkOrder: Codable, Hashable, Identifiable, Sendable {
    let workOrderId: String
    let defectId: String?
    let turbineId: String?
    let turbineName: String?
    let windFarmName: String?
    let bladeSide: String?
    var bladePosition: Int? = nil       // 1=A, 2=B, 3=C
    var bladeSerial: String? = nil      // serial_number de la pala ("id de la pala")
    let defectType: String?
    let defectDescription: String?
    var defectSeverity: Int? = nil
    var defectSide: String? = nil       // LE / TE / SS / PS
    var defectRadius: Double? = nil     // distance_from_root (m)
    var defectCode: String? = nil       // A1, B19… (defect_number o derivado)
    var defectIdentifier: String? = nil // identificador mantenido por la web
    let status: String
    var repairId: String? = nil
    var repairStatus: String? = nil     // in_progress | completed | nil
    var id: String { workOrderId }

    var bladeLabel: String {
        switch bladePosition { case 1: return "A"; case 2: return "B"; case 3: return "C"; default: return "?" }
    }

    /// "{tipo} {código}-{identificador}" (partes vacías omitidas). Ej. "Grieta A27-XYZ".
    var defectDisplayName: String {
        let type = defectTypeLabel(defectType).rpNilIfEmpty
        let numberId = [defectCode?.rpNilIfBlank, defectIdentifier?.rpNilIfBlank].compactMap { $0 }.joined(separator: "-")
        return [type, numberId.rpNilIfEmpty].compactMap { $0 }.joined(separator: " ")
    }
}

func defectTypeLabel(_ type: String?) -> String {
    switch type {
    case "le_erosion": return "Erosión LE"
    case "vortex": return "Vortex"
    case "paint_defect": return "Daños de pintura"
    case "crack": return "Grieta"
    case "delamination": return "Delaminación"
    case "lightning_damage": return "Daño por rayo"
    case "other": return "Otros"
    case nil, "": return "Defecto"
    default: return type!.replacingOccurrences(of: "_", with: " ")
    }
}

/// Foto ya guardada de una etapa (o foto local aún no sincronizada).
struct RepairPhoto: Hashable, Identifiable, Sendable {
    let id: String
    var storagePath: String?       // ruta en bucket (remota)
    var thumbnailPath: String?
    var localFile: String?         // relativo a PhotoStore.directory
    var localThumb: String?
    let filename: String?
    let captureOrder: Int
    var isLocal: Bool { id.hasPrefix(RepairPhoto.localPrefix) }
    static let localPrefix = "local:"
}

enum RepairStatus: String, Codable, Sendable {
    case inProgress = "in_progress", completed
    init(value: String) { self = RepairStatus(rawValue: value) ?? .inProgress }
}

enum RepairStageStatus: String, Codable, Sendable {
    case pending, inProgress = "in_progress", done
    init(value: String) { self = RepairStageStatus(rawValue: value) ?? .pending }
}

struct RepairStage: Codable, Hashable, Identifiable, Sendable {
    let id: String
    let repairId: String
    let stageCode: String
    var stageLabel: String
    var sortOrder: Int
    var note: String?
    var status: RepairStageStatus
    var photoCount: Int = 0
    var z1: Double? = nil
    var z2: Double? = nil
    var optional: Bool = false
    var enabled: Bool = true
}

struct Repair: Codable, Hashable, Identifiable, Sendable {
    let id: String
    let workOrderId: String
    let defectId: String?
    let turbineId: String?
    let technicianId: String?
    var status: RepairStatus
    var currentStage: String?
    var stages: [RepairStage] = []
}

struct RepairStageCatalog: Sendable {
    let code: String
    let label: String
    let sortOrder: Int
    var optional: Bool = false
}

/// Catálogo fijo de etapas. Fuente de verdad de labels/optional (el valor sembrado en BD puede estar viejo).
enum RepairStages {
    static let all: [RepairStageCatalog] = [
        .init(code: "etiqueta", label: "Etiqueta", sortOrder: 1),
        .init(code: "analisis_falla", label: "Análisis de daño", sortOrder: 2),
        .init(code: "saneado", label: "Saneado", sortOrder: 3),
        // Grupo opcional "Laminación interior"
        .init(code: "lam_int", label: "Laminación interior", sortOrder: 4, optional: true),
        .init(code: "lam_int_vacio", label: "Sistema de vacío", sortOrder: 5, optional: true),
        .init(code: "lam_int_manta", label: "Manta térmica inicio postcurado", sortOrder: 6, optional: true),
        .init(code: "lam_int_resultado", label: "Resultado postcurado laminación", sortOrder: 7, optional: true),
        .init(code: "lam_int_ajuste", label: "Ajuste de laminación interior", sortOrder: 8, optional: true),
        // Grupo opcional "Instalación de núcleo"
        .init(code: "nucleo", label: "Instalación de núcleo", sortOrder: 9, optional: true),
        .init(code: "nucleo_vacio", label: "Sistema de vacío", sortOrder: 10, optional: true),
        .init(code: "nucleo_manta", label: "Manta térmica inicio post-curado", sortOrder: 11, optional: true),
        .init(code: "nucleo_resultado", label: "Resultado post-curado núcleo", sortOrder: 12, optional: true),
        .init(code: "nucleo_ajuste", label: "Ajuste de núcleo", sortOrder: 13, optional: true),
        .init(code: "laminacion", label: "Laminación exterior", sortOrder: 14),
        .init(code: "sistema_vacio", label: "Sistema de vacío", sortOrder: 15),
        .init(code: "manta_termica", label: "Manta térmica inicio postcurado", sortOrder: 16),
        .init(code: "resultado_laminacion", label: "Resultado de laminación", sortOrder: 17),
        .init(code: "ajuste_post_laminado", label: "Ajustado de superficie post laminado", sortOrder: 18),
        .init(code: "aplicacion_filler", label: "Aplicación de filler", sortOrder: 19),
        .init(code: "ajuste_post_filler", label: "Ajustado de superficie post filler", sortOrder: 20),
        .init(code: "pintura_primera_mano", label: "Aplicación de pintura", sortOrder: 21)
    ]
    static let laminacionInteriorCodes = ["lam_int", "lam_int_vacio", "lam_int_manta", "lam_int_resultado", "lam_int_ajuste"]
    static let nucleoCodes = ["nucleo", "nucleo_vacio", "nucleo_manta", "nucleo_resultado", "nucleo_ajuste"]
    static let optionalHeaders = ["lam_int", "nucleo"]

    static func catalog(_ code: String) -> RepairStageCatalog? { all.first { $0.code == code } }

    static func groupHeader(for code: String) -> String? {
        if laminacionInteriorCodes.contains(code) { return "lam_int" }
        if nucleoCodes.contains(code) { return "nucleo" }
        return nil
    }

    static func groupCodes(forHeader header: String) -> [String]? {
        switch header {
        case "lam_int": return laminacionInteriorCodes
        case "nucleo": return nucleoCodes
        default: return nil
        }
    }

    /// Numeración VISIBLE (no el sort_order físico): cada grupo opcional cuenta como una etapa (4 y 5)
    /// con sub-números 4.1–4.4 / 5.1–5.4; las obligatorias siguientes continúan 6..13.
    static func displayNumber(_ code: String?, sortOrder: Int?) -> String {
        switch code {
        case "etiqueta": return "1"
        case "analisis_falla": return "2"
        case "saneado": return "3"
        case "lam_int": return "4"
        case "lam_int_vacio": return "4.1"
        case "lam_int_manta": return "4.2"
        case "lam_int_resultado": return "4.3"
        case "lam_int_ajuste": return "4.4"
        case "nucleo": return "5"
        case "nucleo_vacio": return "5.1"
        case "nucleo_manta": return "5.2"
        case "nucleo_resultado": return "5.3"
        case "nucleo_ajuste": return "5.4"
        case "laminacion": return "6"
        case "sistema_vacio": return "7"
        case "manta_termica": return "8"
        case "resultado_laminacion": return "9"
        case "ajuste_post_laminado": return "10"
        case "aplicacion_filler": return "11"
        case "ajuste_post_filler": return "12"
        case "pintura_primera_mano": return "13"
        default: return sortOrder.map(String.init) ?? ""
        }
    }

    /// Etapas visibles: obligatorias siempre; header opcional siempre (bloqueado si !enabled);
    /// sub-etapas solo si su header está habilitado (sin importar su propio flag).
    static func visible(_ stages: [RepairStage]) -> [RepairStage] {
        func headerEnabled(_ code: String) -> Bool { stages.contains { $0.stageCode == code && $0.enabled } }
        return stages.filter { st in
            if !st.optional { return true }
            if optionalHeaders.contains(st.stageCode) { return true }
            if let h = groupHeader(for: st.stageCode) { return headerEnabled(h) }
            return false
        }
    }

    /// Header opcional aún sin habilitar: visible con candado, no navegable.
    static func isLocked(_ st: RepairStage) -> Bool { st.optional && !st.enabled }

    /// Re-aplica reglas de negocio sobre una etapa (label/optional del catálogo; obligatorias siempre enabled).
    static func normalized(_ s: RepairStage) -> RepairStage {
        var s = s
        let cat = catalog(s.stageCode)
        if let cat { s.stageLabel = cat.label }
        let isOpt = cat?.optional ?? s.optional
        s.optional = isOpt
        s.enabled = isOpt ? s.enabled : true
        return s
    }
}

// MARK: - Agrupación de defectos por pala (DefectListItem.kt)

enum DefectListItem: Identifiable, Hashable {
    case bladeHeader(key: String, label: String, count: Int, expanded: Bool)
    case defect(RepairWorkOrder)
    var id: String {
        switch self {
        case .bladeHeader(let key, _, _, _): return "h-\(key)"
        case .defect(let wo): return "d-\(wo.workOrderId)"
        }
    }
}

extension RepairWorkOrder {
    /// Letra de la pala: preferir la del defect_number ("B19" → "B"); si no, la posición.
    fileprivate var groupingLetter: String {
        if let f = defectCode?.rpTrimmed.first?.uppercased(), ["A", "B", "C"].contains(f) { return f }
        return bladeLabel
    }
    /// Orden natural por número del código ("A38" → 38).
    fileprivate var codeNumber: Int {
        let digits = (defectCode?.rpTrimmed ?? "").drop { !$0.isNumber }
        return Int(digits) ?? Int.max
    }
}

func groupDefectsByBlade(_ workOrders: [RepairWorkOrder], expanded: Set<String>) -> [DefectListItem] {
    let order = ["A": 0, "B": 1, "C": 2, "?": 3]
    var items: [DefectListItem] = []
    let groups = Dictionary(grouping: workOrders, by: { $0.groupingLetter })
    for (label, list) in groups.sorted(by: { (order[$0.key] ?? 99) < (order[$1.key] ?? 99) }) {
        let serial = list.compactMap { $0.bladeSerial?.rpNilIfBlank }.first
        let header = serial != nil ? "PALA Nº \(serial!)" : "PALA \(label)"
        let isOpen = expanded.contains(label)
        items.append(.bladeHeader(key: label, label: header, count: list.count, expanded: isOpen))
        if isOpen {
            list.sorted { $0.codeNumber < $1.codeNumber }.forEach { items.append(.defect($0)) }
        }
    }
    return items
}

// MARK: - Helpers

extension String {
    var rpTrimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
    var rpNilIfEmpty: String? { isEmpty ? nil : self }
    var rpNilIfBlank: String? { rpTrimmed.isEmpty ? nil : self }
}

/// Parseo/formato de Z1/Z2 (acepta coma decimal).
enum RepairZ {
    static func parse(_ s: String) -> Double? { Double(s.rpTrimmed.replacingOccurrences(of: ",", with: ".")) }
    static func format(_ v: Double) -> String { v == v.rounded() && abs(v) < 1e15 ? String(Int64(v)) : String(v) }
    static func midpoint(_ z1: String, _ z2: String) -> Double? {
        guard let a = parse(z1), let b = parse(z2) else { return nil }
        return (a + b) / 2
    }
}
