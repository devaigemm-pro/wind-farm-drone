import SwiftUI
import PhotosUI

struct CleaningDetailView: View {
    @StateObject private var vm: CleaningDetailViewModel
    @Environment(\.dismiss) private var dismiss

    @StateObject private var camera = CameraHandle()
    @State private var pickerItems: [PhotosPickerItem] = []
    @State private var showGalleryPicker = false
    @State private var viewing: CleaningPhotoItem?
    @State private var photoToDelete: CleaningPhotoItem?
    @State private var showFinalizeConfirm = false
    @State private var banner: String?

    init(campaign: CleaningCampaign) {
        _vm = StateObject(wrappedValue: CleaningDetailViewModel(campaignId: campaign.campaignId, turbineName: campaign.title))
    }

    var body: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()
            if vm.cleaning == nil {
                if vm.isLoading { ProgressView() }
                else { Text("No se pudo cargar la limpieza").foregroundStyle(CleaningTheme.onSurfaceVariant) }
            } else {
                CaptureSplit(handle: camera, showsCamera: !vm.isReadOnly, enabled: vm.canCapture, onCapture: { vm.addPhoto($0) }) { content }
            }
            if vm.isCapturing { ProgressView().padding(20).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12)) }
            if let viewing {
                CleaningPhotoViewer(photo: viewing) { self.viewing = nil }.transition(.opacity)
            }
            if let banner {
                VStack { Spacer()
                    Text(banner).font(.system(size: 14)).foregroundStyle(.white)
                        .padding(12).background(Color.black.opacity(0.85), in: RoundedRectangle(cornerRadius: 10))
                        .padding(.bottom, 90)
                }.transition(.opacity)
            }
        }
        .navigationTitle(vm.turbineName)
        .navigationBarTitleDisplayMode(.inline)
        .photosPicker(isPresented: $showGalleryPicker, selection: $pickerItems, maxSelectionCount: 0, matching: .images)
        .onChange(of: pickerItems) { _, items in importItems(items) }
        .alert("Finalizar Limpieza", isPresented: $showFinalizeConfirm) {
            Button("Cancelar", role: .cancel) {}
            Button("Finalizar") { vm.finalizeCleaning() }
        } message: { Text("Se cerrará la limpieza. ¿Continuar?") }
        .alert("Eliminar foto", isPresented: Binding(get: { photoToDelete != nil }, set: { if !$0 { photoToDelete = nil } })) {
            Button("Cancelar", role: .cancel) { photoToDelete = nil }
            Button("Eliminar", role: .destructive) { if let p = photoToDelete { vm.deleteZonePhoto(p) }; photoToDelete = nil }
        } message: { Text("¿Eliminar esta foto de la zona?") }
        .alert("Aviso", isPresented: Binding(get: { vm.error != nil }, set: { if !$0 { vm.clearError() } })) {
            Button("OK", role: .cancel) { vm.clearError() }
        } message: { Text(vm.error ?? "") }
        .onChange(of: vm.finalized) { _, done in
            guard done else { return }
            banner = vm.finalizedOffline ? "Limpieza finalizada. Se sincronizará al recuperar conexión." : "Limpieza finalizada"
            let delay: UInt64 = vm.finalizedOffline ? 1_800_000_000 : 600_000_000
            Task { try? await Task.sleep(nanoseconds: delay); dismiss() }
        }
    }

    // MARK: Contenido

    private var content: some View {
        VStack(spacing: 0) {
            header
            if vm.isReadOnly {
                zonesList.frame(height: 220)
                Divider()
                reviewGrid
            } else {
                thumbStrip
                zonesList
            }
            bottomBar
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text("\(vm.isReadOnly ? "Revisión · " : "")\(vm.currentZone?.zoneLabel ?? "")")
                .font(.system(size: 18, weight: .bold)).foregroundStyle(CleaningTheme.onSurface)
            Text("Zona \(vm.capturablePosition) de \(vm.capturableTotal) · \(vm.currentZone?.photoCount ?? 0) fotos · \(vm.turbineName)")
                .font(.system(size: 12)).foregroundStyle(CleaningTheme.onSurfaceVariant)
            if vm.pendingSync > 0 {
                Text(vm.pendingSync == 1 ? "Sincronizando… 1 foto por cargar y enlazar"
                                         : "Sincronizando… \(vm.pendingSync) fotos por cargar y enlazar")
                    .font(.system(size: 11)).foregroundStyle(CleaningTheme.statusYellow)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16).padding(.vertical, 10)
    }

    /// Tira de miniaturas de la zona actual (modo edición). Toque = ver; X = eliminar.
    @ViewBuilder private var thumbStrip: some View {
        if let zone = vm.currentZone, zone.capturable, !vm.zonePhotos.isEmpty, vm.thumbStripVisible {
            VStack(alignment: .leading, spacing: 6) {
                Text("FOTOS DE ESTA ZONA")
                    .font(.system(size: 11, weight: .semibold)).tracking(0.9)
                    .foregroundStyle(CleaningTheme.onSurfaceVariant)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(vm.zonePhotos) { p in
                            CleaningPhotoThumb(photo: p, onTap: { viewing = p }, onDelete: { photoToDelete = p })
                        }
                    }
                }
            }
            .padding(.horizontal, 16).padding(.bottom, 8)
        }
    }

    /// Lista de zonas. Los encabezados no son navegables. Auto-scroll solo cuando cambia la selección.
    private var zonesList: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 2) {
                    Text("ZONAS")
                        .font(.system(size: 11, weight: .semibold)).tracking(0.9)
                        .foregroundStyle(CleaningTheme.onSurfaceVariant)
                        .padding(.horizontal, 8).padding(.bottom, 4)
                    ForEach(Array(vm.visibleZones.enumerated()), id: \.element.zoneCode) { i, z in
                        CleaningZoneRowView(zone: z, selected: i == vm.currentZoneIndex)
                            .id(z.zoneCode)
                            .onTapGesture { if z.capturable { vm.goToZone(i) } }
                    }
                }
                .padding(12)
            }
            .background(CleaningTheme.surfaceVariant)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .padding(.horizontal, 12)
            .onChange(of: vm.currentZoneIndex) { _, i in
                guard let z = vm.visibleZones.indices.contains(i) ? vm.visibleZones[i] : nil else { return }
                withAnimation { proxy.scrollTo(z.zoneCode, anchor: .center) }
            }
        }
    }

    /// Galería de revisión (3 columnas) de la zona seleccionada.
    private var reviewGrid: some View {
        ScrollView {
            if !vm.photosLoading && vm.zonePhotos.isEmpty {
                Text("Esta zona no tiene fotos")
                    .font(.system(size: 13)).foregroundStyle(CleaningTheme.onSurfaceVariant)
                    .frame(maxWidth: .infinity).padding(.top, 40)
            } else {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 3), spacing: 6) {
                    ForEach(vm.zonePhotos) { p in
                        CleaningPhotoThumb(photo: p, size: (UIScreen.main.bounds.width - 32 - 12) / 3, onTap: { viewing = p })
                    }
                }
                .padding(16)
            }
        }
    }

    private var bottomBar: some View {
        VStack(spacing: 10) {
            if !vm.isReadOnly {
                HStack(spacing: 10) {
                    Button { showGalleryPicker = true } label: {
                        Image(systemName: "photo.on.rectangle").frame(width: 48, height: 44)
                    }
                    .buttonStyle(CleaningFilledButton())
                    .accessibilityLabel("Adjuntar desde galería")
                    Button { camera.shoot() } label: {
                        Label("Capturar", systemImage: "camera.fill").frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(CleaningFilledButton())
                }
                .disabled(!vm.canCapture)
            }
            HStack {
                Button { vm.previousZone() } label: { Label("Anterior", systemImage: "backward.fill").frame(minHeight: 44) }
                    .buttonStyle(CleaningFilledButton())
                    .disabled(vm.isFirstZone)
                Spacer()
                if vm.isLastZone && !vm.isReadOnly {
                    Button { showFinalizeConfirm = true } label: { Text("Finalizar Limpieza").frame(minHeight: 44) }
                        .buttonStyle(CleaningFilledButton())
                        .disabled(vm.isCapturing || vm.isFinalizing)
                } else if !vm.isLastZone {
                    Button { vm.nextZone() } label: {
                        HStack(spacing: 6) { Text("Siguiente"); Image(systemName: "forward.fill") }.frame(minHeight: 44)
                    }
                    .buttonStyle(CleaningFilledButton())
                    .disabled(vm.isCapturing && !vm.isReadOnly)
                }
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 10)
        .background(.bar)
    }

    // MARK: Importar de la fototeca (varias, en orden)

    private func importItems(_ items: [PhotosPickerItem]) {
        guard !items.isEmpty else { return }
        Task {
            for item in items {
                if let d = try? await item.loadTransferable(type: Data.self), let j = PhotoStore.jpeg(from: d) {
                    vm.addPhoto(j)
                } else {
                    vm.importFailed("No se pudo leer la imagen seleccionada")
                }
            }
            pickerItems = []
        }
    }
}

private struct CleaningFilledButton: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(.white)
            .padding(.horizontal, 14)
            .background(CleaningTheme.primary.opacity(enabled ? (configuration.isPressed ? 0.8 : 1) : 0.4),
                        in: RoundedRectangle(cornerRadius: 8))
    }
}
