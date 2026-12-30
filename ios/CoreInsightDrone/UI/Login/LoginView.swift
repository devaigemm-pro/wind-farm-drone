import SwiftUI

struct LoginView: View {
    @EnvironmentObject var appState: AppState
    @StateObject private var vm = LoginViewModel()
    @State private var email = ""
    @State private var password = ""

    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Image("CoreInsightEye")
                .resizable()
                .scaledToFit()
                .frame(width: 88, height: 92)
            Text("CORE Insight")
                .font(.system(size: 34, weight: .bold))
            Text("Módulo de Captura en Campo")
                .font(.subheadline)
                .foregroundStyle(.secondary)

            VStack(spacing: 12) {
                TextField("Email", text: $email)
                    .textContentType(.username)
                    .keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .textFieldStyle(.roundedBorder)
                SecureField("Contraseña", text: $password)
                    .textContentType(.password)
                    .textFieldStyle(.roundedBorder)
            }
            .frame(maxWidth: 420)

            if let error = vm.error {
                Text(error).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center)
            }

            Button {
                Task { await vm.login(email: email, password: password, appState: appState) }
            } label: {
                if vm.isLoading { ProgressView().frame(maxWidth: .infinity) }
                else { Text("Iniciar sesión").frame(maxWidth: .infinity) }
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(vm.isLoading)
            .frame(maxWidth: 420)
            Spacer()
        }
        .padding(24)
        .background(Color("LoginBackground").ignoresSafeArea())
        .onChange(of: email) { _, _ in vm.error = nil }
        .onChange(of: password) { _, _ in vm.error = nil }
    }
}
