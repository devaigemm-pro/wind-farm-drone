import SwiftUI
import PhotosUI

/// Detalle de reparación (port de RepairDetailFragment): etapas, captura/importación, Z1/Z2, nota,
/// revisión de fotos y finalizar. Layout vertical para iPhone.
struct RepairDetailView: View {
    @StateObject private var vm: RepairDetailViewModel
    @Environment(\.dismiss) private var dismiss

    @StateObject private var camera = CameraHandle()
    @State private var pickerItems: [PhotosPickerItem] = []
    @State private var showStages = true
    @State private var viewerPhoto: RepairPhoto?
    @State private var photoToDelete: RepairPhoto?
    @State private var confirmFinalize = false
    @State private var showError = false

    init(route: RepairDetailRoute) {
        _vm = StateObject(wrappedValue: RepairDetailViewModel(
            repairId: route.repairId, workOrderId: route.workOrderId,
            defectName: route.defectName, defectSide: route.defectSide))
    }

    var body: some View {
        ZStack {
            VStack(spacing: 0) {
                if vm.repair == nil {
                    Spacer()
                    if vm.isLoading { ProgressView() }
                    Spacer()
                } else {
                    header
                    CaptureSplit(handle: camera,
                                 showsCamera: !vm.isReadOnly && !(vm.currentStage.map(RepairStages.isLocked) ?? true),
                                 enabled: !vm.isCapturing && !vm.finalized,
                                 onCapture: { vm.addPhoto(jpeg: $0) }) {
                        VStack(spacing: 0) {
                            ScrollView {
                                VStack(alignment: .leading, spacing: 14) {
                                    stagesPanel
                                    if vm.isDamageAnalysisStage && !vm.isReadOnly { damagePanel }
                                    if !vm.isReadOnly, let st = vm.currentStage, !RepairStages.isLocked(st) { notePanel }
                                    photosSection
                                }
                                .padding()
                            }
                            bottomBar
                        }
                    }
                }
            }
            if let photo = viewerPhoto { photoViewer(photo) }
        }
        .navigationTitle("Reparación")
        .navigationBarTitleDisplayMode(.inline)
        .task { vm.start() }
        .onDisappear { vm.stop() }
        .onChange(of: pickerItems) { _, items in importPhotos(items) }
        .onChange(of: vm.error) { _, e in showError = e != nil }
        .alert("Aviso", isPresented: $showError) {
            Button("OK", role: .cancel) { vm.clearError() }
        } message: { Text(vm.error ?? "") }
        .alert("Finalizar Reparación", isPresented: $confirmFinalize) {
            Button("Cancelar", role: .cancel) {}
            Button("Finalizar") { vm.finalizeRepair() }
        } message: { Text("Se cerrará la reparación. ¿Continuar?") }
        .confirmationDialog("Eliminar foto", isPresented: Binding(get: { photoToDelete != nil }, set: { if !$0 { photoToDelete = nil } }),
                            titleVisibility: .visible) {
            Button("Eliminar", role: .destructive) { if let p = photoToDelete { vm.deleteStagePhoto(p) }; photoToDelete = nil }
            Button("Cancelar", role: .cancel) { photoToDelete = nil }
        } message: { Text("¿Eliminar esta foto de la etapa?") }
        .onChange(of: vm.finalized) { _, done in
            guard done else { return }
            // Dar tiempo a leer el aviso offline antes de salir.
            DispatchQueue.main.asyncAfter(deadline: .now() + (vm.finalizedOffline ? 1.8 : 0.6)) { dismiss() }
        }
    }

    // MARK: Cabecera

    private var header: some View {
        let stage = vm.currentStage
        let number = RepairStages.displayNumber(stage?.stageCode, sortOrder: stage?.sortOrder)
        let prefix = vm.isReadOnly ? "Revisión · " : ""
        let side = vm.defectSide?.rpNilIfBlank?.uppercased()
        let progress = "Etapa \(vm.currentStageIndex + 1) de \(vm.visibleStages.count) · \(stage?.photoCount ?? 0) fotos"
        let parts = [progress, vm.defectName.rpNilIfBlank, side].compactMap { $0 }.joined(separator: " · ")
        return VStack(alignment: .leading, spacing: 3) {
            Text("\(prefix)\(number). \(stage?.stageLabel ?? "")").font(.title3.bold()).foregroundStyle(.white)
            Text(parts).font(.caption).foregroundStyle(.white.opacity(0.8))
            if vm.pendingSync > 0 {
                Text(vm.pendingSync == 1 ? "Sincronizando… 1 foto por cargar y enlazar"
                                         : "Sincronizando… \(vm.pendingSync) fotos por cargar y enlazar")
                    .font(.caption.bold()).foregroundStyle(.white)
            }
            if vm.finalized {
                Text(vm.finalizedOffline ? "Reparación finalizada. Se sincronizará al recuperar conexión." : "Reparación finalizada")
                    .font(.caption.bold()).foregroundStyle(.white)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal).padding(.vertical, 10)
        .background(RepairTheme.green)
    }

    // MARK: Etapas

    private var stagesPanel: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("ETAPAS").font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
                Spacer()
                Button(showStages ? "Ocultar" : "Mostrar") { showStages.toggle() }.font(.caption)
            }
            if showStages {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 2) {
                            ForEach(Array(vm.visibleStages.enumerated()), id: \.element.id) { i, st in
                                StageRowView(stage: st, selected: i == vm.currentStageIndex, editable: !vm.isReadOnly,
                                             onSelect: { vm.goToStage(i) },
                                             onToggleLock: { vm.toggleOptionalGroup(headerCode: st.stageCode, on: !st.enabled) })
                                    .id(st.id)
                            }
                        }
                    }
                    .frame(maxHeight: 260)
                    // Auto-scroll SOLO cuando cambia la etapa seleccionada (no en cada emisión → no pelea con el scroll manual).
                    .onChange(of: vm.currentStageIndex) { _, new in
                        if let st = vm.visibleStages.indices.contains(new) ? vm.visibleStages[new] : nil {
                            withAnimation { proxy.scrollTo(st.id, anchor: .center) }
                        }
                    }
                }
            }
        }
        .padding(10)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12))
    }

    // MARK: Z1/Z2 y nota

    private var damagePanel: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("UBICACIÓN DEL DAÑO").font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
            HStack(spacing: 12) {
                zField("Z1", text: Binding(get: { vm.z1Draft }, set: { vm.updateZ1Draft($0) }))
                zField("Z2", text: Binding(get: { vm.z2Draft }, set: { vm.updateZ2Draft($0) }))
            }
            Text("Ubicación del daño: \(vm.damageMidpoint.map(RepairZ.format) ?? "—")")
                .font(.footnote.weight(.semibold)).foregroundStyle(RepairTheme.yellow)
        }
        .padding(10)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12))
    }

    private func zField(_ label: String, text: Binding<String>) -> some View {
        HStack {
            Text(label).font(.footnote.bold())
            TextField("0", text: text).keyboardType(.decimalPad)
                .padding(8).background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 8))
        }
    }

    private var notePanel: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("NOTA").font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
            TextField("Nota de la etapa", text: Binding(get: { vm.noteDraft }, set: { vm.updateNoteDraft($0) }), axis: .vertical)
                .lineLimit(1...4)
                .padding(8).background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 8))
        }
        .padding(10)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12))
    }

    // MARK: Fotos

    @ViewBuilder private var photosSection: some View {
        if vm.isReadOnly {
            // Revisión: grilla de 3 columnas con las fotos de la etapa.
            if !vm.photosLoading && vm.stagePhotos.isEmpty {
                Text("Esta etapa no tiene fotos").font(.footnote).foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity).padding(.vertical, 30)
            } else {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 3), spacing: 4) {
                    ForEach(vm.stagePhotos) { p in
                        PhotoThumb(photo: p).aspectRatio(1, contentMode: .fit)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                            .onTapGesture { viewerPhoto = p }
                    }
                }
            }
        } else if let st = vm.currentStage, !RepairStages.isLocked(st), !vm.stagePhotos.isEmpty, vm.thumbStripVisible {
            // Edición: tira de miniaturas (tap = ver, X = eliminar). No se muestra en el header bloqueado.
            VStack(alignment: .leading, spacing: 6) {
                Text("FOTOS DE ESTA ETAPA").font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(vm.stagePhotos) { p in
                            ZStack(alignment: .topTrailing) {
                                PhotoThumb(photo: p).frame(width: 96, height: 96)
                                    .clipShape(RoundedRectangle(cornerRadius: 8))
                                    .onTapGesture { viewerPhoto = p }
                                Button { photoToDelete = p } label: {
                                    Image(systemName: "xmark.circle.fill").font(.title3)
                                        .foregroundStyle(.white, .black.opacity(0.6))
                                }.padding(3)
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: Barra inferior

    private var bottomBar: some View {
        let busy = vm.isCapturing
        let locked = vm.currentStage.map(RepairStages.isLocked) ?? true
        return VStack(spacing: 8) {
            if !vm.isReadOnly {
                HStack(spacing: 10) {
                    Button { camera.shoot() } label: { Label("Capturar", systemImage: "camera.fill").frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent).tint(RepairTheme.green)
                        .disabled(busy || vm.finalized || locked)
                    PhotosPicker(selection: $pickerItems, matching: .images) {
                        Label("Galería", systemImage: "photo.on.rectangle").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered).tint(RepairTheme.green)
                    .disabled(busy || vm.finalized || locked)
                    if busy { ProgressView() }
                }
            }
            HStack(spacing: 10) {
                Button { vm.previousStage() } label: { Label("Anterior", systemImage: "chevron.left").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered).tint(RepairTheme.green).disabled(vm.isFirstStage)
                if vm.isLastStage {
                    if !vm.isReadOnly {
                        Button { confirmFinalize = true } label: { Text("Finalizar Reparación").frame(maxWidth: .infinity) }
                            .buttonStyle(.borderedProminent).tint(RepairTheme.green)
                            .disabled(busy || vm.isFinalizing || vm.finalized)
                    }
                } else {
                    Button { vm.nextStage() } label: {
                        HStack { Text("Siguiente"); Image(systemName: "chevron.right") }.frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent).tint(RepairTheme.green).disabled(busy)
                }
            }
        }
        .padding(.horizontal).padding(.vertical, 8)
        .background(.bar)
    }

    // MARK: Visor a pantalla completa (overlay, no pop-up)

    private func photoViewer(_ p: RepairPhoto) -> some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
                .onTapGesture { viewerPhoto = nil }
            StorageImage(bucket: RepairRepository.bucket, path: p.storagePath, localFile: p.localFile, contentMode: .fit)
                .ignoresSafeArea()
                .allowsHitTesting(false)
            Button { viewerPhoto = nil } label: {
                Text("Cerrar").font(.subheadline.bold()).foregroundStyle(.white)
                    .padding(.horizontal, 14).padding(.vertical, 8)
                    .background(RepairTheme.green, in: Capsule())
            }.padding()
        }
        .transition(.opacity)
        .zIndex(10)
    }

    // MARK: Importar desde fototeca (secuencial, un fallo no aborta el lote)

    private func importPhotos(_ items: [PhotosPickerItem]) {
        guard !items.isEmpty else { return }
        pickerItems = []
        Task {
            for item in items {
                if let d = try? await item.loadTransferable(type: Data.self), let j = PhotoStore.jpeg(from: d) {
                    vm.addPhoto(jpeg: j)
                }
            }
        }
    }
}

// MARK: - Subvistas

private struct PhotoThumb: View {
    let photo: RepairPhoto
    var body: some View {
        // Local (aún sin subir) tiene prioridad; si no, miniatura remota con fallback a la completa.
        StorageImage(bucket: RepairRepository.bucket,
                     path: photo.thumbnailPath ?? photo.storagePath,
                     localFile: photo.localThumb ?? photo.localFile)
    }
}

/// Fila de etapa. Etapas normales: tap navega. Header opcional: el candado alterna bloquear/desbloquear en ambos sentidos.
private struct StageRowView: View {
    let stage: RepairStage
    let selected: Bool
    let editable: Bool
    let onSelect: () -> Void
    let onToggleLock: () -> Void

    var body: some View {
        let isLocked = RepairStages.isLocked(stage)
        let isHeader = RepairStages.optionalHeaders.contains(stage.stageCode)
        let canToggle = isHeader && editable
        let isSelected = selected && !isLocked
        HStack(spacing: 8) {
            Rectangle().fill(statusColor(isSelected)).frame(width: 8, height: 8)
            Text(RepairStages.displayNumber(stage.stageCode, sortOrder: stage.sortOrder))
                .font(.footnote.weight(.semibold)).foregroundStyle(isSelected ? RepairTheme.green : .secondary)
                .frame(minWidth: 26, alignment: .leading)
            Text(label(isLocked: isLocked, canToggle: canToggle))
                .font(.subheadline).foregroundStyle(.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
            if stage.photoCount > 0 && !isLocked {
                Text("\(stage.photoCount)").font(.caption2.bold()).foregroundStyle(.white)
                    .padding(.horizontal, 7).padding(.vertical, 2).background(RepairTheme.green, in: Capsule())
            }
            if canToggle {
                Button(action: onToggleLock) {
                    Image(systemName: isLocked ? "lock.fill" : "lock.open.fill")
                        .foregroundStyle(isLocked ? Color.secondary : RepairTheme.green)
                        .frame(width: 36, height: 36)
                }.buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 8).padding(.vertical, 6)
        .background(isSelected ? RepairTheme.green.opacity(0.15) : Color.clear, in: RoundedRectangle(cornerRadius: 8))
        .opacity(isLocked ? 0.6 : 1)
        .contentShape(Rectangle())
        .onTapGesture {
            if canToggle && isLocked { onToggleLock() }           // header bloqueado: tocar la fila lo desbloquea
            else if !isLocked { onSelect() }                       // etapa real navegable
        }
    }

    private func label(isLocked: Bool, canToggle: Bool) -> String {
        guard canToggle else { return stage.stageLabel }
        return "\(stage.stageLabel)  ›  toca el candado para \(isLocked ? "desbloquear" : "bloquear")"
    }

    private func statusColor(_ isSelected: Bool) -> Color {
        if isSelected { return RepairTheme.yellow }
        switch stage.status {
        case .done: return RepairTheme.green
        case .inProgress: return RepairTheme.yellow
        case .pending: return Color(.systemGray3)
        }
    }
}
