import Foundation

enum APIError: LocalizedError {
    case http(status: Int, body: String)
    case invalidResponse
    case notAuthenticated

    var errorDescription: String? {
        switch self {
        case .http(let status, let body): return "HTTP \(status): \(body)"
        case .invalidResponse: return "Respuesta inválida del servidor"
        case .notAuthenticated: return "No autenticado"
        }
    }
}

/// Cliente REST de Supabase. Equivalente a Retrofit + interceptor + TokenAuthenticator de Android:
/// adjunta apikey/Authorization y, ante 401, refresca el token UNA vez y reintenta.
actor SupabaseClient {
    static let shared = SupabaseClient()

    private let session: URLSession
    private let tokens = TokenStorage.shared
    private var refreshTask: Task<Bool, Never>?

    init(session: URLSession = .shared) { self.session = session }

    // MARK: - Requests

    func request(
        _ path: String,
        method: String = "GET",
        query: [URLQueryItem] = [],
        body: Data? = nil,
        headers: [String: String] = [:],
        authenticated: Bool = true
    ) async throws -> (Data, HTTPURLResponse) {
        let first = try await send(path, method, query, body, headers, authenticated)
        guard first.1.statusCode == 401, authenticated, tokens.refreshToken != nil else { return first }

        let failedToken = tokens.accessToken
        if await refreshIfNeeded(failedToken: failedToken) {
            return try await send(path, method, query, body, headers, authenticated)
        }
        return first
    }

    private func send(
        _ path: String, _ method: String, _ query: [URLQueryItem],
        _ body: Data?, _ headers: [String: String], _ authenticated: Bool
    ) async throws -> (Data, HTTPURLResponse) {
        var comps = URLComponents(url: AppConfig.supabaseURL.appendingPathComponent(path), resolvingAgainstBaseURL: false)!
        if !query.isEmpty { comps.queryItems = query }
        var req = URLRequest(url: comps.url!)
        req.httpMethod = method
        req.httpBody = body
        req.timeoutInterval = 30
        req.setValue(AppConfig.supabaseAnonKey, forHTTPHeaderField: "apikey")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if authenticated, let token = tokens.accessToken {
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        headers.forEach { req.setValue($1, forHTTPHeaderField: $0) }
        let (data, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse else { throw APIError.invalidResponse }
        return (data, http)
    }

    // MARK: - Refresh (serializado: ráfaga de 401 = un solo refresh)

    private func refreshIfNeeded(failedToken: String?) async -> Bool {
        // Otro request ya pudo refrescar mientras esperábamos.
        if let current = tokens.accessToken, current != failedToken { return true }
        if let task = refreshTask { return await task.value }
        let task = Task<Bool, Never> { await self.performRefresh() }
        refreshTask = task
        let ok = await task.value
        refreshTask = nil
        return ok
    }

    private func performRefresh() async -> Bool {
        guard let refresh = tokens.refreshToken else { return false }
        do {
            let body = try JSONEncoder().encode(["refresh_token": refresh])
            let (data, http) = try await send(
                "auth/v1/token", "POST",
                [URLQueryItem(name: "grant_type", value: "refresh_token")],
                body, [:], false
            )
            // El servidor rechazó el refresh token: la sesión murió.
            guard (200..<300).contains(http.statusCode) else {
                tokens.clear()
                return false
            }
            let auth = try JSONDecoder().decode(AuthResponseDTO.self, from: data)
            tokens.accessToken = auth.accessToken
            tokens.refreshToken = auth.refreshToken
            tokens.expiresAt = auth.expiresAt
            return true
        } catch {
            // Error de red: NO es prueba de sesión inválida, se conserva para modo offline.
            return false
        }
    }
}
