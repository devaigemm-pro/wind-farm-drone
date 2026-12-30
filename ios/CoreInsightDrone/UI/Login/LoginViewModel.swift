import Foundation

@MainActor
final class LoginViewModel: ObservableObject {
    @Published var isLoading = false
    @Published var error: String?

    private let auth = AuthRepository()

    func login(email: String, password: String, appState: AppState) async {
        guard !email.trimmingCharacters(in: .whitespaces).isEmpty, !password.isEmpty else {
            error = "Email y contraseña son requeridos"
            return
        }
        isLoading = true
        error = nil
        defer { isLoading = false }
        do {
            let session = try await auth.login(email: email.trimmingCharacters(in: .whitespaces), password: password)
            appState.enter(session)
        } catch let e as URLError where AuthRepository.isConnectivity(e) {
            // Sin red: entrar con la sesión guardada de un login previo.
            if let offline = auth.offlineSession() {
                appState.enter(offline)
            } else {
                error = "Necesitas conexión para iniciar sesión la primera vez."
            }
        } catch AuthError.noConnection {
            if let offline = auth.offlineSession() {
                appState.enter(offline)
            } else {
                error = "Necesitas conexión para iniciar sesión la primera vez."
            }
        } catch {
            self.error = error.localizedDescription
        }
    }
}
