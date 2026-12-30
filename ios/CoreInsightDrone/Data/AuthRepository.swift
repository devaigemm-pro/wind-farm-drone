import Foundation

enum AuthError: LocalizedError {
    case invalidCredentials
    case roleNotAllowed(String)
    case noConnection
    case other(String)

    var errorDescription: String? {
        switch self {
        case .invalidCredentials: return "Email o contraseña incorrectos"
        case .roleNotAllowed: return "Solo inspectores y administradores pueden acceder"
        case .noConnection: return "Sin conexión. Verifica tu red o inicia sesión offline si ya has entrado antes."
        case .other(let m): return m
        }
    }
}

final class AuthRepository {
    private let client = SupabaseClient.shared
    private let tokens = TokenStorage.shared

    func login(email: String, password: String) async throws -> AuthSession {
        let body = try JSONEncoder().encode(["email": email, "password": password])
        let data: Data, http: HTTPURLResponse
        do {
            (data, http) = try await client.request(
                "auth/v1/token",
                method: "POST",
                query: [URLQueryItem(name: "grant_type", value: "password")],
                body: body,
                authenticated: false
            )
        } catch let e as URLError where Self.isConnectivity(e) {
            throw AuthError.noConnection
        }
        guard (200..<300).contains(http.statusCode) else {
            if http.statusCode == 400 || http.statusCode == 401 { throw AuthError.invalidCredentials }
            throw AuthError.other("Login failed: \(http.statusCode)")
        }
        let auth = try JSONDecoder().decode(AuthResponseDTO.self, from: data)

        // Guardar tokens PRIMERO para que las llamadas siguientes vayan autenticadas.
        tokens.accessToken = auth.accessToken
        tokens.refreshToken = auth.refreshToken
        tokens.expiresAt = auth.expiresAt
        tokens.userId = auth.user.id
        tokens.userEmail = email
        guard tokens.accessToken == auth.accessToken else {
            throw AuthError.other("No se pudo guardar la sesión en el Keychain (código \(tokens.lastWriteError ?? 0))")
        }

        let profile: UserProfile
        do {
            profile = try await getProfile(userId: auth.user.id)
        } catch {
            tokens.clear()
            throw error
        }
        guard profile.role.canOperateDrone || profile.role.canRepair else {
            tokens.clear()
            throw AuthError.roleNotAllowed(profile.role.rawValue)
        }
        tokens.userRole = profile.role.rawValue
        return AuthSession(user: profile)
    }

    func getProfile(userId: String) async throws -> UserProfile {
        let (data, http) = try await client.request(
            "rest/v1/profiles",
            query: [URLQueryItem(name: "id", value: "eq.\(userId)"), URLQueryItem(name: "select", value: "*")]
        )
        guard (200..<300).contains(http.statusCode) else {
            throw AuthError.other("Profile fetch failed: \(http.statusCode)")
        }
        guard let dto = try JSONDecoder().decode([ProfileDTO].self, from: data).first else {
            throw AuthError.other("Perfil no encontrado para el usuario \(userId). Revisa que exista en la tabla profiles de este entorno (prod).")
        }
        return UserProfile(id: dto.id, email: dto.email ?? "", fullName: dto.fullName,
                           role: UserRole(value: dto.role ?? "viewer"))
    }

    /// Sesión con token vigente (auto-login).
    func currentSession() -> AuthSession? {
        guard tokens.hasValidToken() else { return nil }
        return storedSession()
    }

    /// Sesión guardada de un login previo aunque el token haya vencido (modo offline).
    func offlineSession() -> AuthSession? { tokens.hasStoredSession() ? storedSession() : nil }

    private func storedSession() -> AuthSession? {
        guard let id = tokens.userId else { return nil }
        return AuthSession(user: UserProfile(
            id: id, email: tokens.userEmail ?? "", fullName: nil,
            role: UserRole(value: tokens.userRole ?? "viewer")))
    }

    func logout() async {
        if tokens.accessToken != nil {
            _ = try? await client.request("auth/v1/logout", method: "POST")
        }
        tokens.clear()
    }

    static func isConnectivity(_ e: URLError) -> Bool {
        [.notConnectedToInternet, .networkConnectionLost, .cannotFindHost,
         .cannotConnectToHost, .timedOut, .dnsLookupFailed].contains(e.code)
    }
}
