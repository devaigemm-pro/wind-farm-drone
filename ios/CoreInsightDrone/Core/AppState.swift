import Foundation

/// Estado global de sesión. Decide si se muestra login o la app (equivale a LoginActivity → Main/Repair).
@MainActor
final class AppState: ObservableObject {
    enum Phase { case loggedOut, main, repair }

    @Published private(set) var phase: Phase = .loggedOut
    @Published private(set) var role: UserRole = .viewer
    private let auth = AuthRepository()

    init() { restoreSession() }

    /// Online con token válido → auto-login. Si venció, se entra con la sesión guardada (offline-first);
    /// el cliente refresca el token solo al primer 401.
    private func restoreSession() {
        if let s = auth.currentSession() ?? auth.offlineSession() { enter(s) }
    }

    func enter(_ session: AuthSession) {
        role = session.user.role
        phase = LoginDestination.for(session.user.role) == .repair ? .repair : .main
    }

    func logout() async {
        await auth.logout()
        phase = .loggedOut
    }
}
