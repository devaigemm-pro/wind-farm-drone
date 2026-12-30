import Foundation

/// Configuración de entorno. Mismos valores que el flavor `prod` de Android (app/build.gradle.kts).
/// La anon key es pública (publishable), igual que en el APK.
enum AppConfig {
    static let supabaseURL = URL(string: "https://esphlzrzwmzeozjmyvqm.supabase.co")!
    static let supabaseAnonKey = "sb_publishable_zzmHc3HfGDfl6cAvgYbO2Q_575YjS0v"
}
