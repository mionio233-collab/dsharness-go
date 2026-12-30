import DSHarnessCore
import AVFoundation
import SwiftUI

/// Native camera QR code scanner for instant Desktop DSH pairing (gracefully reports unavailability in Simulator).
struct QRScannerSheet: View {
    @Environment(AppStore.self) private var store
    let onScanned: @MainActor (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var unavailableMessage: String?

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let unavailableMessage {
                    VStack(spacing: 14) {
                        Image(systemName: "camera.metering.unknown")
                            .font(.system(size: 44))
                            .foregroundStyle(.white.opacity(0.75))
                        Text(unavailableMessage)
                            .font(.subheadline)
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                    }
                } else {
                    QRCameraPreviewView(
                        onCode: { code in
                            onScanned(code)
                            dismiss()
                        },
                        onUnavailable: { msg in
                            unavailableMessage = msg
                        }
                    )
                    .ignoresSafeArea()

                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.85), lineWidth: 2.5)
                        .frame(width: 240, height: 240)
                        .shadow(color: .black.opacity(0.4), radius: 10)
                }
            }
            .navigationTitle(store.t("扫描电脑端配对二维码"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(store.t("取消")) { dismiss() }
                        .foregroundStyle(.white)
                }
            }
        }
    }
}

private struct QRCameraPreviewView: UIViewControllerRepresentable {
    let onCode: @MainActor (String) -> Void
    let onUnavailable: @MainActor (String) -> Void

    func makeUIViewController(context: Context) -> QRScannerViewController {
        let vc = QRScannerViewController()
        vc.onCode = onCode
        vc.onUnavailable = onUnavailable
        return vc
    }

    func updateUIViewController(_ uiViewController: QRScannerViewController, context: Context) {}
}

private final class CaptureSessionBox: @unchecked Sendable {
    let raw = AVCaptureSession()
}

private final class QRScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: (@MainActor (String) -> Void)?
    var onUnavailable: (@MainActor (String) -> Void)?
    private let sessionBox = CaptureSessionBox()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var delivered = false

    override func viewDidLoad() {
        super.viewDidLoad()
        let session = sessionBox.raw
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            let notify = onUnavailable
            Task { @MainActor in
                notify?(L10n.t("当前设备无可用相机（模拟器不支持扫码），请返回直接粘贴配对链接或密钥。", lang: AppStore.savedLanguage))
            }
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else {
            let notify = onUnavailable
            Task { @MainActor in
                notify?(L10n.t("无法初始化二维码扫描器。", lang: AppStore.savedLanguage))
            }
            return
        }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]

        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.frame = view.bounds
        preview.videoGravity = .resizeAspectFill
        view.layer.addSublayer(preview)
        previewLayer = preview

        let box = sessionBox
        DispatchQueue.global(qos: .userInitiated).async {
            box.raw.startRunning()
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        let box = sessionBox
        DispatchQueue.global(qos: .userInitiated).async {
            if box.raw.isRunning { box.raw.stopRunning() }
        }
    }

    nonisolated func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        let code = metadataObjects
            .compactMap { ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }
            .first(where: { !$0.isEmpty })
        guard let code else { return }
        Task { @MainActor [weak self] in
            guard let self, !self.delivered else { return }
            self.delivered = true
            self.onCode?(code)
        }
    }
}
