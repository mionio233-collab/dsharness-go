import AVFoundation
import Foundation
import Speech

/// Native iOS hold-to-talk speech recognizer with 5-bar RMS waveform history and clean cancel support.
@Observable
@MainActor
final class NativeVoiceRecorder {
    var isRecording = false
    var liveTranscript = ""
    var errorMessage: String?
    var audioLevel: CGFloat = 0.15
    var waveformLevels: [CGFloat] = [0.22, 0.35, 0.28, 0.42, 0.24]

    private var audioEngine: AVAudioEngine?
    private var recognitionRequest: SFSpeechAudioBufferRecognitionRequest?
    private var recognitionTask: SFSpeechRecognitionTask?
    private let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "zh-CN")) ?? SFSpeechRecognizer()

    func startRecording() {
        errorMessage = nil
        liveTranscript = ""

        SFSpeechRecognizer.requestAuthorization { [weak self] authStatus in
            Task { @MainActor [weak self] in
                guard let self else { return }
                guard authStatus == .authorized else {
                    self.errorMessage = "请在「设置 → 手机能力」开启语音识别权限"
                    return
                }
                AVAudioApplication.requestRecordPermission { [weak self] granted in
                    Task { @MainActor [weak self] in
                        guard let self else { return }
                        guard granted else {
                            self.errorMessage = "请在「设置 → 手机能力」开启麦克风权限"
                            return
                        }
                        self.beginAudioSession()
                    }
                }
            }
        }
    }

    @discardableResult
    func stopRecording() -> String {
        audioEngine?.stop()
        audioEngine?.inputNode.removeTap(onBus: 0)
        recognitionRequest?.endAudio()
        recognitionTask?.cancel()
        audioEngine = nil
        recognitionRequest = nil
        recognitionTask = nil
        isRecording = false
        audioLevel = 0.15
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        return liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    func cancelRecording() {
        _ = stopRecording()
        liveTranscript = ""
    }

    private func beginAudioSession() {
        do {
            let audioSession = AVAudioSession.sharedInstance()
            try audioSession.setCategory(.record, mode: .measurement, options: .duckOthers)
            try audioSession.setActive(true, options: .notifyOthersOnDeactivation)

            let engine = AVAudioEngine()
            let request = SFSpeechAudioBufferRecognitionRequest()
            request.shouldReportPartialResults = true
            request.requiresOnDeviceRecognition = false

            let inputNode = engine.inputNode
            let format = inputNode.outputFormat(forBus: 0)
            inputNode.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
                request.append(buffer)
                guard let channelData = buffer.floatChannelData?[0] else { return }
                let count = Int(buffer.frameLength)
                guard count > 0 else { return }
                var sum: Float = 0
                for i in 0..<count {
                    let s = channelData[i]
                    sum += s * s
                }
                let rms = sqrt(sum / Float(count))
                let normalized = min(max(CGFloat(rms * 14.0), 0.15), 1.0)
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    self.audioLevel = normalized
                    var next = Array(self.waveformLevels.dropFirst())
                    next.append(normalized)
                    self.waveformLevels = next
                }
            }

            engine.prepare()
            try engine.start()

            audioEngine = engine
            recognitionRequest = request
            isRecording = true

            recognitionTask = recognizer?.recognitionTask(with: request) { [weak self] result, error in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    if let result {
                        self.liveTranscript = result.bestTranscription.formattedString
                    }
                    if error != nil && self.isRecording {
                        _ = self.stopRecording()
                    }
                }
            }
        } catch {
            errorMessage = "语音启动失败：\(error.localizedDescription)"
            isRecording = false
        }
    }
}
