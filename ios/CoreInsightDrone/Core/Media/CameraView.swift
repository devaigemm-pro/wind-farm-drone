import SwiftUI
import AVFoundation
import PhotosUI

// MARK: - Controlador de cámara (sesión, rotación, captura)

@MainActor
final class CameraController: NSObject, ObservableObject, AVCapturePhotoCaptureDelegate {
    static var isCameraAvailable: Bool { AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back) != nil }

    enum State { case idle, running, denied, unavailable }
    @Published private(set) var state: State = .idle

    let session = AVCaptureSession()
    private let output = AVCapturePhotoOutput()
    private var device: AVCaptureDevice?
    private var coordinator: AVCaptureDevice.RotationCoordinator?
    private var previewObservation: NSKeyValueObservation?
    private weak var previewLayer: AVCaptureVideoPreviewLayer?
    var onPhoto: ((Data) -> Void)?

    func start() async {
        guard let dev = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back) else {
            state = .unavailable; return    // simulador o equipo sin cámara
        }
        if AVCaptureDevice.authorizationStatus(for: .video) == .notDetermined {
            _ = await AVCaptureDevice.requestAccess(for: .video)
        }
        guard AVCaptureDevice.authorizationStatus(for: .video) == .authorized else { state = .denied; return }
        if session.inputs.isEmpty {
            session.beginConfiguration()
            session.sessionPreset = .photo
            if let input = try? AVCaptureDeviceInput(device: dev), session.canAddInput(input) { session.addInput(input) }
            if session.canAddOutput(output) { session.addOutput(output) }
            session.commitConfiguration()
            device = dev
        }
        attachRotationIfPossible()
        let s = session
        DispatchQueue.global(qos: .userInitiated).async { if !s.isRunning { s.startRunning() } }
        state = .running
    }

    func stop() {
        let s = session
        DispatchQueue.global(qos: .userInitiated).async { if s.isRunning { s.stopRunning() } }
    }

    /// La vista de preview se registra aquí; la rotación (portrait/landscape) sigue al dispositivo.
    func attach(previewLayer layer: AVCaptureVideoPreviewLayer) {
        previewLayer = layer
        attachRotationIfPossible()
    }

    private func attachRotationIfPossible() {
        guard let device, let layer = previewLayer, coordinator == nil else { return }
        let c = AVCaptureDevice.RotationCoordinator(device: device, previewLayer: layer)
        coordinator = c
        previewObservation = c.observe(\.videoRotationAngleForHorizonLevelPreview, options: [.initial, .new]) { [weak layer] coord, _ in
            let angle = coord.videoRotationAngleForHorizonLevelPreview
            DispatchQueue.main.async { layer?.connection?.videoRotationAngle = angle }
        }
    }

    func capture() {
        guard state == .running else { return }
        // La foto sale con la orientación actual del dispositivo.
        if let angle = coordinator?.videoRotationAngleForHorizonLevelCapture,
           let conn = output.connection(with: .video), conn.isVideoRotationAngleSupported(angle) {
            conn.videoRotationAngle = angle
        }
        output.capturePhoto(with: AVCapturePhotoSettings(), delegate: self)
    }

    nonisolated func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        guard error == nil, let data = photo.fileDataRepresentation(), let jpeg = PhotoStore.jpeg(from: data) else { return }
        Task { @MainActor in self.onPhoto?(jpeg) }
    }
}

/// Permite que los botones externos ("Capturar" de la barra inferior) disparen el obturador.
@MainActor
final class CameraHandle: ObservableObject {
    fileprivate var trigger: (() -> Void)?
    func shoot() { trigger?() }
}

// MARK: - Vista en vivo

private struct PreviewLayerView: UIViewRepresentable {
    let controller: CameraController
    final class V: UIView { override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self } }
    func makeUIView(context: Context) -> V {
        let v = V()
        let l = v.layer as! AVCaptureVideoPreviewLayer
        l.session = controller.session
        l.videoGravity = .resizeAspectFill
        DispatchQueue.main.async { controller.attach(previewLayer: l) }
        return v
    }
    func updateUIView(_ uiView: V, context: Context) {}
}

/// Cámara en vivo embebida (no modal), con obturador. Sigue la rotación del dispositivo.
struct LiveCameraView: View {
    @ObservedObject var handle: CameraHandle
    var enabled = true
    let onCapture: (Data) -> Void
    @StateObject private var camera = CameraController()
    @State private var flash = false
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ZStack {
            Color.black
            switch camera.state {
            case .running, .idle:
                PreviewLayerView(controller: camera)
            case .denied:
                notice("camera.fill.badge.ellipsis", "Permite el acceso a la cámara en Ajustes > CORE Insight Drone.")
            case .unavailable:
                notice("camera.metering.none", "Cámara no disponible en este equipo (el simulador no tiene cámara). Usa «Galería» o prueba en un iPhone.")
            }
            Color.white.opacity(flash ? 0.6 : 0).allowsHitTesting(false)
            if camera.state == .running {
                VStack {
                    Spacer()
                    Button { shoot() } label: {
                        Circle().strokeBorder(.white, lineWidth: 4)
                            .background(Circle().fill(.white.opacity(enabled ? 0.3 : 0.1)))
                            .frame(width: 66, height: 66)
                    }
                    .disabled(!enabled)
                    .opacity(enabled ? 1 : 0.4)
                    .padding(.bottom, 12)
                }
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .task {
            camera.onPhoto = { data in onCapture(data) }
            handle.trigger = { shoot() }
            await camera.start()
        }
        .onDisappear { camera.stop(); handle.trigger = nil }
        .onChange(of: scenePhase) { _, p in
            if p == .active { Task { await camera.start() } } else { camera.stop() }
        }
    }

    private func shoot() {
        guard enabled else { return }
        camera.capture()
        withAnimation(.easeOut(duration: 0.08)) { flash = true }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { withAnimation { flash = false } }
    }

    private func notice(_ icon: String, _ text: String) -> some View {
        VStack(spacing: 8) {
            Image(systemName: icon).font(.largeTitle)
            Text(text).font(.footnote).multilineTextAlignment(.center)
        }.foregroundStyle(.white.opacity(0.85)).padding()
    }
}

/// Disposición adaptable: horizontal = cámara a la izquierda + panel a la derecha (como Android);
/// vertical = cámara arriba + panel abajo. Gira con el dispositivo.
struct CaptureSplit<Panel: View>: View {
    @ObservedObject var handle: CameraHandle
    var showsCamera = true
    var enabled = true
    let onCapture: (Data) -> Void
    @ViewBuilder let panel: () -> Panel

    var body: some View {
        GeometryReader { geo in
            let landscape = geo.size.width > geo.size.height
            if !showsCamera {
                panel()
            } else if landscape {
                HStack(spacing: 10) {
                    LiveCameraView(handle: handle, enabled: enabled, onCapture: onCapture)
                        .padding(.leading, 10).padding(.vertical, 6)
                    panel().frame(width: min(max(geo.size.width * 0.42, 320), 440))
                }
            } else {
                VStack(spacing: 8) {
                    LiveCameraView(handle: handle, enabled: enabled, onCapture: onCapture)
                        .frame(height: min(geo.size.height * 0.36, geo.size.width * 0.9))
                        .padding(.horizontal, 10).padding(.top, 6)
                    panel()
                }
            }
        }
    }
}

// MARK: - Modal heredado (cámara a pantalla completa / fototeca)

struct CapturePicker: View {
    var allowsMultiple = true
    let onCapture: (Data) -> Void
    @Environment(\.dismiss) private var dismiss
    @StateObject private var handle = CameraHandle()

    var body: some View {
        if CameraController.isCameraAvailable {
            ZStack(alignment: .topTrailing) {
                LiveCameraView(handle: handle, onCapture: onCapture).ignoresSafeArea()
                Button { dismiss() } label: {
                    Image(systemName: "xmark").font(.title3.bold()).foregroundStyle(.white)
                        .padding(12).background(.black.opacity(0.4), in: Circle())
                }.padding()
            }
        } else {
            LibraryPicker(allowsMultiple: allowsMultiple, onPick: onCapture, onClose: { dismiss() })
        }
    }
}

struct LibraryPicker: View {
    let allowsMultiple: Bool
    let onPick: (Data) -> Void
    let onClose: () -> Void
    @State private var items: [PhotosPickerItem] = []

    var body: some View {
        NavigationStack {
            PhotosPicker(selection: $items, maxSelectionCount: allowsMultiple ? 0 : 1, matching: .images) {
                Label("Elegir fotos", systemImage: "photo.on.rectangle")
            }
            .buttonStyle(.borderedProminent)
            .navigationTitle("Fotos")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar", action: onClose) } }
            .onChange(of: items) { _, new in
                Task {
                    for item in new {
                        if let d = try? await item.loadTransferable(type: Data.self), let j = PhotoStore.jpeg(from: d) { onPick(j) }
                    }
                    items = []
                    onClose()
                }
            }
        }
    }
}
