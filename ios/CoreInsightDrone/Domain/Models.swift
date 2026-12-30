import Foundation

enum UserRole: String {
    case inspector, admin, technician, supervisor, viewer

    init(value: String) { self = UserRole(rawValue: value) ?? .viewer }

    var canOperateDrone: Bool { self == .inspector || self == .admin || self == .supervisor }
    var canRepair: Bool { self == .technician || self == .admin || self == .supervisor }
}

struct UserProfile {
    let id: String
    let email: String
    let fullName: String?
    let role: UserRole
}

struct AuthSession {
    let user: UserProfile
}

enum CampaignStatus: String {
    case awaitingPhotos = "awaiting_photos"
    case photosUploaded = "photos_uploaded"
    case annotating
    case repairOpen = "repair_open"
    case completed
    case unknown

    /// Tolerante: valores desconocidos no fallan.
    init(value: String) { self = CampaignStatus(rawValue: value) ?? .unknown }
}

struct Campaign: Identifiable, Hashable {
    let id: String
    let name: String
    let status: CampaignStatus
    let createdBy: String
    let windFarmId: String
    let windFarmName: String?
    let createdAt: Date
}

/// Destino tras el login: técnicos van a reparación, operadores de dron a misión.
enum LoginDestination {
    case main, repair

    static func `for`(_ role: UserRole) -> LoginDestination {
        role.canRepair && !role.canOperateDrone ? .repair : .main
    }
}
