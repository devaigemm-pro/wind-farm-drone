import Foundation

struct AuthResponseDTO: Decodable {
    let accessToken: String
    let refreshToken: String
    let expiresAt: Int64
    let user: AuthUserDTO

    enum CodingKeys: String, CodingKey {
        case accessToken = "access_token"
        case refreshToken = "refresh_token"
        case expiresAt = "expires_at"
        case user
    }
}

struct AuthUserDTO: Decodable {
    let id: String
    let email: String?
}

struct ProfileDTO: Decodable {
    let id: String
    let email: String?
    let fullName: String?
    let role: String?

    enum CodingKeys: String, CodingKey {
        case id, email, role
        case fullName = "full_name"
    }
}

struct CampaignDTO: Decodable {
    let id: String
    let name: String?
    let status: String?
    let createdBy: String?
    let windFarmId: String?
    let windFarmName: String?
    let createdAt: String?

    enum CodingKeys: String, CodingKey {
        case id, name, status
        case createdBy = "created_by"
        case windFarmId = "wind_farm_id"
        case windFarmName = "wind_farm_name"
        case createdAt = "created_at"
    }
}
