import SwiftUI
import PhotosUI

struct HoistDetailView: View {
    let campaign: HoistCertCampaign
    @StateObject private var vm: HoistDetailViewModel
    @Environment(\.dismiss) private var dismiss

    @State private var showItems = false
    @StateObject private var camera = CameraHandle()
    @State private var pickerItems: [PhotosPickerItem] = []
    @State private var lightbox: HoistCertPhoto?
    @State private var photoToDelete: HoistCertPhoto?
    @State private var confirmFinalize = false
    @FocusState private var measurementFocused: Bool

    init(campaign: HoistCertCampaign) {
        self.campaign = campaign
        _vm = StateObject(wrappedValue: HoistDetailViewModel(campaignId: campaign.campaignId, turbineName: campaign.title))
    }

    var body: some View {
        Group {
            if vm.hoist == nil {
                if vm.isLoading { ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity) }
                else { Color.clear }
            } else {
                CaptureSplit(handle: camera, showsCamera: !vm.isReadOnly, enabled: vm.canCapture, onCapture: { vm.addPhoto($0) }) { content }
            }
        }
        .background(Color(.systemBackground))
        .navigationTitle(vm.turbineName)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { measurementFocused = false; showItems = true } label: { Label("Ítems", systemImage: "list.bullet") }
                    .disabled(vm.hoist == nil)
            }
        }
        .task { await vm.start() }
        .hoistToast($vm.toast)
        .sheet(isPresented: $showItems) {
            HoistItemsSheet(vm: vm, isPresented: $showItems)
        }
        .fullScreenCover(item: $lightbox) { photo in HoistPhotoViewer(photo: photo) { lightbox = nil } }
        .alert("Finalizar Certificación", isPresented: $confirmFinalize) {
            Button("Cancelar", role: .cancel) {}
            Button("Finalizar") { measurementFocused = false; vm.finalizeHoist() }
        } message: { Text("Se cerrará la certificación de polipastos. ¿Continuar?") }
        .alert("Eliminar foto", isPresented: Binding(get: { photoToDelete != nil }, set: { if !$0 { photoToDelete = nil } })) {
            Button("Cancelar", role: .cancel) { photoToDelete = nil }
            Button("Eliminar", role: .destructive) { if let p = photoToDelete { vm.deleteItemPhoto(p) }; photoToDelete = nil }
        } message: { Text("¿Eliminar esta foto del ítem?") }
        .onChange(of: pickerItems) { _, new in importPicked(new) }
        .onChange(of: vm.finalized) { _, done in
            guard done else { return }
            Task {
                try? await Task.sleep(nanoseconds: vm.finalizedOffline ? 1_800_000_000 : 600_000_000)
                dismiss()
            }
        }
    }

    // MARK: Contenido

    private var content: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    header
                    if let item = vm.currentItem, item.capturable { typePanel(item) }
                    photosSection
                }
                .padding(16)
            }
            .scrollDismissesKeyboard(.interactively)
            bottomBar
        }
        .toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button("Listo") { measurementFocused = false }
            }
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("\(vm.isReadOnly ? "Revisión · " : "")\(vm.currentItem?.itemLabel ?? "")")
                .font(.title3.weight(.bold)).foregroundStyle(HoistTheme.onSurface)
            let total = vm.items.filter(\.capturable).count
            let pos = vm.items.prefix(vm.currentItemIndex + 1).filter(\.capturable).count
            Text(["Ítem \(pos) de \(total)", vm.turbineName].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.caption).foregroundStyle(HoistTheme.onSurfaceVariant)
            if vm.pendingSync > 0 {
                Text(vm.pendingSync == 1 ? "Sincronizando… 1 foto por cargar y enlazar"
                                         : "Sincronizando… \(vm.pendingSync) fotos por cargar y enlazar")
                    .font(.caption2).foregroundStyle(HoistTheme.yellow)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    // MARK: Panel según tipo

    @ViewBuilder
    private func typePanel(_ item: HoistCertItem) -> some View {
        switch item.itemType {
        case .check:
            HStack(spacing: 12) {
                checkButton("Cumple", selected: item.passed == true, color: HoistTheme.brand) { vm.setCheckPassed(true) }
                checkButton("No cumple", selected: item.passed == false, color: HoistTheme.red) { vm.setCheckPassed(false) }
            }
        case .measurement:
            VStack(alignment: .leading, spacing: 6) {
                Text("Medición").font(.caption).foregroundStyle(HoistTheme.onSurfaceVariant)
                HStack {
                    TextField("Valor", text: Binding(get: { vm.measurementDraft }, set: { vm.updateMeasurementDraft($0) }))
                        .keyboardType(.decimalPad)
                        .focused($measurementFocused)
                        .textFieldStyle(.roundedBorder)
                        .disabled(vm.isReadOnly)
                    if let unit = item.measurementUnit, !unit.isEmpty {
                        Text(unit).font(.body.weight(.bold)).foregroundStyle(HoistTheme.onSurface)
                    }
                }
            }
        case .photo:
            EmptyView()
        }
    }

    private func checkButton(_ title: String, selected: Bool, color: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.body.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44)
                .foregroundStyle(selected ? .white : color)
                .background(selected ? color : color.opacity(0.10), in: RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(color, lineWidth: 1))
                .opacity(selected ? 1 : 0.75)
        }
        .buttonStyle(.plain)
        .disabled(vm.isReadOnly)
    }

    // MARK: Fotos

    @ViewBuilder
    private var photosSection: some View {
        if let item = vm.currentItem, item.capturable {
            if vm.isReadOnly {
                VStack(alignment: .leading, spacing: 8) {
                    Text("FOTOS DE ESTE ÍTEM").font(.caption2.weight(.semibold)).foregroundStyle(HoistTheme.onSurfaceVariant)
                    if !vm.photosLoading && vm.itemPhotos.isEmpty {
                        Text("Este ítem no tiene fotos").font(.footnote).foregroundStyle(HoistTheme.onSurfaceVariant)
                    }
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 3), spacing: 6) {
                        ForEach(vm.itemPhotos) { p in
                            HoistPhotoThumb(photo: p, onTap: { lightbox = p }, onDelete: nil)
                                .aspectRatio(1, contentMode: .fit)
                        }
                    }
                }
            } else if !vm.itemPhotos.isEmpty && vm.thumbStripVisible {
                VStack(alignment: .leading, spacing: 8) {
                    Text("FOTOS DE ESTE ÍTEM").font(.caption2.weight(.semibold)).foregroundStyle(HoistTheme.onSurfaceVariant)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(vm.itemPhotos) { p in
                                HoistPhotoThumb(photo: p, onTap: { lightbox = p }, onDelete: { photoToDelete = p })
                                    .frame(width: 96, height: 96)
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: Barra inferior

    private var bottomBar: some View {
        VStack(spacing: 10) {
            if !vm.isReadOnly {
                HStack(spacing: 10) {
                    Button { camera.shoot() } label: {
                        Label("Capturar", systemImage: "camera.fill").frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.borderedProminent).tint(HoistTheme.brand)
                    .disabled(!vm.canCapture)

                    PhotosPicker(selection: $pickerItems, matching: .images) {
                        Label("Cargar imagen", systemImage: "photo.on.rectangle").frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.bordered).tint(HoistTheme.brand)
                    .disabled(!vm.canCapture)
                }
            }
            HStack(spacing: 10) {
                Button { vm.previousItem() } label: { Text("Anterior").frame(maxWidth: .infinity, minHeight: 44) }
                    .buttonStyle(.bordered).tint(HoistTheme.brand)
                    .disabled(vm.isFirstItem)
                if vm.isLastItem {
                    if !vm.isReadOnly {
                        Button { confirmFinalize = true } label: {
                            Text("Finalizar certificación").frame(maxWidth: .infinity, minHeight: 44)
                        }
                        .buttonStyle(.borderedProminent).tint(HoistTheme.brand)
                        .disabled(vm.isCapturing || vm.isFinalizing || vm.finalized)
                    }
                } else {
                    Button { vm.nextItem() } label: { Text("Siguiente").frame(maxWidth: .infinity, minHeight: 44) }
                        .buttonStyle(.borderedProminent).tint(HoistTheme.brand)
                        .disabled(!vm.isReadOnly && vm.isCapturing)
                }
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 10)
        .background(.bar)
    }

    // MARK: Importar de la fototeca

    private func importPicked(_ picked: [PhotosPickerItem]) {
        guard !picked.isEmpty else { return }
        Task {
            for item in picked {
                if let data = try? await item.loadTransferable(type: Data.self), let jpeg = PhotoStore.jpeg(from: data) {
                    vm.addPhoto(jpeg)
                } else {
                    vm.toast = "No se pudo leer la imagen seleccionada"
                }
            }
            pickerItems = []
        }
    }
}

// MARK: - Miniatura de foto

struct HoistPhotoThumb: View {
    let photo: HoistCertPhoto
    let onTap: () -> Void
    let onDelete: (() -> Void)?

    var body: some View {
        StorageImage(bucket: HoistConst.bucket, path: photo.thumbnailPath ?? photo.storagePath, localFile: photo.localFile)
            .clipShape(RoundedRectangle(cornerRadius: 8))
            .contentShape(Rectangle())
            .onTapGesture(perform: onTap)
            .overlay(alignment: .topTrailing) {
                if let onDelete {
                    Button(action: onDelete) {
                        Image(systemName: "xmark").font(.caption.bold()).foregroundStyle(.white)
                            .padding(6).background(.black.opacity(0.55), in: Circle())
                    }
                    .padding(4)
                }
            }
            .overlay(alignment: .bottomLeading) {
                if photo.isLocal {
                    Image(systemName: "icloud.and.arrow.up").font(.caption2).foregroundStyle(.white)
                        .padding(4).background(.black.opacity(0.55), in: Circle()).padding(4)
                }
            }
    }
}

/// Visor a pantalla completa con botón Cerrar.
struct HoistPhotoViewer: View {
    let photo: HoistCertPhoto
    let onClose: () -> Void
    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            StorageImage(bucket: HoistConst.bucket, path: photo.storagePath, localFile: photo.localFile, contentMode: .fit)
                .background(Color.black)
                .ignoresSafeArea()
            Button("Cerrar", action: onClose)
                .buttonStyle(.borderedProminent).tint(HoistTheme.brand)
                .padding()
        }
    }
}

// MARK: - Lista de ítems (hoja)

struct HoistItemsSheet: View {
    @ObservedObject var vm: HoistDetailViewModel
    @Binding var isPresented: Bool

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                List {
                    ForEach(Array(vm.items.enumerated()), id: \.element.itemCode) { index, item in
                        HoistItemRow(item: item, selected: index == vm.currentItemIndex)
                            .id(item.itemCode)
                            .listRowSeparator(.hidden)
                            .listRowInsets(EdgeInsets(top: 2, leading: 12, bottom: 2, trailing: 12))
                            .contentShape(Rectangle())
                            .onTapGesture {
                                guard item.capturable else { return }   // cabeceras no navegables
                                vm.goToItem(index)
                                isPresented = false
                            }
                    }
                }
                .listStyle(.plain)
                .onAppear {
                    if let code = vm.currentItem?.itemCode { proxy.scrollTo(code, anchor: .center) }
                }
            }
            .navigationTitle("ÍTEMS")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Cerrar") { isPresented = false } } }
        }
        .presentationDetents([.medium, .large])
    }
}

struct HoistItemRow: View {
    let item: HoistCertItem
    let selected: Bool

    var body: some View {
        if item.isHeader {
            // Cabecera de paso (nivel 0) / subgrupo (nivel 1): título en negrita, sin estado.
            Text(item.itemLabel)
                .font(.system(size: item.level == 0 ? 13 : 12, weight: .bold))
                .foregroundStyle(HoistTheme.onSurface.opacity(item.level == 0 ? 0.75 : 0.6))
                .padding(.leading, item.level == 1 ? 12 : 0)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            HStack(spacing: 8) {
                Circle().fill(statusColor).frame(width: 8, height: 8)
                if item.itemType == .photo {
                    Image(systemName: "camera").font(.caption).foregroundStyle(HoistTheme.onSurfaceVariant)
                }
                Text(item.itemLabel).font(.system(size: 13))
                    .foregroundStyle(selected ? HoistTheme.brand : HoistTheme.onSurface)
                    .lineLimit(2)
                Spacer(minLength: 6)
                badge
            }
            .padding(.leading, 28).padding(.trailing, 8).padding(.vertical, 8)
            .background(selected ? HoistTheme.brandContainer : Color.clear, in: RoundedRectangle(cornerRadius: 8))
        }
    }

    private var statusColor: Color {
        if selected { return HoistTheme.yellow }
        return item.isComplete ? HoistTheme.brand : HoistTheme.outline
    }

    @ViewBuilder
    private var badge: some View {
        switch item.itemType {
        case .check:
            if let passed = item.passed { pill(passed ? "Cumple" : "No cumple", passed ? HoistTheme.brand : HoistTheme.red) }
        case .measurement:
            if let v = item.measurementValue, !v.trimmingCharacters(in: .whitespaces).isEmpty {
                let unit = (item.measurementUnit ?? "").isEmpty ? "" : " \(item.measurementUnit!)"
                pill("\(v)\(unit)", HoistTheme.brand)
            }
        case .photo:
            if item.photoCount > 0 { pill("\(item.photoCount)", HoistTheme.brand) }
        }
    }

    private func pill(_ text: String, _ color: Color) -> some View {
        Text(text).font(.system(size: 11, weight: .semibold)).foregroundStyle(.white)
            .padding(.horizontal, 6).padding(.vertical, 1)
            .background(color, in: Capsule())
    }
}
