import Foundation

final class CampaignRepository {
    private let client = SupabaseClient.shared

    func getCampaigns() async throws -> [Campaign] {
        let (data, http) = try await client.request(
            "rest/v1/campaign",
            query: [URLQueryItem(name: "select", value: "*"),
                    URLQueryItem(name: "order", value: "created_at.desc")]
        )
        guard (200..<300).contains(http.statusCode) else {
            throw APIError.http(status: http.statusCode, body: "Failed to fetch campaigns")
        }
        return try JSONDecoder().decode([CampaignDTO].self, from: data).map(Self.toDomain)
    }

    private static func toDomain(_ dto: CampaignDTO) -> Campaign {
        Campaign(
            id: dto.id,
            name: dto.name ?? "",
            status: CampaignStatus(value: dto.status ?? "awaiting_photos"),
            createdBy: dto.createdBy ?? "",
            windFarmId: dto.windFarmId ?? "",
            windFarmName: dto.windFarmName,
            // Fecha ausente/inválida cae a epoch (centinela), nunca "ahora".
            createdAt: parseDate(dto.createdAt)
        )
    }

    private static func parseDate(_ value: String?) -> Date {
        guard let value else { return Date(timeIntervalSince1970: 0) }
        let withFraction = ISO8601DateFormatter()
        withFraction.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        let plain = ISO8601DateFormatter()
        return withFraction.date(from: value) ?? plain.date(from: value) ?? Date(timeIntervalSince1970: 0)
    }
}
