import Foundation

/// Campaña de certificación de polipastos (tabla campaign, type = 'hoist_certification').
struct HoistCertCampaign: Codable, Identifiable, Hashable {
    let campaignId: String
    let name: String?
    let turbineId: String?
    let turbineName: String?
    let windFarmId: String?
    let windFarmName: String?
    let status: String
    var photoCount: Int = 0
    var id: String { campaignId }

    /// "Parque Turbina" o, si no hay, el nombre de la campaña.
    var title: String {
        let t = [windFarmName, turbineName].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " ")
        return t.isEmpty ? (name ?? "Turbina") : t
    }
}

/// Foto de un ítem (remota ya registrada, o local aún en cola).
struct HoistCertPhoto: Identifiable, Hashable {
    let id: String
    let storagePath: String?      // relativo al bucket (remota)
    let thumbnailPath: String?
    let localFile: String?        // relativo a PhotoStore.directory (pendiente de sync)
    let filename: String?
    let captureOrder: Int
    var isLocal: Bool { id.hasPrefix(HoistConst.localPhotoPrefix) }
}

enum HoistCertStatus: String, Codable {
    case open = "hoist_open", inProgress = "hoist_in_progress", done = "hoist_done"
    static func from(_ v: String?) -> HoistCertStatus { v.flatMap(HoistCertStatus.init(rawValue:)) ?? .open }
}

enum HoistItemType: String, Codable {
    case photo, check, measurement
    static func from(_ v: String?) -> HoistItemType { v.flatMap(HoistItemType.init(rawValue:)) ?? .photo }
}

/// Un ítem de la sesión (modelo de runtime enriquecido desde el catálogo).
struct HoistCertItem: Codable, Identifiable, Hashable {
    let itemCode: String
    let itemLabel: String
    let parentCode: String?
    let itemType: HoistItemType
    let capturable: Bool
    let level: Int            // 0 = paso, 1 = subgrupo, 2 = hoja
    let sortOrder: Int
    var passed: Bool? = nil
    var measurementValue: String? = nil
    var measurementUnit: String? = nil
    var photoCount: Int = 0
    var id: String { itemCode }

    var isHeader: Bool { !capturable }

    /// ¿Hoja completa para finalizar? (regla por tipo)
    var isComplete: Bool {
        if !capturable { return true }
        switch itemType {
        case .photo: return photoCount > 0
        case .check: return passed != nil
        case .measurement: return !(measurementValue ?? "").trimmingCharacters(in: .whitespaces).isEmpty
        }
    }
}

struct HoistCert: Codable {
    let id: String            // = campaignId
    let turbineId: String?
    let turbineName: String?
    var status: HoistCertStatus
    var items: [HoistCertItem]
}

enum HoistConst {
    static let bucket = "inspection-photos"
    static let localPhotoPrefix = "local:"
    static let domain = "hoist"
}

struct HoistItemCatalog {
    let code: String
    let label: String
    let parentCode: String?
    let type: HoistItemType
    let capturable: Bool
    let level: Int
    let sortOrder: Int
    var unit: String? = nil
}

/// Árbol fijo de ítems (fuente de verdad de label / tipo / unidad por item_code).
enum HoistCertItems {
    static let all: [HoistItemCatalog] = {
        var list: [HoistItemCatalog] = []
        var order = 0
        func step(_ code: String, _ label: String) {
            list.append(.init(code: code, label: label, parentCode: nil, type: .photo, capturable: false, level: 0, sortOrder: order)); order += 1
        }
        func subgroup(_ code: String, _ label: String, _ parent: String) {
            list.append(.init(code: code, label: label, parentCode: parent, type: .photo, capturable: false, level: 1, sortOrder: order)); order += 1
        }
        func item(_ code: String, _ label: String, _ parent: String, _ type: HoistItemType, unit: String? = nil) {
            list.append(.init(code: code, label: label, parentCode: parent, type: type, capturable: true, level: 2, sortOrder: order, unit: unit)); order += 1
        }

        step("preparativos", "Preparativos")
        item("prep_viento", "Viento inferior a 15 m/s", "preparativos", .photo)
        item("prep_etiqueta_polipasto", "Etiqueta polipasto", "preparativos", .photo)

        step("inspeccion_visual", "Inspección visual y mecánica")
        item("visual_caja_cadena", "Caja de cadena y suspensión", "inspeccion_visual", .check)
        item("visual_gancho", "Gancho", "inspeccion_visual", .check)
        item("visual_goma_plastico", "Piezas de goma y plásticas", "inspeccion_visual", .check)
        item("visual_cable_control", "Cable de control y colgante", "inspeccion_visual", .check)
        item("visual_sin_ruido", "Funcionamiento sin ruido", "inspeccion_visual", .check)
        item("visual_lubricacion_cadena", "Lubricación de cadena", "inspeccion_visual", .check)
        item("visual_nivel_aceite", "Nivel de aceite", "inspeccion_visual", .check)
        item("visual_switch_limite", "Switch de límite de carrera", "inspeccion_visual", .check)

        step("inspeccion_critica", "Inspección crítica")
        item("critica_holgura_freno_020_050", "Verificación holgura de freno entre 0.20mm a 0.50mm", "inspeccion_critica", .measurement, unit: "mm")
        item("critica_holgura_freno_050_100", "Verificación holgura de freno entre 0.50mm a 1mm", "inspeccion_critica", .measurement, unit: "mm")
        item("critica_embrague_inicial", "Pruebas iniciales de conjunto de embrague", "inspeccion_critica", .measurement)
        item("critica_embrague_final", "Pruebas finales de conjunto de embrague", "inspeccion_critica", .measurement)
        subgroup("cadena_carga", "Cadena de carga", "inspeccion_critica")
        item("cadena_sin_desgaste", "Sin desgaste, abrasión, grietas, deformación ni eslabones rígidos", "cadena_carga", .check)
        item("cadena_espesor", "Espesor no inferior al 10%", "cadena_carga", .check)
        item("cadena_alargamiento", "Alargamiento no mayor al 5% o 2% en 11 eslabones", "cadena_carga", .check)
        item("cadena_rueda_guia", "Rueda y guía de cadena sin desgaste excesivo", "cadena_carga", .check)
        subgroup("ojales_aluminio", "Ojales de aluminio fundido", "inspeccion_critica")
        item("ojales_tintas_penetrantes", "Inspección de grietas tintas penetrantes", "ojales_aluminio", .check)
        item("ojales_arandela_seguro", "Reemplazar arandela y seguro", "ojales_aluminio", .check)
        item("ojales_distancia", "Medir distancia de ojales y suspensión (menor a 2mm)", "ojales_aluminio", .check)

        step("verificacion_torques", "Verificación de torques")
        item("torque_caja_cadena", "Caja de cadena y suspensión", "verificacion_torques", .check)
        item("torque_viga_transversal", "Viga transversal", "verificacion_torques", .check)

        step("prueba_carga", "Prueba de carga")
        item("carga_dinamica", "Prueba dinámica", "prueba_carga", .check)
        item("carga_estatica", "Prueba estática (peso patrón)", "prueba_carga", .check)

        step("certificacion_cierre", "Certificación y cierre")
        item("cierre_pegatina", "Pegatina de certificación (verde ó rojo)", "certificacion_cierre", .photo)
        return list
    }()

    static func byCode(_ code: String) -> HoistItemCatalog? { all.first { $0.code == code } }
}
