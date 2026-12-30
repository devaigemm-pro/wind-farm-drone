import SwiftUI

struct RootView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        switch appState.phase {
        case .loggedOut: LoginView()
        case .main: HomeView(role: appState.role, startOnRepair: false).id(appState.role.rawValue)
        case .repair: HomeView(role: appState.role, startOnRepair: true).id(appState.role.rawValue)
        }
    }
}
