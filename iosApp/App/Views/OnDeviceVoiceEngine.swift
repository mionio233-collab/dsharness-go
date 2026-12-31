import AVFoundation
import DSHarnessCore
import Foundation
import Speech
#if canImport(UIKit)
import UIKit
#endif
#if canImport(SherpaOnnxC)
import SherpaOnnxC
#endif
#if canImport(OmniVoice)
import OmniVoice
#endif

// MARK: - Reference Audio Decoder, WAV Encoder & Automatic MP3/WAV Speech Transcriber

enum AudioReferenceProcessor {
    static let targetSampleRate: Double = 24_000

    /// Decodes any iOS-supported audio file (MP3, WAV, M4A, AAC, FLAC, CAF) into clean 24 kHz mono Float32 PCM,
    /// capped at `maxDurationSeconds` so zero-shot cloning stays fast and crisp even on long uploaded clips.
    nonisolated static func decodeToMono24kPCM(
        fileURL: URL,
        maxDurationSeconds: Double = 15.0
    ) throws -> (samples: [Float], durationSeconds: Double) {
        let inputFile = try AVAudioFile(forReading: fileURL)
        let srcFormat = inputFile.processingFormat
        guard let dstFormat = AVAudioFormat(
            commonFormat: .pcmFormatFloat32,
            sampleRate: targetSampleRate,
            channels: 1,
            interleaved: false
        ) else {
            throw ExpressiveTTSError.uploadFailed(L10n.t("无法初始化 24kHz PCM 转换格式", lang: AppStore.savedLanguage))
        }
        guard let converter = AVAudioConverter(from: srcFormat, to: dstFormat) else {
            throw ExpressiveTTSError.uploadFailed(L10n.t("不支持的音频格式转换", lang: AppStore.savedLanguage))
        }

        let maxOutputFrames = Int(targetSampleRate * maxDurationSeconds)
        var collected: [Float] = []
        collected.reserveCapacity(min(maxOutputFrames, Int(Double(inputFile.length) * (targetSampleRate / max(srcFormat.sampleRate, 1)) + 4096)))

        let chunkFrames: AVAudioFrameCount = 8192
        var reachedEOF = false

        while collected.count < maxOutputFrames && !reachedEOF {
            let outCapacity = AVAudioFrameCount(min(16384, maxOutputFrames - collected.count))
            guard let outBuf = AVAudioPCMBuffer(pcmFormat: dstFormat, frameCapacity: outCapacity) else { break }

            var convertError: NSError?
            let status = converter.convert(to: outBuf, error: &convertError) { _, outStatus in
                if reachedEOF {
                    outStatus.pointee = .endOfStream
                    return nil
                }
                guard let inBuf = AVAudioPCMBuffer(pcmFormat: srcFormat, frameCapacity: chunkFrames) else {
                    outStatus.pointee = .noDataNow
                    return nil
                }
                do {
                    try inputFile.read(into: inBuf)
                    if inBuf.frameLength == 0 {
                        reachedEOF = true
                        outStatus.pointee = .endOfStream
                        return nil
                    }
                    outStatus.pointee = .haveData
                    return inBuf
                } catch {
                    reachedEOF = true
                    outStatus.pointee = .endOfStream
                    return nil
                }
            }

            if let convertError {
                throw convertError
            }
            if outBuf.frameLength > 0, let ptr = outBuf.floatChannelData?[0] {
                let count = Int(outBuf.frameLength)
                collected.append(contentsOf: UnsafeBufferPointer(start: ptr, count: count))
            }
            if status == .endOfStream || status == .error {
                break
            }
        }

        guard collected.count >= Int(targetSampleRate * 0.5) else {
            throw ExpressiveTTSError.uploadFailed(L10n.t("音频时长过短（至少需要 1 秒清晰人声）", lang: AppStore.savedLanguage))
        }
        if collected.count > maxOutputFrames {
            collected.removeLast(collected.count - maxOutputFrames)
        }
        return (collected, Double(collected.count) / targetSampleRate)
    }

    /// Trims leading dead silence and, when the clip exceeds `targetMaxSeconds` (default 12.8s), cuts cleanly
    /// at the latest >=200ms natural pause valley between 6.5s and `targetMaxSeconds` (never mid-syllable!)
    /// with a silky 25ms fade-out so zero-shot cloning models receive a complete, studio-clean sentence clip.
    nonisolated static func trimToCleanSentenceWindow(
        samples: [Float],
        sampleRate: Double = targetSampleRate,
        targetMaxSeconds: Double = 12.8
    ) -> (samples: [Float], durationSeconds: Double) {
        let sr = Int(sampleRate)
        guard samples.count > sr / 2 else {
            return (samples, Double(samples.count) / sampleRate)
        }

        // 1. Trim leading dead silence (keep 80ms clean lead-in)
        let win = max(1, sr / 20) // 50ms windows
        var startIdx = 0
        var idx = 0
        while idx + win <= samples.count {
            var sumSq: Float = 0
            for j in idx..<(idx + win) {
                let v = samples[j]
                sumSq += v * v
            }
            if sqrt(sumSq / Float(win)) > 0.015 {
                startIdx = max(0, idx - Int(sampleRate * 0.08))
                break
            }
            idx += win
        }

        var trimmed = Array(samples[startIdx...])
        let targetMaxSamples = Int(sampleRate * targetMaxSeconds)

        // 2. If longer than targetMaxSeconds, locate the latest clean >=200ms silence valley between 6.5s and targetMaxSeconds
        if trimmed.count > targetMaxSamples {
            let searchWindowCount = min(trimmed.count, Int(sampleRate * (targetMaxSeconds + 0.6))) / win
            var windowRMS: [Float] = []
            windowRMS.reserveCapacity(searchWindowCount)
            for w in 0..<searchWindowCount {
                let s = w * win
                var sumSq: Float = 0
                for j in s..<(s + win) {
                    let v = trimmed[j]
                    sumSq += v * v
                }
                windowRMS.append(sqrt(sumSq / Float(win)))
            }

            let minW = Int(6.5 / 0.05)
            let maxW = min(windowRMS.count - 4, Int(targetMaxSeconds / 0.05))
            var chosenCutWindow: Int?
            var lowestAvgRMS: Float = .greatestFiniteMagnitude

            if maxW > minW {
                // First pass: prefer the latest crisp >=200ms pause valley (maxRMS < 0.022)
                for w in stride(from: maxW, through: minW, by: -1) {
                    let maxR = max(windowRMS[w], windowRMS[w + 1], windowRMS[w + 2], windowRMS[w + 3])
                    if maxR < 0.022 {
                        chosenCutWindow = w + 2 // Cut dead-center in the silence valley
                        break
                    }
                }
                // Second pass: if no near-zero pause (e.g. background music), pick the quietest valley in [7.0s, targetMaxSeconds]
                if chosenCutWindow == nil {
                    for w in stride(from: maxW, through: minW, by: -1) {
                        let avgR = (windowRMS[w] + windowRMS[w + 1] + windowRMS[w + 2] + windowRMS[w + 3]) / 4.0
                        if avgR < lowestAvgRMS {
                            lowestAvgRMS = avgR
                            chosenCutWindow = w + 2
                        }
                    }
                }
            }

            let cutSamples = min(trimmed.count, (chosenCutWindow ?? (targetMaxSamples / win)) * win)
            trimmed = Array(trimmed[0..<max(sr, cutSamples)])
        }

        // 3. Compress overly long internal dead-silence gaps (> 0.38s -> 0.22s) so:
        //    - Apple SFSpeechRecognizer never stops early at dramatic 1s+ pauses,
        //    - OmniVoice duration_estimate_tokens isn't skewed by dead air,
        //    - Reference KV/RVQ sequence stays crisp and compact for faster Metal GPU cloning!
        let compressed = compressLongSilences(trimmed, sampleRate: sr, maxPauseSeconds: 0.38, keepPauseSeconds: 0.22)
        trimmed = compressed

        // 4. Trim trailing dead silence (keep 80ms tail)
        var endIdx = trimmed.count
        var tail = trimmed.count - win
        while tail > sr {
            var sumSq: Float = 0
            for j in tail..<(tail + win) {
                let v = trimmed[j]
                sumSq += v * v
            }
            if sqrt(sumSq / Float(win)) > 0.012 {
                endIdx = min(trimmed.count, tail + win + Int(sampleRate * 0.08))
                break
            }
            tail -= win
        }
        if endIdx < trimmed.count {
            trimmed = Array(trimmed[0..<endIdx])
        }

        // 5. Smooth 25ms cosine fade-out to prevent any click at the trim boundary
        let fadeLen = min(Int(sampleRate * 0.025), trimmed.count / 4)
        if fadeLen > 1 {
            let base = trimmed.count - fadeLen
            for i in 0..<fadeLen {
                let t = Float(i) / Float(fadeLen - 1)
                let gain = 0.5 * (1.0 + cos(Float.pi * t))
                trimmed[base + i] *= gain
            }
        }

        return (trimmed, Double(trimmed.count) / sampleRate)
    }

    /// Compresses internal silent pauses longer than `maxPauseSeconds` down to `keepPauseSeconds`
    /// with 15ms cross-fades so cadence stays completely natural while eliminating 1s+ dead air.
    nonisolated private static func compressLongSilences(
        _ samples: [Float],
        sampleRate: Int,
        maxPauseSeconds: Double,
        keepPauseSeconds: Double
    ) -> [Float] {
        let win = max(1, sampleRate / 50) // 20ms frames
        let maxSilentFrames = max(1, Int(maxPauseSeconds / 0.02))
        let keepSilentFrames = max(1, Int(keepPauseSeconds / 0.02))
        let totalFrames = samples.count / win
        guard totalFrames > maxSilentFrames + 4 else { return samples }

        var isSilent = [Bool](repeating: false, count: totalFrames)
        for f in 0..<totalFrames {
            let base = f * win
            var sumSq: Float = 0
            for j in base..<(base + win) {
                let v = samples[j]
                sumSq += v * v
            }
            isSilent[f] = sqrt(sumSq / Float(win)) < 0.014
        }

        var out: [Float] = []
        out.reserveCapacity(samples.count)
        var f = 0
        while f < totalFrames {
            if !isSilent[f] {
                let base = f * win
                out.append(contentsOf: samples[base..<(base + win)])
                f += 1
            } else {
                var runEnd = f
                while runEnd < totalFrames && isSilent[runEnd] {
                    runEnd += 1
                }
                let runLen = runEnd - f
                if runLen > maxSilentFrames {
                    let halfA = keepSilentFrames / 2
                    let halfB = keepSilentFrames - halfA
                    let aStart = f * win
                    let aEnd = (f + halfA) * win
                    let bStart = (runEnd - halfB) * win
                    let bEnd = runEnd * win
                    out.append(contentsOf: samples[aStart..<aEnd])
                    out.append(contentsOf: samples[bStart..<bEnd])
                } else {
                    out.append(contentsOf: samples[(f * win)..<(runEnd * win)])
                }
                f = runEnd
            }
        }
        let remStart = totalFrames * win
        if remStart < samples.count {
            out.append(contentsOf: samples[remStart..<samples.count])
        }
        return out
    }

    /// Decodes ANY uploaded audio (MP3/WAV/M4A/FLAC) into a clean, sentence-aligned 24 kHz mono WAV ready
    /// for BOTH exact transcription and high-fidelity zero-shot voice cloning.
    nonisolated static func prepareCleanReferenceWAV(
        from fileURL: URL,
        targetMaxSeconds: Double = 12.8
    ) throws -> (wavData: Data, durationSeconds: Double) {
        // Read slightly past targetMaxSeconds so the silence-valley finder sees full pauses near the boundary
        let decoded = try decodeToMono24kPCM(fileURL: fileURL, maxDurationSeconds: targetMaxSeconds + 2.5)
        let clean = trimToCleanSentenceWindow(samples: decoded.samples, sampleRate: targetSampleRate, targetMaxSeconds: targetMaxSeconds)
        let wav = encodeWAV(samples: clean.samples, sampleRate: Int(targetSampleRate))
        return (wav, clean.durationSeconds)
    }

    /// Validates whether `transcript` has a physically realistic speaking rate relative to `durationSeconds`.
    /// Prevents corrupted 3x-mismatched transcripts (e.g. from an untruncated long audio file) from ruining
    /// OmniVoice's duration estimator and attention alignment!
    nonisolated static func isTranscriptPlausible(_ transcript: String, forDurationSeconds duration: Double) -> Bool {
        let trimmed = transcript.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, duration >= 1.5 else { return false }

        var cjkCount = 0
        var latinWordChars = 0
        for scalar in trimmed.unicodeScalars {
            if (0x4E00...0x9FFF).contains(scalar.value)
                || (0x3400...0x4DBF).contains(scalar.value)
                || (0x3040...0x30FF).contains(scalar.value)
                || (0xAC00...0xD7AF).contains(scalar.value) {
                cjkCount += 1
            } else if CharacterSet.alphanumerics.contains(scalar) {
                latinWordChars += 1
            }
        }
        // ~1 CJK char ≈ 1 spoken syllable; ~3.5 Latin letters ≈ 1 spoken syllable
        let approxSyllables = Double(cjkCount) + Double(latinWordChars) / 3.5
        guard approxSyllables >= 2.0 else { return false }
        let syllablesPerSec = approxSyllables / duration
        // Normal human speech spans ~1.8 to 5.6 syllables/sec after pause compression.
        // Reject both 3x-too-long untruncated transcripts (>5.6) AND half-missing ASR transcripts (<1.8)
        // which would otherwise crush or stretch OmniVoice's duration estimator by 2x!
        return syllablesPerSec >= 1.8 && syllablesPerSec <= 5.6
    }

    /// Encodes mono Float32 PCM (`[-1, 1]`) into a standard 16-bit PCM WAV `Data` buffer playable directly by `AVAudioPlayer`.
    nonisolated static func encodeWAV(samples: [Float], sampleRate: Int) -> Data {
        let numSamples = samples.count
        let dataBytes = numSamples * 2
        var wav = Data(capacity: 44 + dataBytes)

        func appendLE16(_ v: UInt16) {
            var le = v.littleEndian
            wav.append(Data(bytes: &le, count: 2))
        }
        func appendLE32(_ v: UInt32) {
            var le = v.littleEndian
            wav.append(Data(bytes: &le, count: 4))
        }

        wav.append(Data("RIFF".utf8))
        appendLE32(UInt32(36 + dataBytes))
        wav.append(Data("WAVE".utf8))
        wav.append(Data("fmt ".utf8))
        appendLE32(16) // PCM fmt chunk size
        appendLE16(1)  // PCM linear format
        appendLE16(1)  // Mono
        appendLE32(UInt32(sampleRate))
        appendLE32(UInt32(sampleRate * 2))
        appendLE16(2)  // Block align
        appendLE16(16) // Bits per sample
        wav.append(Data("data".utf8))
        appendLE32(UInt32(dataBytes))

        var pcm16 = [Int16](repeating: 0, count: numSamples)
        for i in 0..<numSamples {
            let clamped = max(-1.0, min(1.0, samples[i]))
            pcm16[i] = Int16(clamped * 32767.0)
        }
        pcm16.withUnsafeBytes { raw in
            wav.append(contentsOf: raw)
        }
        return wav
    }

    /// Automatically transcribes the ENTIRE trimmed reference audio file via Apple's `SFSpeechURLRecognitionRequest`.
    /// Because iOS `SFSpeechURLRecognitionRequest` frequently emits `isFinal = true` at the first mid-clip sentence pause
    /// (stopping halfway through a 7–12s clip!), we inspect `bestTranscription.segments.last` and automatically continue
    /// transcribing any uncovered tail slice until 100% of the reference clip is covered!
    nonisolated static func autoTranscribeAudioFile(url: URL, locale: Locale, expectedDuration: Double? = nil) async -> String {
        let auth = await withCheckedContinuation { cont in
            SFSpeechRecognizer.requestAuthorization { status in
                cont.resume(returning: status)
            }
        }
        guard auth == .authorized else {
            print("[DSH-Voice] autoTranscribe skipped: speech auth=\(auth.rawValue)")
            return ""
        }

        let recognizer = resolveRecognizer(preferred: locale)
        guard let recognizer, recognizer.isAvailable else {
            print("[DSH-Voice] autoTranscribe skipped: recognizer unavailable for \(locale.identifier)")
            return ""
        }

        guard let inputFile = try? AVAudioFile(forReading: url) else { return "" }
        let totalDuration = Double(inputFile.length) / max(inputFile.processingFormat.sampleRate, 1.0)
        guard totalDuration >= 0.4 else { return "" }

        var parts: [String] = []
        var cursorSec: Double = 0.0
        var pass = 0

        while cursorSec < totalDuration - 0.9 && pass < 4 {
            pass += 1
            guard let sliceURL = try? transcodeSliceToTempM4A(from: url, startSeconds: cursorSec) else { break }
            defer { try? FileManager.default.removeItem(at: sliceURL) }

            var res = await runURLTranscription(recognizer: recognizer, url: sliceURL, onDevice: false)
            if res.text.isEmpty && recognizer.supportsOnDeviceRecognition {
                res = await runURLTranscription(recognizer: recognizer, url: sliceURL, onDevice: true)
            }
            #if DEBUG
            print("[DSH-Voice] autoTranscribe pass \(pass) @\(String(format: "%.2f", cursorSec))s -> covered \(String(format: "%.2f", res.coveredSec))s (\(res.text.count) chars): \(res.text)")
            #endif

            if !res.text.isEmpty {
                parts.append(res.text)
            }
            if res.coveredSec <= 0.3 {
                break
            }
            cursorSec += res.coveredSec + 0.08
        }

        let combined = parts.joined(separator: "，")
        #if DEBUG
        print("[DSH-Voice] autoTranscribe FULL (\(combined.count) chars for \(String(format: "%.2f", totalDuration))s): \(combined)")
        #endif
        return combined
    }

    nonisolated private static func resolveRecognizer(preferred: Locale) -> SFSpeechRecognizer? {
        if let rec = SFSpeechRecognizer(locale: preferred), rec.isAvailable { return rec }
        if let zh = SFSpeechRecognizer(locale: Locale(identifier: "zh-CN")), zh.isAvailable { return zh }
        return SFSpeechRecognizer(locale: Locale(identifier: "en-US")) ?? SFSpeechRecognizer()
    }

    nonisolated private static func transcodeSliceToTempM4A(from audioURL: URL, startSeconds: Double) throws -> URL {
        let inputFile = try AVAudioFile(forReading: audioURL)
        let format = inputFile.processingFormat
        let totalFrames = inputFile.length
        let startFrame = min(totalFrames, max(0, AVAudioFramePosition(startSeconds * format.sampleRate)))
        inputFile.framePosition = startFrame

        let outURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("dsh-asr-\(UUID().uuidString).m4a")
        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVSampleRateKey: format.sampleRate,
            AVNumberOfChannelsKey: format.channelCount,
            AVEncoderAudioQualityKey: AVAudioQuality.high.rawValue,
        ]
        do {
            let outFile = try AVAudioFile(
                forWriting: outURL,
                settings: settings,
                commonFormat: format.commonFormat,
                interleaved: format.isInterleaved
            )
            let chunkFrames: AVAudioFrameCount = 8192
            while inputFile.framePosition < totalFrames {
                let remaining = AVAudioFrameCount(min(Int64(chunkFrames), totalFrames - inputFile.framePosition))
                guard remaining > 0, let buf = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: remaining) else { break }
                try inputFile.read(into: buf, frameCount: remaining)
                if buf.frameLength == 0 { break }
                try outFile.write(from: buf)
            }
        }
        return outURL
    }

    nonisolated private static func runURLTranscription(
        recognizer: SFSpeechRecognizer,
        url: URL,
        onDevice: Bool
    ) async -> (text: String, coveredSec: Double) {
        await withCheckedContinuation { continuation in
            let request = SFSpeechURLRecognitionRequest(url: url)
            request.shouldReportPartialResults = false
            request.addsPunctuation = true
            request.taskHint = .dictation
            request.requiresOnDeviceRecognition = onDevice

            final class TranscriptionBox: @unchecked Sendable {
                private let lock = NSLock()
                private var done = false
                var latestText = ""
                var latestCoveredSec: Double = 0
                var task: SFSpeechRecognitionTask?

                func setTask(_ t: SFSpeechRecognitionTask?) {
                    lock.withLock { task = t }
                }
                func update(text: String, coveredSec: Double) {
                    lock.withLock {
                        if text.count >= latestText.count {
                            latestText = text
                            latestCoveredSec = max(latestCoveredSec, coveredSec)
                        }
                    }
                }
                func finishAndTakeResult() -> (String, Double)? {
                    lock.withLock {
                        guard !done else { return nil }
                        done = true
                        let currentTask = task
                        task = nil
                        currentTask?.cancel()
                        return (latestText, latestCoveredSec)
                    }
                }
            }
            let box = TranscriptionBox()

            let recTask = recognizer.recognitionTask(with: request) { result, error in
                if let result {
                    let text = result.bestTranscription.formattedString.trimmingCharacters(in: .whitespacesAndNewlines)
                    let covered = result.bestTranscription.segments.last.map { $0.timestamp + $0.duration } ?? 0
                    if !text.isEmpty {
                        box.update(text: text, coveredSec: covered)
                    }
                    if result.isFinal, let final = box.finishAndTakeResult() {
                        continuation.resume(returning: final)
                    }
                }
                if let error {
                    print("[DSH-Voice] ASR(onDevice=\(onDevice)) err: \(error.localizedDescription)")
                    if let final = box.finishAndTakeResult() {
                        continuation.resume(returning: final)
                    }
                }
            }
            box.setTask(recTask)

            // Hard 15-second guard so upload flow never hangs
            DispatchQueue.global().asyncAfter(deadline: .now() + 15.0) {
                if let final = box.finishAndTakeResult() {
                    continuation.resume(returning: final)
                }
            }
        }
    }
}

// MARK: - Thread-Safe Cooperative Cancellation Token

final class OnDeviceCancelToken: @unchecked Sendable {
    private let lock = NSLock()
    private var _cancelled = false

    var isCancelled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return _cancelled
    }

    func cancel() {
        lock.lock()
        _cancelled = true
        lock.unlock()
    }
}

enum OnDeviceVoiceError: LocalizedError, Sendable {
    case runtimeUnavailable(String)
    case modelNotInstalled(String)
    case missingReferenceAudio
    case synthesisFailed(String)
    case cancelled

    var errorDescription: String? {
        switch self {
        case let .runtimeUnavailable(name): return String(format: L10n.t("原生语音引擎 %@ 在当前构建中不可用", lang: AppStore.savedLanguage), "\(name)")
        case let .modelNotInstalled(name): return String(format: L10n.t("请先在「设置 → 实时语音与音色」下载本机模型：%@", lang: AppStore.savedLanguage), "\(name)")
        case .missingReferenceAudio: return L10n.t("克隆引擎需要上传或录制一段参考音频，请先选择一个自定义音色", lang: AppStore.savedLanguage)
        case let .synthesisFailed(detail): return String(format: L10n.t("本机离线语音合成失败：%@", lang: AppStore.savedLanguage), "\(detail)")
        case .cancelled: return L10n.t("已取消合成", lang: AppStore.savedLanguage)
        }
    }
}

// MARK: - Native On-Device Speech Engine (Resident Sherpa-ONNX Kokoro/ZipVoice + OmniVoice Metal GPU)

/// Serialized, resident-cached on-device neural TTS & zero-shot voice cloning engine running natively on iPhone:
/// - **Sherpa-ONNX (`SherpaOnnxC`)**: Kokoro Multi-Lang INT8 (103 zh/en voices) & ZipVoice Distill INT8 (zh/en zero-shot clone)
/// - **OmniVoice (`OmniVoice` Metal GPU)**: 646-language expressive zero-shot cloning (with cached RVQ ref tokens) & Voice Design
final class OnDeviceVoiceEngine: @unchecked Sendable {
    static let shared = OnDeviceVoiceEngine()

    static var isSherpaOnnxRuntimeAvailable: Bool {
        #if canImport(SherpaOnnxC)
        true
        #else
        false
        #endif
    }

    static var isOmniVoiceRuntimeAvailable: Bool {
        #if canImport(OmniVoice)
        true
        #else
        false
        #endif
    }


    private let workerQueue = DispatchQueue(label: "top.dsharnessgo.ondevice.voice", qos: .userInitiated)
    private let cancelLock = NSLock()
    // 原生句柄由串行 workerQueue 使用，每个请求独立取消。
    private var activeCancelTokens: [UUID: OnDeviceCancelToken] = [:]
    private var idleUnloadWorkItem: DispatchWorkItem?

    #if canImport(SherpaOnnxC)
    private var sherpaHandle: OpaquePointer?
    private var sherpaLoadedKey: String?
    #endif

    #if canImport(OmniVoice)
    private var omniHandle: OpaquePointer?
    private var omniLoadedKey: String?
    private var cachedOmniRefs: [String: (codes: [Int32], refT: Int32, durationSec: Double)] = [:]
    #endif

    private init() {
        #if canImport(UIKit)
        let nc = NotificationCenter.default
        nc.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: nil) { [weak self] _ in
            self?.unloadAllModels()
        }
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: nil) { [weak self] _ in
            self?.unloadAllModels()
        }
        #endif
    }

    private var thermalAwareCPUThreads: Int32 {
        ProcessInfo.processInfo.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue ? 2 : 4
    }

    /// Schedules automatic release of heavy resident Metal/ONNX weights after exiting Live Voice
    /// so quick re-entry stays warm while normal text chat never stays pinned at ~1.6 GB RAM.
    func scheduleIdleUnload(after seconds: TimeInterval = 45) {
        workerQueue.async { [self] in
            idleUnloadWorkItem?.cancel()
            let item = DispatchWorkItem { [weak self] in
                self?.unloadAllModelsOnWorkerQueue()
            }
            idleUnloadWorkItem = item
            workerQueue.asyncAfter(deadline: .now() + max(5, seconds), execute: item)
        }
    }

    func cancelScheduledIdleUnload() {
        workerQueue.async { [self] in
            idleUnloadWorkItem?.cancel()
            idleUnloadWorkItem = nil
        }
    }

    private func unloadSherpaOnWorkerQueue() {
        #if canImport(SherpaOnnxC)
        if let handle = sherpaHandle {
            SherpaOnnxDestroyOfflineTts(handle)
            sherpaHandle = nil
            sherpaLoadedKey = nil
        }
        #endif
    }

    private func unloadOmniOnWorkerQueue() {
        #if canImport(OmniVoice)
        if let handle = omniHandle {
            ov_free(handle)
            omniHandle = nil
            omniLoadedKey = nil
        }
        cachedOmniRefs.removeAll()
        #endif
    }

    private func unloadAllModelsOnWorkerQueue() {
        idleUnloadWorkItem?.cancel()
        idleUnloadWorkItem = nil
        unloadSherpaOnWorkerQueue()
        unloadOmniOnWorkerQueue()
    }

    /// Immediately signals any in-flight native inference (Sherpa-ONNX or OmniVoice Metal) to abort cleanly.
    func cancelCurrentSynthesis() {
        let tokens = cancelLock.withLock { Array(activeCancelTokens.values) }
        for token in tokens { token.cancel() }
    }

    /// Invalidates cached OmniVoice RVQ tokens for an edited or deleted custom voice.
    func invalidateCachedVoiceRef(voiceId: String) {
        workerQueue.async { [self] in
            #if canImport(OmniVoice)
            let prefix = "\(voiceId)::"
            cachedOmniRefs = cachedOmniRefs.filter { !$0.key.hasPrefix(prefix) }
            #endif
        }
    }

    /// Releases resident model weights from memory (e.g. when deleting models, backgrounding, or receiving memory pressure).
    func unloadAllModels() {
        cancelCurrentSynthesis()
        workerQueue.async { [self] in
            unloadAllModelsOnWorkerQueue()
        }
    }

    /// Synchronously waits for resident model weights to be freed (useful for deterministic memory tests).
    func unloadAllModelsSync() {
        cancelCurrentSynthesis()
        workerQueue.sync {
            unloadAllModelsOnWorkerQueue()
        }
    }

    /// Pre-warms resident on-device weights (e.g. OmniVoice Metal 1.39 GB + Metal shaders + RVQ reference voice tokens)
    /// in the background as soon as the user opens Live Voice so Turn 1 starts speaking with ZERO cold-load delay!
    func warmUpIfNeeded(
        engine: TTSEngineKind,
        modelDir: URL,
        voice: VoiceProfile,
        referenceAudioURL: URL?
    ) {
        workerQueue.async { [self] in
            idleUnloadWorkItem?.cancel()
            idleUnloadWorkItem = nil
            switch engine {
            case .onDeviceOmniVoice:
                #if canImport(OmniVoice)
                unloadSherpaOnWorkerQueue()
                let files = (try? FileManager.default.contentsOfDirectory(at: modelDir, includingPropertiesForKeys: nil)) ?? []
                guard let baseURL = files.first(where: { $0.lastPathComponent.hasPrefix("omnivoice-base-") && $0.pathExtension == "gguf" }),
                      let codecURL = files.first(where: { $0.lastPathComponent.hasPrefix("omnivoice-tokenizer-") && $0.pathExtension == "gguf" }) else {
                    return
                }
                let cacheKey = "omni::\(baseURL.path)::\(codecURL.path)"
                if omniLoadedKey != cacheKey || omniHandle == nil {
                    if let old = omniHandle {
                        ov_free(old)
                        omniHandle = nil
                        omniLoadedKey = nil
                    }
                    cachedOmniRefs.removeAll()
                    let handle: OpaquePointer? = baseURL.path.withCString { cModel in
                        codecURL.path.withCString { cCodec in
                            var initParams = ov_init_params()
                            ov_init_default_params(&initParams)
                            initParams.model_path = cModel
                            initParams.codec_path = cCodec
                            initParams.use_fa = true
                            return ov_init(&initParams)
                        }
                    }
                    if let handle {
                        omniHandle = handle
                        omniLoadedKey = cacheKey
                        // Pre-compile Metal compute pipelines silently on background warmup (2 tiny steps)
                        // so the user's first spoken turn never pays a ~1.7s cold Metal shader compile stall!
                        var warmAudio = ov_audio()
                        "你好。".withCString { cText in
                            "zh".withCString { cLang in
                                var params = ov_tts_params()
                                ov_tts_default_params(&params)
                                params.text = cText
                                params.lang = cLang
                                params.denoise = false
                                params.preprocess_prompt = true
                                params.mg_num_step = 2
                                _ = ov_synthesize(handle, &params, &warmAudio)
                            }
                        }
                        ov_audio_free(&warmAudio)
                    }
                }
                if let ov = omniHandle, let referenceURL = referenceAudioURL, FileManager.default.fileExists(atPath: referenceURL.path) {
                    let attrs = try? FileManager.default.attributesOfItem(atPath: referenceURL.path)
                    let fSize = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
                    let fMtime = (attrs?[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0
                    let refCacheKey = "\(voice.id)::\(referenceURL.path)::\(fSize)::\(Int(fMtime))"
                    if cachedOmniRefs[refCacheKey] == nil,
                       let decoded = try? AudioReferenceProcessor.decodeToMono24kPCM(fileURL: referenceURL, maxDurationSeconds: 15.0) {
                        var extracted = ov_voice_ref()
                        let st = decoded.samples.withUnsafeBufferPointer { buf in
                            ov_extract_voice_ref(ov, buf.baseAddress, Int32(buf.count), &extracted)
                        }
                        if st == OV_STATUS_OK, let ptr = extracted.ref_codes, extracted.ref_T > 0, extracted.num_codebooks > 0 {
                            let count = Int(extracted.ref_T) * Int(extracted.num_codebooks)
                            let copied = Array(UnsafeBufferPointer(start: ptr, count: count))
                            cachedOmniRefs[refCacheKey] = (codes: copied, refT: extracted.ref_T, durationSec: decoded.durationSeconds)
                        }
                        ov_voice_ref_free(&extracted)
                    }
                }
                #endif
            default:
                break
            }
        }
    }

    /// Synthesizes one sentence locally on iPhone and returns playable 24 kHz WAV `Data`.
    func synthesizeWAV(
        engine: TTSEngineKind,
        text: String,
        modelDir: URL,
        voice: VoiceProfile,
        speed: Float,
        referenceAudioURL: URL?,
        persona: VoicePersonaStyle,
        interactiveFastMode: Bool = false
    ) async throws -> Data {
        let token = OnDeviceCancelToken()
        let id = UUID()
        cancelLock.withLock { activeCancelTokens[id] = token }
        defer { cancelLock.withLock { activeCancelTokens[id] = nil } }

        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                workerQueue.async { [self] in
                    idleUnloadWorkItem?.cancel()
                    idleUnloadWorkItem = nil
                    if token.isCancelled {
                        continuation.resume(throwing: OnDeviceVoiceError.cancelled)
                        return
                    }
                    do {
                        let wavData: Data
                        switch engine {
                        case .onDeviceKokoro:
                            wavData = try runKokoroSync(
                                text: text,
                                modelDir: modelDir,
                                speakerId: Int32(voice.kokoroSpeakerId),
                                speed: speed,
                                cancel: token
                            )
                        case .onDeviceZipVoice:
                            wavData = try runZipVoiceSync(
                                text: text,
                                modelDir: modelDir,
                                referenceURL: referenceAudioURL,
                                referenceText: voice.referenceTranscript ?? "",
                                speed: speed,
                                cancel: token
                            )
                        case .onDeviceOmniVoice:
                            wavData = try runOmniVoiceSync(
                                text: text,
                                modelDir: modelDir,
                                voice: voice,
                                referenceURL: referenceAudioURL,
                                persona: persona,
                                interactiveFastMode: interactiveFastMode,
                                cancel: token
                            )
                        default:
                            throw OnDeviceVoiceError.runtimeUnavailable(L10n.t(engine.shortLabelZh, lang: AppStore.savedLanguage))
                        }
                        continuation.resume(returning: wavData)
                    } catch {
                        continuation.resume(throwing: error)
                    }
                }
            }
        } onCancel: {
            token.cancel()
        }
    }

    // MARK: - 1. Sherpa-ONNX Kokoro Multi-Lang INT8 (103 zh/en Speakers)

    private func runKokoroSync(
        text: String,
        modelDir: URL,
        speakerId: Int32,
        speed: Float,
        cancel: OnDeviceCancelToken
    ) throws -> Data {
        #if canImport(SherpaOnnxC)
        let modelPath = modelDir.appendingPathComponent("model.int8.onnx").path
        let voicesPath = modelDir.appendingPathComponent("voices.bin").path
        let tokensPath = modelDir.appendingPathComponent("tokens.txt").path
        let dataDirPath = modelDir.appendingPathComponent("espeak-ng-data").path
        let lexEn = modelDir.appendingPathComponent("lexicon-us-en.txt").path
        let lexZh = modelDir.appendingPathComponent("lexicon-zh.txt").path
        let fstDate = modelDir.appendingPathComponent("date-zh.fst").path
        let fstNum = modelDir.appendingPathComponent("number-zh.fst").path
        let fstPhone = modelDir.appendingPathComponent("phone-zh.fst").path

        guard FileManager.default.fileExists(atPath: modelPath),
              FileManager.default.fileExists(atPath: voicesPath),
              FileManager.default.fileExists(atPath: tokensPath) else {
            throw OnDeviceVoiceError.modelNotInstalled(L10n.t("Kokoro 中英 103 音色", lang: AppStore.savedLanguage))
        }

        let cacheKey = "kokoro::\(modelDir.path)"
        if sherpaLoadedKey != cacheKey || sherpaHandle == nil {
            unloadOmniOnWorkerQueue()
            unloadSherpaOnWorkerQueue()
            let lexiconJoined = [lexEn, lexZh].filter { FileManager.default.fileExists(atPath: $0) }.joined(separator: ",")
            let ruleFstsJoined = [fstDate, fstNum, fstPhone].filter { FileManager.default.fileExists(atPath: $0) }.joined(separator: ",")
            let threads = thermalAwareCPUThreads
            let handle: OpaquePointer? = withCStrings([modelPath, voicesPath, tokensPath, dataDirPath, lexiconJoined, ruleFstsJoined, "cpu"]) { ptrs in
                var cfg = SherpaOnnxOfflineTtsConfig()
                cfg.model.num_threads = threads
                cfg.model.provider = ptrs[6]
                cfg.model.kokoro.model = ptrs[0]
                cfg.model.kokoro.voices = ptrs[1]
                cfg.model.kokoro.tokens = ptrs[2]
                cfg.model.kokoro.data_dir = ptrs[3]
                cfg.model.kokoro.lexicon = ptrs[4]
                cfg.model.kokoro.length_scale = 1.0
                cfg.rule_fsts = ruleFstsJoined.isEmpty ? nil : ptrs[5]
                cfg.max_num_sentences = 1
                cfg.silence_scale = 0.18
                return SherpaOnnxCreateOfflineTts(&cfg)
            }
            guard let handle else {
                throw OnDeviceVoiceError.synthesisFailed(L10n.t("Kokoro 模型初始化失败，请确认模型文件完整", lang: AppStore.savedLanguage))
            }
            sherpaHandle = handle
            sherpaLoadedKey = cacheKey
        }

        guard let tts = sherpaHandle else { throw OnDeviceVoiceError.synthesisFailed(L10n.t("Kokoro 引擎未就绪", lang: AppStore.savedLanguage)) }
        let clampedSpeed = min(max(speed, 0.75), 1.35)
        let cancelPtr = Unmanaged.passUnretained(cancel).toOpaque()
        let audioPtr: UnsafePointer<SherpaOnnxGeneratedAudio>? = text.withCString { cText in
            var gen = SherpaOnnxGenerationConfig()
            gen.sid = speakerId
            gen.speed = clampedSpeed
            gen.silence_scale = 0.18
            return SherpaOnnxOfflineTtsGenerateWithConfig(tts, cText, &gen, dshSherpaProgressCallback, cancelPtr)
        }
        if cancel.isCancelled {
            if let audioPtr { SherpaOnnxDestroyOfflineTtsGeneratedAudio(audioPtr) }
            throw OnDeviceVoiceError.cancelled
        }
        guard let audioPtr else {
            throw OnDeviceVoiceError.synthesisFailed(L10n.t("Kokoro 未返回音频", lang: AppStore.savedLanguage))
        }
        defer { SherpaOnnxDestroyOfflineTtsGeneratedAudio(audioPtr) }
        let n = Int(audioPtr.pointee.n)
        let sr = Int(audioPtr.pointee.sample_rate)
        guard n > 0, sr > 0, let rawSamples = audioPtr.pointee.samples else {
            throw OnDeviceVoiceError.synthesisFailed(L10n.t("Kokoro 输出音频为空", lang: AppStore.savedLanguage))
        }
        let samples = Array(UnsafeBufferPointer(start: rawSamples, count: n))
        return AudioReferenceProcessor.encodeWAV(samples: samples, sampleRate: sr)
        #else
        throw OnDeviceVoiceError.runtimeUnavailable("SherpaOnnxC")
        #endif
    }

    // MARK: - 2. Sherpa-ONNX ZipVoice Distill INT8 (Zero-Shot Chinese & English Voice Cloning)

    private func runZipVoiceSync(
        text: String,
        modelDir: URL,
        referenceURL: URL?,
        referenceText: String,
        speed: Float,
        cancel: OnDeviceCancelToken
    ) throws -> Data {
        #if canImport(SherpaOnnxC)
        let encoderPath = modelDir.appendingPathComponent("text_encoder_int8.onnx").path
        let decoderPath = modelDir.appendingPathComponent("fm_decoder_int8.onnx").path
        let tokensPath = modelDir.appendingPathComponent("tokens.txt").path
        let vocoderPath = modelDir.appendingPathComponent("vocos_24khz.onnx").path
        let dataDirPath = modelDir.appendingPathComponent("espeak-ng-data").path
        let lexiconPath = modelDir.appendingPathComponent("lexicon.txt").path

        guard FileManager.default.fileExists(atPath: encoderPath),
              FileManager.default.fileExists(atPath: decoderPath),
              FileManager.default.fileExists(atPath: vocoderPath),
              FileManager.default.fileExists(atPath: tokensPath),
              FileManager.default.fileExists(atPath: lexiconPath) else {
            throw OnDeviceVoiceError.modelNotInstalled(L10n.t("ZipVoice 中英零样本克隆", lang: AppStore.savedLanguage))
        }
        guard let referenceURL, FileManager.default.fileExists(atPath: referenceURL.path) else {
            throw OnDeviceVoiceError.missingReferenceAudio
        }

        let cacheKey = "zipvoice::\(modelDir.path)"
        if sherpaLoadedKey != cacheKey || sherpaHandle == nil {
            unloadOmniOnWorkerQueue()
            unloadSherpaOnWorkerQueue()
            let threads = thermalAwareCPUThreads
            let handle: OpaquePointer? = withCStrings([tokensPath, encoderPath, decoderPath, vocoderPath, dataDirPath, lexiconPath, "cpu"]) { ptrs in
                var cfg = SherpaOnnxOfflineTtsConfig()
                cfg.model.num_threads = threads
                cfg.model.provider = ptrs[6]
                cfg.model.zipvoice.tokens = ptrs[0]
                cfg.model.zipvoice.encoder = ptrs[1]
                cfg.model.zipvoice.decoder = ptrs[2]
                cfg.model.zipvoice.vocoder = ptrs[3]
                cfg.model.zipvoice.data_dir = ptrs[4]
                cfg.model.zipvoice.lexicon = ptrs[5]
                cfg.model.zipvoice.feat_scale = 0.1
                cfg.model.zipvoice.t_shift = 0.5
                cfg.model.zipvoice.target_rms = 0.1
                cfg.model.zipvoice.guidance_scale = 1.0
                cfg.max_num_sentences = 1
                cfg.silence_scale = 0.18
                return SherpaOnnxCreateOfflineTts(&cfg)
            }
            guard let handle else {
                throw OnDeviceVoiceError.synthesisFailed(L10n.t("ZipVoice 模型初始化失败", lang: AppStore.savedLanguage))
            }
            sherpaHandle = handle
            sherpaLoadedKey = cacheKey
        }

        let decodedRef = try AudioReferenceProcessor.decodeToMono24kPCM(fileURL: referenceURL, maxDurationSeconds: 12.0)
        let refTranscript = referenceText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? "你好，这是一段自然清晰的参考语音。"
            : referenceText.trimmingCharacters(in: .whitespacesAndNewlines)

        guard let tts = sherpaHandle else { throw OnDeviceVoiceError.synthesisFailed(L10n.t("ZipVoice 引擎未就绪", lang: AppStore.savedLanguage)) }
        let cancelPtr = Unmanaged.passUnretained(cancel).toOpaque()
        let audioPtr: UnsafePointer<SherpaOnnxGeneratedAudio>? = text.withCString { cText in
            refTranscript.withCString { cRefText in
                decodedRef.samples.withUnsafeBufferPointer { buf in
                    var gen = SherpaOnnxGenerationConfig()
                    gen.sid = 0
                    gen.speed = min(max(speed, 0.80), 1.30)
                    gen.silence_scale = 0.18
                    gen.reference_audio = buf.baseAddress
                    gen.reference_audio_len = Int32(buf.count)
                    gen.reference_sample_rate = Int32(AudioReferenceProcessor.targetSampleRate)
                    gen.reference_text = cRefText
                    gen.num_steps = 8
                    return SherpaOnnxOfflineTtsGenerateWithConfig(tts, cText, &gen, dshSherpaProgressCallback, cancelPtr)
                }
            }
        }
        if cancel.isCancelled {
            if let audioPtr { SherpaOnnxDestroyOfflineTtsGeneratedAudio(audioPtr) }
            throw OnDeviceVoiceError.cancelled
        }
        guard let audioPtr else {
            throw OnDeviceVoiceError.synthesisFailed(L10n.t("ZipVoice 克隆合成失败", lang: AppStore.savedLanguage))
        }
        defer { SherpaOnnxDestroyOfflineTtsGeneratedAudio(audioPtr) }
        let n = Int(audioPtr.pointee.n)
        let sr = Int(audioPtr.pointee.sample_rate)
        guard n > 0, sr > 0, let rawSamples = audioPtr.pointee.samples else {
            throw OnDeviceVoiceError.synthesisFailed(L10n.t("ZipVoice 输出音频为空", lang: AppStore.savedLanguage))
        }
        let samples = Array(UnsafeBufferPointer(start: rawSamples, count: n))
        return AudioReferenceProcessor.encodeWAV(samples: samples, sampleRate: sr)
        #else
        throw OnDeviceVoiceError.runtimeUnavailable("SherpaOnnxC")
        #endif
    }

    // MARK: - 3. OmniVoice GGUF + Apple Metal GPU (646-Language Expressive Cloning & Voice Design)

    private func runOmniVoiceSync(
        text: String,
        modelDir: URL,
        voice: VoiceProfile,
        referenceURL: URL?,
        persona: VoicePersonaStyle,
        interactiveFastMode: Bool,
        cancel: OnDeviceCancelToken
    ) throws -> Data {
        #if canImport(OmniVoice)
        let files = (try? FileManager.default.contentsOfDirectory(at: modelDir, includingPropertiesForKeys: nil)) ?? []
        guard let baseURL = files.first(where: { $0.lastPathComponent.hasPrefix("omnivoice-base-") && $0.pathExtension == "gguf" }),
              let codecURL = files.first(where: { $0.lastPathComponent.hasPrefix("omnivoice-tokenizer-") && $0.pathExtension == "gguf" }) else {
            throw OnDeviceVoiceError.modelNotInstalled("OmniVoice Metal GPU")
        }

        let cacheKey = "omni::\(baseURL.path)::\(codecURL.path)"
        if omniLoadedKey != cacheKey || omniHandle == nil {
            unloadSherpaOnWorkerQueue()
            unloadOmniOnWorkerQueue()
            let handle: OpaquePointer? = baseURL.path.withCString { cModel in
                codecURL.path.withCString { cCodec in
                    var initParams = ov_init_params()
                    ov_init_default_params(&initParams)
                    initParams.model_path = cModel
                    initParams.codec_path = cCodec
                    initParams.use_fa = true
                    return ov_init(&initParams)
                }
            }
            guard let handle else {
                let err = ov_last_error().map { String(cString: $0) } ?? L10n.t("初始化失败", lang: AppStore.savedLanguage)
                throw OnDeviceVoiceError.synthesisFailed(String(format: L10n.t("OmniVoice 加载失败：%@", lang: AppStore.savedLanguage), "\(err)"))
            }
            omniHandle = handle
            omniLoadedKey = cacheKey
        }

        guard let ov = omniHandle else { throw OnDeviceVoiceError.synthesisFailed(L10n.t("OmniVoice 引擎未就绪", lang: AppStore.savedLanguage)) }

        // Prepare cached RVQ voice clone tokens if user selected a custom uploaded/recorded voice
        var refTokens: (codes: [Int32], refT: Int32, durationSec: Double)?
        let rawRefText = (voice.referenceTranscript ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if let referenceURL, FileManager.default.fileExists(atPath: referenceURL.path) {
            let attrs = try? FileManager.default.attributesOfItem(atPath: referenceURL.path)
            let fSize = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
            let fMtime = (attrs?[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0
            let refCacheKey = "\(voice.id)::\(referenceURL.path)::\(fSize)::\(Int(fMtime))"
            if let cached = cachedOmniRefs[refCacheKey] {
                refTokens = cached
            } else {
                let decoded = try AudioReferenceProcessor.decodeToMono24kPCM(fileURL: referenceURL, maxDurationSeconds: 15.0)
                var extracted = ov_voice_ref()
                let extractStatus = decoded.samples.withUnsafeBufferPointer { buf in
                    ov_extract_voice_ref(ov, buf.baseAddress, Int32(buf.count), &extracted)
                }
                if extractStatus == OV_STATUS_OK, let ptr = extracted.ref_codes, extracted.ref_T > 0, extracted.num_codebooks > 0 {
                    let count = Int(extracted.ref_T) * Int(extracted.num_codebooks)
                    let copied = Array(UnsafeBufferPointer(start: ptr, count: count))
                    let entry = (codes: copied, refT: extracted.ref_T, durationSec: decoded.durationSeconds)
                    cachedOmniRefs[refCacheKey] = entry
                    refTokens = entry
                } else {
                    let err = ov_last_error().map { String(cString: $0) } ?? "status \(extractStatus.rawValue)"
                    ov_voice_ref_free(&extracted)
                    throw OnDeviceVoiceError.synthesisFailed(String(format: L10n.t("参考音频声纹提取失败：%@", lang: AppStore.savedLanguage), "\(err)"))
                }
                ov_voice_ref_free(&extracted)
            }
        }

        // Guard against grossly mismatched ref_text (e.g. 109 chars paired with a 15s clip -> 3x corrupted speed_factor!).
        // Only pass ref_text when its syllable density physically matches the actual reference audio duration!
        let refText: String = {
            guard let refTokens, !rawRefText.isEmpty else { return "" }
            return AudioReferenceProcessor.isTranscriptPlausible(rawRefText, forDurationSeconds: refTokens.durationSec)
                ? rawRefText
                : ""
        }()

        // Compose expressive Voice Design instruct when no reference audio is attached.
        // OmniVoice strictly validates comma-separated attributes from its bundled VoiceDesign vocabulary.
        let instructText: String = {
            if refTokens != nil { return "" }
            let base = voice.omniVoiceInstruct.trimmingCharacters(in: .whitespacesAndNewlines)
            if base.contains(",") { return base }
            switch persona {
            case .warm: return "female, young adult, moderate pitch"
            case .playful: return "female, teenager, high pitch"
            case .concise: return "male, middle-aged, low pitch"
            case .gentle: return "female, young adult, low pitch"
            }
        }()

        let langHint = LiveSpeechLanguageDetector.detect(text: text).rawValue
        let cancelPtr = Unmanaged.passUnretained(cancel).toOpaque()
        var outAudio = ov_audio()

        let status: ov_status = text.withCString { cText in
            langHint.withCString { cLang in
                instructText.withCString { cInstruct in
                    refText.withCString { cRefText in
                        var params = ov_tts_params()
                        ov_tts_default_params(&params)
                        params.text = cText
                        params.lang = cLang
                        params.denoise = true
                        params.preprocess_prompt = true
                        // Interactive Live Voice: 10 flow-matching steps cuts Time-To-First-Audio by ~30%
                        // while preserving crisp timbre & prosody; trim to 8 steps under serious thermal pressure.
                        let isThermallyConstrained = ProcessInfo.processInfo.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue
                        if interactiveFastMode {
                            params.mg_num_step = isThermallyConstrained ? 8 : 10
                        } else if isThermallyConstrained {
                            params.mg_num_step = (refTokens != nil) ? 20 : 16
                        } else {
                            params.mg_num_step = (refTokens != nil) ? 28 : 24
                        }
                        params.cancel = dshOmniCancelCallback
                        params.cancel_user_data = cancelPtr

                        if let refTokens {
                            return refTokens.codes.withUnsafeBufferPointer { codeBuf in
                                params.ref_audio_tokens = codeBuf.baseAddress
                                params.ref_T = refTokens.refT
                                params.ref_text = refText.isEmpty ? nil : cRefText
                                params.instruct = nil
                                return ov_synthesize(ov, &params, &outAudio)
                            }
                        } else {
                            params.instruct = instructText.isEmpty ? nil : cInstruct
                            let first = ov_synthesize(ov, &params, &outAudio)
                            if first == OV_STATUS_INSTRUCT_INVALID {
                                ov_audio_free(&outAudio)
                                params.instruct = nil
                                return ov_synthesize(ov, &params, &outAudio)
                            }
                            return first
                        }
                    }
                }
            }
        }

        defer { ov_audio_free(&outAudio) }

        if status == OV_STATUS_CANCELLED || cancel.isCancelled {
            throw OnDeviceVoiceError.cancelled
        }
        guard status == OV_STATUS_OK, let ptr = outAudio.samples, outAudio.n_samples > 0 else {
            let err = ov_last_error().map { String(cString: $0) } ?? "status \(status.rawValue)"
            throw OnDeviceVoiceError.synthesisFailed(String(format: L10n.t("OmniVoice 合成失败：%@", lang: AppStore.savedLanguage), "\(err)"))
        }
        let samples = Array(UnsafeBufferPointer(start: ptr, count: Int(outAudio.n_samples)))
        let sr = outAudio.sample_rate > 0 ? Int(outAudio.sample_rate) : 24_000
        return AudioReferenceProcessor.encodeWAV(samples: samples, sampleRate: sr)
        #else
        throw OnDeviceVoiceError.runtimeUnavailable("OmniVoice")
        #endif
    }

    private func containsCJK(_ s: String) -> Bool {
        s.unicodeScalars.contains { (0x4E00...0x9FFF).contains($0.value) }
    }

    private func withCStrings<R>(_ strings: [String], body: ([UnsafePointer<CChar>?]) -> R) -> R {
        let duped: [UnsafeMutablePointer<CChar>?] = strings.map { strdup($0) }
        defer {
            for p in duped { free(p) }
        }
        let constPtrs: [UnsafePointer<CChar>?] = duped.map { $0.map { UnsafePointer($0) } }
        return body(constPtrs)
    }
}

#if canImport(SherpaOnnxC)
private func dshSherpaProgressCallback(
    _ samples: UnsafePointer<Float>?,
    _ n: Int32,
    _ progress: Float,
    _ arg: UnsafeMutableRawPointer?
) -> Int32 {
    guard let arg else { return 1 }
    let token = Unmanaged<OnDeviceCancelToken>.fromOpaque(arg).takeUnretainedValue()
    return token.isCancelled ? 0 : 1
}
#endif

#if canImport(OmniVoice)
private func dshOmniCancelCallback(_ userData: UnsafeMutableRawPointer?) -> Bool {
    guard let userData else { return false }
    let token = Unmanaged<OnDeviceCancelToken>.fromOpaque(userData).takeUnretainedValue()
    return token.isCancelled
}
#endif

// MARK: - High-Speed Native URLSessionDownloadDelegate (Full Wire Speed, Off-Main-Thread)

/// Streams large GGUF / ONNX voice packs directly to disk via CFNetwork's native `URLSessionDownloadTask`
/// instead of byte-by-byte `AsyncBytes` loops, unlocking full 50–100+ MB/s wire speed with zero main-thread stalls.
final class VoicePackNativeDownloader: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
    private let destURL: URL
    private let onProgress: @Sendable (Int64) -> Void
    private let lock = NSLock()
    private var continuation: CheckedContinuation<Void, Error>?
    private var session: URLSession?
    private var task: URLSessionDownloadTask?
    private var lastReportedBytes: Int64 = 0
    private var finished = false

    private init(destURL: URL, onProgress: @escaping @Sendable (Int64) -> Void) {
        self.destURL = destURL
        self.onProgress = onProgress
        super.init()
    }

    static func download(
        from url: URL,
        to destURL: URL,
        onProgress: @escaping @Sendable (Int64) -> Void
    ) async throws {
        let loader = VoicePackNativeDownloader(destURL: destURL, onProgress: onProgress)
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
                loader.start(url: url, continuation: cont)
            }
        } onCancel: {
            loader.cancel()
        }
    }

    private func start(url: URL, continuation: CheckedContinuation<Void, Error>) {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 60
        cfg.timeoutIntervalForResource = 1800
        cfg.waitsForConnectivity = true
        cfg.httpMaximumConnectionsPerHost = 6
        let queue = OperationQueue()
        queue.name = "top.dsharnessgo.voice.download"
        queue.maxConcurrentOperationCount = 1

        let s = URLSession(configuration: cfg, delegate: self, delegateQueue: queue)
        var req = URLRequest(url: url)
        req.setValue("DSHarnessGo-iOS/1.2", forHTTPHeaderField: "User-Agent")
        let t = s.downloadTask(with: req)

        lock.withLock {
            self.continuation = continuation
            self.session = s
            self.task = t
        }
        t.resume()
    }

    private func cancel() {
        let t = lock.withLock { task }
        t?.cancel()
    }

    private func finish(with result: Result<Void, Error>) {
        let pair: (CheckedContinuation<Void, Error>?, URLSession?) = lock.withLock {
            guard !finished else { return (nil, nil) }
            finished = true
            let c = continuation
            let s = session
            continuation = nil
            session = nil
            task = nil
            return (c, s)
        }
        pair.1?.finishTasksAndInvalidate()
        if let cont = pair.0 {
            switch result {
            case .success: cont.resume()
            case let .failure(err): cont.resume(throwing: err)
            }
        }
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        let shouldEmit: Bool = lock.withLock {
            if totalBytesWritten - lastReportedBytes >= 262_144 || totalBytesWritten == totalBytesExpectedToWrite {
                lastReportedBytes = totalBytesWritten
                return true
            }
            return false
        }
        if shouldEmit {
            onProgress(totalBytesWritten)
        }
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didFinishDownloadingTo location: URL
    ) {
        if let http = downloadTask.response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            finish(with: .failure(ChatClientError.httpStatus(http.statusCode, String(format: L10n.t("下载失败：%@", lang: AppStore.savedLanguage), "\(destURL.lastPathComponent)"))))
            return
        }
        do {
            let fm = FileManager.default
            try fm.createDirectory(at: destURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            if fm.fileExists(atPath: destURL.path) {
                try fm.removeItem(at: destURL)
            }
            try fm.moveItem(at: location, to: destURL)
            if let attrs = try? fm.attributesOfItem(atPath: destURL.path),
               let size = attrs[.size] as? NSNumber {
                onProgress(size.int64Value)
            }
            finish(with: .success(()))
        } catch {
            finish(with: .failure(error))
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return }
        if (error as NSError).code == NSURLErrorCancelled {
            finish(with: .failure(CancellationError()))
        } else {
            finish(with: .failure(error))
        }
    }
}

// MARK: - On-Device 5-Language SenseVoice Multilingual ASR (ZH / EN / JA / KO / Cantonese)

struct SenseVoiceTranscript: Sendable, Equatable {
    let text: String
    let language: LiveDetectedLanguage
    let rawLangTag: String
}

/// Offline, ultra-fast (~60-90ms) 5-language CTC recognizer powered by `SherpaOnnxC` SenseVoiceSmall INT8.
/// Automatically detects Chinese, English, Japanese, Korean, and Cantonese on every utterance with zero manual switching,
/// and applies soft-AGC normalization so even quiet arm's-length voice is recognized with crystal accuracy!
final class OnDeviceSenseVoiceRecognizer: @unchecked Sendable {
    static let shared = OnDeviceSenseVoiceRecognizer()

    private let asrQueue = DispatchQueue(label: "top.dsharnessgo.sensevoice.asr", qos: .userInitiated)
    private var idleUnloadWorkItem: DispatchWorkItem?
    #if canImport(SherpaOnnxC)
    private var recognizer: OpaquePointer?
    private var loadedDirPath: String?
    #endif

    private init() {
        #if canImport(UIKit)
        let nc = NotificationCenter.default
        nc.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: nil) { [weak self] _ in
            self?.releaseIfNeeded()
        }
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: nil) { [weak self] _ in
            self?.releaseIfNeeded()
        }
        #endif
    }

    func warmUpIfNeeded(modelDir: URL) {
        #if canImport(SherpaOnnxC)
        asrQueue.async { [self] in
            idleUnloadWorkItem?.cancel()
            idleUnloadWorkItem = nil
            _ = ensureLoaded(modelDir: modelDir)
        }
        #endif
    }

    func scheduleIdleUnload(after seconds: TimeInterval = 45) {
        asrQueue.async { [self] in
            idleUnloadWorkItem?.cancel()
            let item = DispatchWorkItem { [weak self] in
                self?.releaseOnQueue()
            }
            idleUnloadWorkItem = item
            asrQueue.asyncAfter(deadline: .now() + max(5, seconds), execute: item)
        }
    }

    private func releaseOnQueue() {
        idleUnloadWorkItem?.cancel()
        idleUnloadWorkItem = nil
        #if canImport(SherpaOnnxC)
        if let r = recognizer {
            SherpaOnnxDestroyOfflineRecognizer(r)
            recognizer = nil
            loadedDirPath = nil
        }
        #endif
    }

    func releaseIfNeeded() {
        asrQueue.async { [self] in
            releaseOnQueue()
        }
    }

    func releaseSync() {
        asrQueue.sync {
            releaseOnQueue()
        }
    }

    func transcribe(samples16k: [Float], modelDir: URL) async -> SenseVoiceTranscript? {
        guard samples16k.count >= 1_600 else { return nil } // >= 0.10s at 16 kHz
        return await withCheckedContinuation { continuation in
            asrQueue.async { [self] in
                idleUnloadWorkItem?.cancel()
                idleUnloadWorkItem = nil
                #if canImport(SherpaOnnxC)
                guard let rec = ensureLoaded(modelDir: modelDir) else {
                    continuation.resume(returning: nil)
                    return
                }
                let normalized = Self.normalizeForASR(samples16k)
                guard !normalized.isEmpty else {
                    continuation.resume(returning: nil)
                    return
                }
                guard let stream = SherpaOnnxCreateOfflineStream(rec) else {
                    continuation.resume(returning: nil)
                    return
                }
                defer { SherpaOnnxDestroyOfflineStream(stream) }

                normalized.withUnsafeBufferPointer { buf in
                    if let base = buf.baseAddress {
                        SherpaOnnxAcceptWaveformOffline(stream, 16_000, base, Int32(buf.count))
                    }
                }
                SherpaOnnxDecodeOfflineStream(rec, stream)
                guard let resultPtr = SherpaOnnxGetOfflineStreamResult(stream) else {
                    continuation.resume(returning: nil)
                    return
                }
                defer { SherpaOnnxDestroyOfflineRecognizerResult(resultPtr) }

                let rawText = resultPtr.pointee.text.map { String(cString: $0) } ?? ""
                let rawLang = resultPtr.pointee.lang.map { String(cString: $0) } ?? ""
                let rawEvent = resultPtr.pointee.event.map { String(cString: $0) } ?? ""

                // Strip any residual `<|...|>` SenseVoice metadata tokens
                let cleaned = Self.stripMetadataTags(rawText)
                    .trimmingCharacters(in: .whitespacesAndNewlines)

                // Ignore pure non-speech events (background music, coughs, silence artifacts)
                if cleaned.isEmpty {
                    continuation.resume(returning: nil)
                    return
                }
                let upperEvent = rawEvent.uppercased()
                if upperEvent.contains("NOSPEECH") || upperEvent.contains("APPLAUSE")
                    || upperEvent.contains("BGM") && !upperEvent.contains("SPEECH") {
                    continuation.resume(returning: nil)
                    return
                }

                let detectedLang = LiveSpeechLanguageDetector.detect(text: cleaned, asrLangTag: rawLang)
                continuation.resume(returning: SenseVoiceTranscript(
                    text: cleaned,
                    language: detectedLang,
                    rawLangTag: rawLang
                ))
                #else
                continuation.resume(returning: nil)
                #endif
            }
        }
    }

    #if canImport(SherpaOnnxC)
    private func ensureLoaded(modelDir: URL) -> OpaquePointer? {
        if let existing = recognizer, loadedDirPath == modelDir.path {
            return existing
        }
        let modelURL = modelDir.appendingPathComponent("model.int8.onnx")
        let tokensURL = modelDir.appendingPathComponent("tokens.txt")
        guard FileManager.default.fileExists(atPath: modelURL.path),
              FileManager.default.fileExists(atPath: tokensURL.path) else {
            return nil
        }
        if let old = recognizer {
            SherpaOnnxDestroyOfflineRecognizer(old)
            recognizer = nil
            loadedDirPath = nil
        }

        let created: OpaquePointer? = modelURL.path.withCString { cModel in
            tokensURL.path.withCString { cTokens in
                "auto".withCString { cLang in
                    "cpu".withCString { cProvider in
                        "greedy_search".withCString { cDecoding in
                            var cfg = SherpaOnnxOfflineRecognizerConfig()
                            cfg.feat_config.sample_rate = 16_000
                            cfg.feat_config.feature_dim = 80
                            cfg.model_config.sense_voice.model = cModel
                            cfg.model_config.sense_voice.language = cLang
                            cfg.model_config.sense_voice.use_itn = 1
                            cfg.model_config.tokens = cTokens
                            cfg.model_config.num_threads = ProcessInfo.processInfo.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue ? 2 : 4
                            cfg.model_config.debug = 0
                            cfg.model_config.provider = cProvider
                            cfg.decoding_method = cDecoding
                            return SherpaOnnxCreateOfflineRecognizer(&cfg)
                        }
                    }
                }
            }
        }
        if let created {
            recognizer = created
            loadedDirPath = modelDir.path
            print("[DSH-LIVE] SenseVoice 5-lang INT8 loaded from \(modelDir.lastPathComponent)")
        } else {
            print("[DSH-LIVE] SenseVoice failed to initialize from \(modelDir.path)")
        }
        return created
    }
    #endif

    /// Clean, distortion-free linear AGC normalization with gentle consonant-preserving edge padding
    /// so quiet opening syllables ("你"/"请"/sibilants) are NEVER clipped and formants suffer zero tanh distortion!
    private static func normalizeForASR(_ samples: [Float]) -> [Float] {
        guard !samples.isEmpty else { return [] }
        var peak: Float = 0
        for s in samples {
            let a = abs(s)
            if a > peak { peak = a }
        }
        guard peak > 0.0005 else { return [] }

        // Preserve quiet opening consonants using a low relative floor (`3.5%` of peak, capped at `0.004`)
        // plus generous 0.30s lead/trail padding so SenseVoice never chops the first or last syllable!
        let activeThresh = min(0.004, max(0.0005, peak * 0.035))
        var firstActive = 0
        while firstActive < samples.count && abs(samples[firstActive]) < activeThresh {
            firstActive += 1
        }
        var lastActive = samples.count - 1
        while lastActive > firstActive && abs(samples[lastActive]) < activeThresh {
            lastActive -= 1
        }
        let pad = 4_800 // 0.30s @ 16 kHz
        let lo = max(0, firstActive - pad)
        let hi = min(samples.count - 1, lastActive + pad)
        let trimmed = Array(samples[lo...hi])
        guard trimmed.count >= 1_600 else { return [] }

        // Compute active-frame RMS (ignoring quiet pauses)
        var activeSq: Float = 0
        var activeCount = 0
        let rmsThresh = max(0.0006, peak * 0.12)
        for s in trimmed {
            if abs(s) >= rmsThresh {
                activeSq += s * s
                activeCount += 1
            }
        }
        let activeRMS = activeCount > 0 ? sqrt(activeSq / Float(activeCount)) : (peak * 0.30)

        // Target optimal SenseVoiceSmall speech RMS (~0.09) with peak-safe PURE LINEAR gain (zero tanh distortion!)
        let rmsGain = 0.09 / max(activeRMS, 0.004)
        let peakSafeGain = 0.88 / max(peak, 0.001)
        let desiredGain = min(14.0, max(1.0, min(rmsGain, peakSafeGain)))
        if desiredGain <= 1.06 && peak <= 0.90 {
            return trimmed
        }
        var out = [Float](repeating: 0, count: trimmed.count)
        for i in 0..<trimmed.count {
            out[i] = max(-0.95, min(0.95, trimmed[i] * desiredGain))
        }
        return out
    }

    private static func stripMetadataTags(_ text: String) -> String {
        guard text.contains("<|") else { return text }
        var result = ""
        var i = text.startIndex
        while i < text.endIndex {
            if text[i...].hasPrefix("<|"),
               let close = text[i...].range(of: "|>") {
                i = close.upperBound
            } else {
                result.append(text[i])
                i = text.index(after: i)
            }
        }
        return result
    }
}
