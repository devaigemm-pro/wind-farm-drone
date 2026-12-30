import SwiftUI

/// Paleta de Limpieza (misma que Android: colors.xml).
enum CleaningTheme {
    static let primary = Color(red: 0x3F / 255, green: 0x7D / 255, blue: 0x58 / 255)        // #3F7D58
    static let onPrimaryContainer = Color(red: 0x0E / 255, green: 0x2A / 255, blue: 0x1B / 255)
    static let statusYellow = Color(red: 0xC9 / 255, green: 0x8A / 255, blue: 0x16 / 255)   // #C98A16
    static let outline = Color(red: 0xD5 / 255, green: 0xDB / 255, blue: 0xD7 / 255)        // #D5DBD7
    static let onSurface = Color(red: 0x15 / 255, green: 0x1A / 255, blue: 0x17 / 255)      // #151A17
    static let onSurfaceVariant = Color(red: 0x5A / 255, green: 0x65 / 255, blue: 0x60 / 255)
    static let surfaceVariant = Color(red: 0xF4 / 255, green: 0xF6 / 255, blue: 0xF5 / 255)
    static let surfaceDim = Color(red: 0xF1 / 255, green: 0xF4 / 255, blue: 0xF2 / 255)
}

/// Fila de zona. Los encabezados contenedores (Palas, Nacelle) son título de grupo, no navegables.
struct CleaningZoneRowView: View {
    let zone: CleaningZone
    let selected: Bool
    var body: some View {
        if zone.isHeader {
            Text(zone.zoneLabel)
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(CleaningTheme.onSurface.opacity(0.7))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.leading, 8).padding(.trailing, 10).padding(.vertical, 8)
        } else {
            HStack(spacing: 10) {
                Circle().fill(dotColor).frame(width: 8, height: 8)
                Text(zone.zoneLabel)
                    .font(.system(size: 13))
                    .foregroundStyle(selected ? CleaningTheme.onPrimaryContainer : CleaningTheme.onSurface)
                    .lineLimit(2)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if zone.photoCount > 0 {
                    Text("\(zone.photoCount)")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(minWidth: 20)
                        .padding(.horizontal, 6).padding(.vertical, 1)
                        .background(CleaningTheme.primary, in: Capsule())
                }
            }
            // Subzonas de un contenedor van sangradas; las hoja (hub, torre) al nivel del encabezado.
            .padding(.leading, zone.parentCode != nil ? 36 : 8).padding(.trailing, 10).padding(.vertical, 8)
            .frame(minHeight: 40)
            .background(selected ? CleaningTheme.primary.opacity(0.18) : Color.clear,
                        in: RoundedRectangle(cornerRadius: 8))
            .contentShape(Rectangle())
        }
    }

    private var dotColor: Color {
        if selected { return CleaningTheme.statusYellow }
        switch zone.status {
        case .done: return CleaningTheme.primary
        case .inProgress: return CleaningTheme.statusYellow
        case .pending: return CleaningTheme.outline
        }
    }
}

/// Miniatura de foto (remota o local pendiente). `onDelete` muestra el botón X de la esquina.
struct CleaningPhotoThumb: View {
    let photo: CleaningPhotoItem
    var size: CGFloat = 72
    var onTap: () -> Void
    var onDelete: (() -> Void)? = nil

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Button(action: onTap) {
                StorageImage(bucket: CleaningSync.bucket,
                             path: photo.thumbnailPath ?? photo.storagePath,
                             localFile: photo.localThumb ?? photo.localFile)
                    .frame(width: size, height: size)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .overlay(alignment: .bottomLeading) {
                        if photo.isLocal {
                            Image(systemName: "arrow.triangle.2.circlepath")
                                .font(.system(size: 10, weight: .bold)).foregroundStyle(.white)
                                .padding(3).background(CleaningTheme.statusYellow, in: Circle()).padding(3)
                        }
                    }
            }
            .buttonStyle(.plain)
            if let onDelete {
                Button(action: onDelete) {
                    Image(systemName: "xmark").font(.system(size: 10, weight: .bold)).foregroundStyle(.white)
                        .padding(5).background(.black.opacity(0.6), in: Circle())
                }
                .buttonStyle(.plain).padding(3)
            }
        }
    }
}

/// Visor a pantalla completa (overlay con botón Cerrar, sin diálogo).
struct CleaningPhotoViewer: View {
    let photo: CleaningPhotoItem
    let onClose: () -> Void
    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            StorageImage(bucket: CleaningSync.bucket, path: photo.storagePath,
                         localFile: photo.localFile, contentMode: .fit)
                .ignoresSafeArea()
            Button(action: onClose) {
                Image(systemName: "xmark").font(.title3.bold()).foregroundStyle(.white)
                    .padding(12).background(.black.opacity(0.5), in: Circle())
            }
            .padding()
        }
        .onTapGesture(perform: onClose)
    }
}
