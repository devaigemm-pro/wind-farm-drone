import SwiftUI

/// Punto de entrada del módulo Polipasto (Certificación de polipastos).
/// Se llama una vez al arrancar la app para registrar los handlers de la cola offline.
enum HoistModule {
    static func register() {
        // App.init corre en el hilo principal; los handlers se registran antes de que arranque el motor.
        MainActor.assumeIsolated { HoistSync.registerHandlers() }
    }
}

/// Vista raíz del módulo Polipasto (se muestra dentro del hub de módulos; sin TabView propio).
struct HoistRootView: View {
    var body: some View {
        NavigationStack {
            HoistCampaignListView()
                .navigationDestination(for: HoistCertCampaign.self) { campaign in
                    HoistDetailView(campaign: campaign)
                }
        }
    }
}

// MARK: - Tema (paridad con colors.xml de Android)

enum HoistTheme {
    static let brand = Color(red: 0x3F / 255, green: 0x7D / 255, blue: 0x58 / 255)          // primary / status_green
    static let brandContainer = Color(red: 0xE3 / 255, green: 0xF0 / 255, blue: 0xE8 / 255)
    static let onSurface = Color(red: 0x15 / 255, green: 0x1A / 255, blue: 0x17 / 255)
    static let onSurfaceVariant = Color(red: 0x5A / 255, green: 0x65 / 255, blue: 0x60 / 255)
    static let outline = Color(red: 0xD5 / 255, green: 0xDB / 255, blue: 0xD7 / 255)
    static let yellow = Color(red: 0xC9 / 255, green: 0x8A / 255, blue: 0x16 / 255)
    static let red = Color(red: 0xBA / 255, green: 0x3A / 255, blue: 0x2E / 255)
}

/// Aviso breve inferior (equivale al Snackbar de Android).
struct HoistToast: ViewModifier {
    @Binding var text: String?
    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let text {
                Text(text)
                    .font(.footnote).foregroundStyle(.white)
                    .multilineTextAlignment(.leading)
                    .padding(.horizontal, 14).padding(.vertical, 10)
                    .background(Color.black.opacity(0.85), in: RoundedRectangle(cornerRadius: 10))
                    .padding(.horizontal, 16).padding(.bottom, 90)
                    .transition(.opacity)
                    .task(id: text) {
                        try? await Task.sleep(nanoseconds: 3_500_000_000)
                        if !Task.isCancelled { withAnimation { self.text = nil } }
                    }
            }
        }
        .animation(.easeInOut(duration: 0.2), value: text)
    }
}
extension View {
    func hoistToast(_ text: Binding<String?>) -> some View { modifier(HoistToast(text: text)) }
}
