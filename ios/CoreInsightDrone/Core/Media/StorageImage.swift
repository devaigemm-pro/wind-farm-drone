import SwiftUI

/// Caché en memoria de imágenes descargadas de Storage.
final class ImageCache: @unchecked Sendable {
    static let shared = ImageCache()
    private let cache = NSCache<NSString, UIImage>()
    init() { cache.totalCostLimit = 120 * 1024 * 1024 }
    func get(_ key: String) -> UIImage? { cache.object(forKey: key as NSString) }
    func set(_ key: String, _ img: UIImage) {
        cache.setObject(img, forKey: key as NSString, cost: Int(img.size.width * img.size.height * 4))
    }
}

/// Imagen de Supabase Storage con autenticación (funciona en buckets públicos y privados).
/// `localFile` tiene prioridad (foto aún no subida).
struct StorageImage: View {
    let bucket: String
    let path: String?
    var localFile: String? = nil
    var contentMode: ContentMode = .fill
    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        ZStack {
            Color(.secondarySystemBackground)
            if let image {
                Image(uiImage: image).resizable().aspectRatio(contentMode: contentMode)
            } else if failed {
                Image(systemName: "photo").foregroundStyle(.secondary)
            } else {
                ProgressView()
            }
        }
        .clipped()
        .task(id: "\(localFile ?? "")|\(path ?? "")") { await load() }
    }

    private func load() async {
        if let localFile, let img = UIImage(contentsOfFile: PhotoStore.url(for: localFile).path) { image = img; return }
        guard let path, !path.isEmpty else { failed = true; return }
        let key = "\(bucket)/\(path)"
        if let c = ImageCache.shared.get(key) { image = c; return }
        do {
            let data = try await SupabaseClient.shared.downloadFile(bucket: bucket, path: path)
            if let img = UIImage(data: data) { ImageCache.shared.set(key, img); image = img } else { failed = true }
        } catch { failed = true }
    }
}
