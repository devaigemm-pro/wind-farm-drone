import Foundation
import UIKit
import SwiftData

/// Archivos de fotos capturadas, persistidos localmente hasta que la cola los sube.
enum PhotoStore {
    static let directory: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("captures", isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        return base
    }()

    static func url(for relative: String) -> URL { directory.appendingPathComponent(relative) }

    /// Guarda JPEG y devuelve el nombre relativo. `name` debe ser único (p. ej. UUID).
    @discardableResult
    static func save(jpeg: Data, name: String = UUID().uuidString + ".jpg") throws -> String {
        try jpeg.write(to: url(for: name), options: .atomic)
        return name
    }

    /// Normaliza cualquier imagen (HEIC, PNG…) a JPEG con orientación correcta.
    static func jpeg(from data: Data, quality: CGFloat = 0.9) -> Data? {
        UIImage(data: data)?.jpegData(compressionQuality: quality)
    }

    /// Miniatura JPEG (lado mayor `maxDimension`).
    static func thumbnail(from jpeg: Data, maxDimension: CGFloat = 320, quality: CGFloat = 0.7) -> Data? {
        guard let img = UIImage(data: jpeg) else { return nil }
        let scale = maxDimension / max(img.size.width, img.size.height)
        guard scale < 1 else { return img.jpegData(compressionQuality: quality) }
        let size = CGSize(width: img.size.width * scale, height: img.size.height * scale)
        let r = UIGraphicsImageRenderer(size: size)
        return r.jpegData(withCompressionQuality: quality) { _ in img.draw(in: CGRect(origin: .zero, size: size)) }
    }

    static func delete(_ relative: String) { try? FileManager.default.removeItem(at: url(for: relative)) }

    /// Borra el archivo solo si ninguna otra operación lo referencia.
    static func deleteIfUnreferenced(_ relative: String, except id: UUID, in context: ModelContext) {
        let others = (try? context.fetch(FetchDescriptor<QueuedOperation>(predicate: #Predicate { $0.id != id && $0.filePath == relative }))) ?? []
        if others.isEmpty { delete(relative) }
    }
}
