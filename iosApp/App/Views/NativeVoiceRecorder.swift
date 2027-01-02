import Accelerate
import AVFoundation
import DSHarnessCore
import Foundation
import Speech
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

private struct BargeInPlaybackSnapshot: Sendable {
    let active: Bool
    let endedAt: Date
    let reference: String

    func hadPlayback(at time: Date) -> Bool {
        active || time.timeIntervalSince(endedAt) < 0.45
    }
}

/// Thread-safe, `nonisolated` audio & Speech framework bridge so Swift 6 `@MainActor` isolation
/// never triggers `dispatch_assert_queue(main)` crashes on TCC or CoreAudio background threads.
/// Thread-safe holder allowing the CoreAudio tap to forward live PCM buffers to a hot-swapped
/// `SFSpeechAudioBufferRecognitionRequest` AND feed 16 kHz resampled PCM to SenseVoice multilingual ASR
/// without ever stopping or restarting `AVAudioEngine`!
private final class AudioTapRequestBox: @unchecked Sendable {
    private let lock = NSLock()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var preampEnabled = true
    private var playback = BargeInPlaybackSnapshot(active: false, endedAt: .distantPast, reference: "")

    var playbackSnapshot: BargeInPlaybackSnapshot {
        get { lock.withLock { playback } }
        set { lock.withLock { playback = newValue } }
    }

    private var drainStartUptime: TimeInterval = 0
    private var drainUntilUptime: TimeInterval = 0

    func setPostStopDrain(seconds: TimeInterval) {
        lock.withLock {
            if seconds > 0 {
                let now = ProcessInfo.processInfo.systemUptime
                drainStartUptime = now
                drainUntilUptime = now + seconds
            } else {
                drainStartUptime = 0
                drainUntilUptime = 0
            }
        }
    }

    func postStopDrainWindow() -> (start: TimeInterval, end: TimeInterval) {
        lock.withLock { (drainStartUptime, drainUntilUptime) }
    }

    func set(_ newRequest: SFSpeechAudioBufferRecognitionRequest?) {
        lock.withLock { request = newRequest }
    }

    func setPreampEnabled(_ enabled: Bool) {
        lock.withLock { preampEnabled = enabled }
    }

    var isPreampEnabled: Bool {
        lock.withLock { preampEnabled }
    }

    func append(_ buffer: AVAudioPCMBuffer) {
        let req = lock.withLock { request }
        req?.append(buffer)
    }
}

/// Zero-scroll real-time 512-point `vDSP` FFT 17-band vocal spectrum analyzer.
/// Extracts 17 authentic human-speech frequency bands (100 Hz -> 4800 Hz) arranged center-peaked
/// (fundamental voice formants at center, upper harmonics & sibilants outward) with smooth
/// attack/release ballistics so bars dance in place to real vocal frequencies instead of scrolling.
private final class RealTimeVoiceSpectrumAnalyzer: @unchecked Sendable {
    private static let fftSize = 512
    private static let halfN = 256
    private static let log2N: vDSP_Length = 9 // 2^9 = 512
    private static let barCount = 17

    // 17 center-peaked frequency band edges (Hz) mapped to bar index 0...16:
    // Center (8) = primary voice formant (230–420 Hz); alternating outward into low-mid, mid, and high harmonics.
    private static let barFreqRanges: [(low: Double, high: Double)] = [
        (3800, 4800), // 0  far-left high sibilants
        (2900, 3800), // 1
        (2200, 2900), // 2
        (1600, 2200), // 3
        (1150, 1600), // 4
        (800, 1150),  // 5
        (520, 800),   // 6
        (110, 250),   // 7  voice fundamental (low)
        (240, 480),   // 8  CENTER primary vocal formant
        (460, 720),   // 9  second formant
        (720, 1050),  // 10
        (1050, 1450), // 11
        (1450, 1950), // 12
        (1950, 2600), // 13
        (2600, 3400), // 14
        (3400, 4200), // 15
        (4200, 5200), // 16 far-right crisp harmonics
    ]

    private let fftSetup: FFTSetup?
    private var window: [Float]
    private var windowed: [Float]
    private var realBuf: [Float]
    private var imagBuf: [Float]
    private var magnitudes: [Float]
    private var smoothed: [Float]

    init() {
        self.fftSetup = vDSP_create_fftsetup(Self.log2N, FFTRadix(kFFTRadix2))
        self.window = [Float](repeating: 0, count: Self.fftSize)
        vDSP_hann_window(&self.window, vDSP_Length(Self.fftSize), Int32(vDSP_HANN_NORM))
        self.windowed = [Float](repeating: 0, count: Self.fftSize)
        self.realBuf = [Float](repeating: 0, count: Self.halfN)
        self.imagBuf = [Float](repeating: 0, count: Self.halfN)
        self.magnitudes = [Float](repeating: 0, count: Self.halfN)
        self.smoothed = [Float](repeating: 0, count: Self.barCount)
    }

    deinit {
        if let setup = fftSetup {
            vDSP_destroy_fftsetup(setup)
        }
    }

    func analyze(samples: UnsafePointer<Float>, count: Int, sampleRate: Double, rms: Float) -> [CGFloat] {
        guard let fftSetup, count >= 64, sampleRate >= 8000 else {
            return decayToSilence()
        }

        // Clean room-noise gate so silence settles cleanly into uniform micro-dots
        if rms < 0.0042 {
            return decayToSilence()
        }

        // Copy most recent up-to-512 samples and apply Hann window
        let take = min(count, Self.fftSize)
        let startOffset = count - take
        if take < Self.fftSize {
            for i in 0..<(Self.fftSize - take) { windowed[i] = 0 }
            for i in 0..<take { windowed[Self.fftSize - take + i] = samples[startOffset + i] }
        } else {
            for i in 0..<Self.fftSize { windowed[i] = samples[startOffset + i] }
        }
        vDSP_vmul(windowed, 1, window, 1, &windowed, 1, vDSP_Length(Self.fftSize))

        // Real-to-complex FFT via split complex buffer
        realBuf.withUnsafeMutableBufferPointer { rPtr in
            imagBuf.withUnsafeMutableBufferPointer { iPtr in
                var split = DSPSplitComplex(realp: rPtr.baseAddress!, imagp: iPtr.baseAddress!)
                windowed.withUnsafeBytes { rawBytes in
                    let complexPtr = rawBytes.bindMemory(to: DSPComplex.self)
                    vDSP_ctoz(complexPtr.baseAddress!, 2, &split, 1, vDSP_Length(Self.halfN))
                }
                vDSP_fft_zrip(fftSetup, &split, 1, Self.log2N, FFTDirection(FFT_FORWARD))
                vDSP_zvmags(&split, 1, &magnitudes, 1, vDSP_Length(Self.halfN))
            }
        }

        let binHz = sampleRate / Double(Self.fftSize)
        let normFactor = Float(Self.fftSize * Self.fftSize) * 0.25
        let overallBoost = min(1.0, max(0.0, (rms - 0.0042) / 0.018))

        var out = [CGFloat](repeating: 0, count: Self.barCount)
        for bar in 0..<Self.barCount {
            let range = Self.barFreqRanges[bar]
            let loBin = max(1, Int(floor(range.low / binHz)))
            let hiBin = min(Self.halfN - 1, max(loBin, Int(ceil(range.high / binHz))))
            var bandPower: Float = 0
            for b in loBin...hiBin {
                bandPower = max(bandPower, magnitudes[b])
            }
            let normalizedMag = sqrt(max(bandPower / normFactor, 1e-12))
            // Perceptual dB scale tuned for arm's-length speech (-62 dB -> 0, -18 dB -> 1)
            let db = 20.0 * log10(Double(normalizedMag))
            // Gently compensate natural -6dB/oct high-frequency vocal rolloff so outer bands stay lively on consonants
            let distFromCenter = abs(Double(bar) - 8.0) / 8.0
            let tiltCompensation = distFromCenter * 9.0
            let rawLevel = Float(min(1.0, max(0.0, (db + 62.0 + tiltCompensation) / 42.0)))
            // Gentle visual arch keeping voice fundamental naturally proudest in the center
            let arch = Float(0.42 + 0.58 * exp(-pow((Double(bar) - 8.0) / 5.4, 2.0)))
            let target = rawLevel * arch * overallBoost

            let prev = smoothed[bar]
            let alpha: Float = target > prev ? 0.64 : 0.30
            let next = prev + (target - prev) * alpha
            smoothed[bar] = next < 0.015 ? 0 : next
            out[bar] = CGFloat(smoothed[bar])
        }
        return out
    }

    private func decayToSilence() -> [CGFloat] {
        var out = [CGFloat](repeating: 0, count: Self.barCount)
        for i in 0..<Self.barCount {
            let next = smoothed[i] * 0.58
            smoothed[i] = next < 0.015 ? 0 : next
            out[i] = CGFloat(smoothed[i])
        }
        return out
    }
}

/// Lock-protected 16 kHz mono ring/utterance PCM collector feeding on-device SenseVoice 5-language ASR.
/// Uses Apple `AVAudioConverter` polyphase anti-aliased resampling + 80 Hz rumble high-pass filter
/// 普通聆听预留 0.85 秒，外放插话另外覆盖降音验证和重试。
private final class SenseVoiceAudioCollector: @unchecked Sendable {
    private let lock = NSLock()
    private var preRoll: [Float] = []
    private var preRollHead: Int = 0
    private var utterance: [Float] = []
    private var capturing = false
    private let maxPreRollSamples = 40_000 // 2.5s @ 16 kHz
    private let maxUtteranceSamples = Int(16_000 * (LiveVoiceEndpointPolicy.maxUtteranceSeconds + 2.5)) // 含最长预录

    private let dstFormat = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: 16_000, channels: 1, interleaved: false)!
    private var cachedSrcRate: Double = 0
    private var cachedSrcFormat: AVAudioFormat?
    private var converter: AVAudioConverter?
    private var cachedInBuf: AVAudioPCMBuffer?
    private var cachedOutBuf: AVAudioPCMBuffer?
    private var hpPrevX: Float = 0
    private var hpPrevY: Float = 0

    func appendMonoSamples(_ samples: UnsafePointer<Float>, count: Int, sampleRate: Double) {
        guard count > 0, sampleRate > 1000 else { return }

        lock.lock()
        defer { lock.unlock() }

        var resampled: [Float]
        if abs(sampleRate - 16_000.0) < 1.0 {
            resampled = Array(UnsafeBufferPointer(start: samples, count: count))
        } else {
            if converter == nil || abs(cachedSrcRate - sampleRate) > 1.0 {
                if let srcFmt = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: sampleRate, channels: 1, interleaved: false),
                   let conv = AVAudioConverter(from: srcFmt, to: dstFormat) {
                    // `.high` gives identical SenseVoice CTC accuracy at ~3x lower CoreAudio tap CPU vs `.max`.
                    conv.sampleRateConverterQuality = AVAudioQuality.high.rawValue
                    cachedSrcRate = sampleRate
                    cachedSrcFormat = srcFmt
                    converter = conv
                    cachedInBuf = nil
                    cachedOutBuf = nil
                }
            }
            if let srcFmt = cachedSrcFormat,
               let conv = converter {
                let reqInCap = AVAudioFrameCount(count)
                if cachedInBuf == nil || cachedInBuf!.frameCapacity < reqInCap {
                    cachedInBuf = AVAudioPCMBuffer(pcmFormat: srcFmt, frameCapacity: max(reqInCap, 2048))
                }
                let ratio = 16_000.0 / sampleRate
                let reqOutCap = AVAudioFrameCount(max(64, Int(ceil(Double(count) * ratio)) + 32))
                if cachedOutBuf == nil || cachedOutBuf!.frameCapacity < reqOutCap {
                    cachedOutBuf = AVAudioPCMBuffer(pcmFormat: dstFormat, frameCapacity: max(reqOutCap, 1024))
                }
                if let inBuf = cachedInBuf,
                   let inPtr = inBuf.floatChannelData?[0],
                   let outBuf = cachedOutBuf {
                    inBuf.frameLength = reqInCap
                    inPtr.update(from: samples, count: count)
                    outBuf.frameLength = 0
                    var consumed = false
                    var err: NSError?
                    _ = conv.convert(to: outBuf, error: &err) { _, outStatus in
                        if consumed {
                            outStatus.pointee = .noDataNow
                            return nil
                        }
                        consumed = true
                        outStatus.pointee = .haveData
                        return inBuf
                    }
                    let produced = Int(outBuf.frameLength)
                    if produced > 0, let outPtr = outBuf.floatChannelData?[0] {
                        resampled = Array(UnsafeBufferPointer(start: outPtr, count: produced))
                    } else {
                        return
                    }
                } else {
                    return
                }
            } else {
                // Safe linear-interpolation fallback if converter unavailable
                let ratio = sampleRate / 16_000.0
                let outCount = max(1, Int(Double(count) / ratio))
                resampled = [Float](repeating: 0, count: outCount)
                let maxSrc = count - 1
                for i in 0..<outCount {
                    let pos = Double(i) * ratio
                    let lo = min(Int(pos), maxSrc)
                    let hi = min(lo + 1, maxSrc)
                    let frac = Float(pos - Double(lo))
                    resampled[i] = samples[lo] * (1.0 - frac) + samples[hi] * frac
                }
            }
        }

        // 1st-order 80 Hz high-pass filter @ 16 kHz removes table/hand/AC rumble without touching voice formants
        let alpha: Float = 0.969
        var px = hpPrevX
        var py = hpPrevY
        for i in 0..<resampled.count {
            let x = resampled[i]
            let y = alpha * (py + x - px)
            px = x
            py = y
            resampled[i] = y
        }
        hpPrevX = px
        hpPrevY = py

        // Amortized O(1) ring-head pre-roll avoids 54 KB memmove on every 20 ms CoreAudio callback
        preRoll.append(contentsOf: resampled)
        let activePreRollCount = preRoll.count - preRollHead
        if activePreRollCount > maxPreRollSamples {
            preRollHead = preRoll.count - maxPreRollSamples
            if preRollHead >= maxPreRollSamples {
                preRoll.removeFirst(preRollHead)
                preRollHead = 0
            }
        }
        if capturing {
            let remaining = maxUtteranceSamples - utterance.count
            if remaining > 0 {
                if resampled.count <= remaining {
                    utterance.append(contentsOf: resampled)
                } else {
                    utterance.append(contentsOf: resampled.prefix(remaining))
                }
            }
        }
    }

    func beginUtterance(preRollSeconds: Double) {
        lock.withLock {
            utterance.removeAll(keepingCapacity: true)
            let start = max(preRollHead, preRoll.count - Int(16_000 * preRollSeconds))
            utterance.append(contentsOf: preRoll[start...])
            capturing = true
        }
    }

    func snapshotUtterance() -> [Float] {
        lock.withLock { utterance }
    }

    func snapshotPreRoll(seconds: Double = 0.65) -> [Float] {
        let want = max(1_600, Int(16_000.0 * seconds))
        return lock.withLock {
            let available = preRoll.count - preRollHead
            guard available > 0 else { return [] }
            let start = max(preRollHead, preRoll.count - want)
            return Array(preRoll[start...])
        }
    }

    func finishUtterance() -> [Float] {
        lock.withLock {
            capturing = false
            let copy = utterance
            utterance.removeAll(keepingCapacity: true)
            return copy
        }
    }

    func reset(clearPreRoll: Bool = false) {
        lock.withLock {
            capturing = false
            utterance.removeAll(keepingCapacity: false)
            if clearPreRoll {
                preRoll.removeAll(keepingCapacity: false)
                preRollHead = 0
            }
        }
    }
}

private enum SpeechAudioBridge {
    nonisolated static func requestSpeechAuthorization() async -> SFSpeechRecognizerAuthorizationStatus {
        await withCheckedContinuation { continuation in
            SFSpeechRecognizer.requestAuthorization { status in
                continuation.resume(returning: status)
            }
        }
    }

    nonisolated static func requestMicrophonePermission() async -> Bool {
        await AVAudioApplication.requestRecordPermission()
    }

    nonisolated static func installAudioTap(
        on inputNode: AVAudioInputNode,
        requestBox: AudioTapRequestBox,
        senseVoiceCollector: SenseVoiceAudioCollector?,
        enableSpectrumFFT: Bool,
        onLevel: @escaping @Sendable (CGFloat, Float, Double, [CGFloat]) -> Void
    ) -> Bool {
        inputNode.removeTap(onBus: 0)
        // Ensure the audio hardware has a valid non-zero input bus before tapping.
        let outFormat = inputNode.outputFormat(forBus: 0)
        let hwFormat = inputNode.inputFormat(forBus: 0)
        guard (outFormat.sampleRate > 0 && outFormat.channelCount > 0)
                || (hwFormat.sampleRate > 0 && hwFormat.channelCount > 0) else {
            return false
        }

        // Cache standard 1-channel Float32 mono format so Apple VPIO's 9-channel discrete buffers
        // (iPhone Pro iOS 17–27) are ALWAYS sanitized into clean mono Float32 before ASR!
        final class TapScratch: @unchecked Sendable {
            var monoFormat: AVAudioFormat?
            var loggedFirst = false
            let spectrum: RealTimeVoiceSpectrumAnalyzer?
            init(enableFFT: Bool) {
                self.spectrum = enableFFT ? RealTimeVoiceSpectrumAnalyzer() : nil
            }
        }
        let scratch = TapScratch(enableFFT: enableSpectrumFFT)

        // Passing `format: nil` lets CoreAudio deliver VPIO's exact native bus format without throwing mismatch errors.
        inputNode.installTap(onBus: 0, bufferSize: 1024, format: nil) { buffer, when in
            let srcFmt = buffer.format
            let frameCount = Int(buffer.frameLength)
            let sr = srcFmt.sampleRate
            guard frameCount > 0, sr > 0 else { return }

            // 按首帧采样时间裁掉停播尾音，避免回调延迟让识别与 VAD 使用不同的帧。
            let bufferDuration = Double(frameCount) / sr
            let callbackNow = ProcessInfo.processInfo.systemUptime
            let bufferStart: TimeInterval
            if when.isHostTimeValid {
                let ht = AVAudioTime.seconds(forHostTime: when.hostTime)
                bufferStart = (callbackNow - 1.0...callbackNow + 0.2).contains(ht) ? ht : callbackNow - bufferDuration
            } else {
                bufferStart = callbackNow - bufferDuration
            }
            let bufferEnd = bufferStart + bufferDuration
            let drain = requestBox.postStopDrainWindow()
            var prefixCount = frameCount
            var suffixStart = frameCount
            if drain.end > drain.start && bufferEnd > drain.start && bufferStart < drain.end {
                let dropStart = min(frameCount, max(0, Int(floor((drain.start - bufferStart) * sr))))
                let dropEnd = min(frameCount, max(dropStart, Int(ceil((drain.end - bufferStart) * sr))))
                prefixCount = dropStart
                suffixStart = dropEnd
            }
            let suffixCount = frameCount - suffixStart
            let keepFrames = prefixCount + suffixCount
            guard keepFrames > 0 else { return }
            let didTrim = keepFrames < frameCount

            let applyPreamp = requestBox.isPreampEnabled
            let needsMonoSanitize = didTrim || srcFmt.channelCount != 1
                || srcFmt.commonFormat != .pcmFormatFloat32
                || srcFmt.isInterleaved
                || srcFmt.channelLayout != nil
                || applyPreamp

            var rms: Float = 0
            var spectrumBands: [CGFloat] = []

            if !needsMonoSanitize, let ch0 = buffer.floatChannelData?[0] {
                senseVoiceCollector?.appendMonoSamples(ch0, count: keepFrames, sampleRate: sr)
                requestBox.append(buffer)
                var sum: Float = 0
                for i in 0..<keepFrames {
                    let s = ch0[i]
                    sum += s * s
                }
                rms = sqrt(sum / Float(keepFrames))
                if let spec = scratch.spectrum {
                    spectrumBands = spec.analyze(samples: ch0, count: keepFrames, sampleRate: sr, rms: rms)
                }
            } else {
                // Build/reuse clean standard 1-channel Float32 mono format (channelLayout == nil)
                let monoFmt: AVAudioFormat
                if let cached = scratch.monoFormat, abs(cached.sampleRate - sr) < 1.0 {
                    monoFmt = cached
                } else if let created = AVAudioFormat(standardFormatWithSampleRate: sr, channels: 1) {
                    scratch.monoFormat = created
                    monoFmt = created
                } else {
                    return
                }

                if let monoBuf = AVAudioPCMBuffer(pcmFormat: monoFmt, frameCapacity: AVAudioFrameCount(keepFrames)),
                   let dst = monoBuf.floatChannelData?[0] {
                    monoBuf.frameLength = AVAudioFrameCount(keepFrames)
                    let chCount = max(1, Int(srcFmt.channelCount))

                    func sourceIndex(_ i: Int) -> Int {
                        i < prefixCount ? i : suffixStart + (i - prefixCount)
                    }

                    if let floatPtrs = buffer.floatChannelData, !srcFmt.isInterleaved {
                        // Pick channel 0 (VPIO voice-processed mono); if channel 0 is digital zero on multi-ch, pick loudest channel.
                        var bestCh = 0
                        var bestSum: Float = 0
                        let p0 = floatPtrs[0]
                        for i in 0..<keepFrames {
                            let s = p0[sourceIndex(i)]
                            bestSum += s * s
                        }
                        if chCount > 1 && bestSum < 1e-10 {
                            let limit = min(chCount, 9)
                            for c in 1..<limit {
                                let pc = floatPtrs[c]
                                var sumC: Float = 0
                                for i in 0..<keepFrames {
                                    let s = pc[sourceIndex(i)]
                                    sumC += s * s
                                }
                                if sumC > bestSum {
                                    bestSum = sumC
                                    bestCh = c
                                }
                            }
                        }
                        let src = floatPtrs[bestCh]
                        dst.update(from: src, count: prefixCount)
                        if suffixCount > 0 {
                            dst.advanced(by: prefixCount).update(from: src.advanced(by: suffixStart), count: suffixCount)
                        }
                        rms = sqrt(bestSum / Float(keepFrames))
                    } else if let int16Ptrs = buffer.int16ChannelData, !srcFmt.isInterleaved {
                        let p0 = int16Ptrs[0]
                        var sum: Float = 0
                        for i in 0..<keepFrames {
                            let s = Float(p0[sourceIndex(i)]) / 32768.0
                            dst[i] = s
                            sum += s * s
                        }
                        rms = sqrt(sum / Float(keepFrames))
                    } else if let floatPtr = buffer.floatChannelData?[0], srcFmt.isInterleaved {
                        var sum: Float = 0
                        for i in 0..<keepFrames {
                            let s = floatPtr[sourceIndex(i) * chCount]
                            dst[i] = s
                            sum += s * s
                        }
                        rms = sqrt(sum / Float(keepFrames))
                    } else if let int16Ptr = buffer.int16ChannelData?[0], srcFmt.isInterleaved {
                        var sum: Float = 0
                        for i in 0..<keepFrames {
                            let s = Float(int16Ptr[sourceIndex(i) * chCount]) / 32768.0
                            dst[i] = s
                            sum += s * s
                        }
                        rms = sqrt(sum / Float(keepFrames))
                    } else {
                        return
                    }

                    // Feed clean raw 16 kHz mono PCM to SenseVoice (which runs optimal utterance-level soft-AGC)
                    senseVoiceCollector?.appendMonoSamples(dst, count: keepFrames, sampleRate: sr)
                    // Extract real 17-band FFT vocal spectrum only when inline dictation waveform is displayed
                    if let spec = scratch.spectrum {
                        spectrumBands = spec.analyze(samples: dst, count: keepFrames, sampleRate: sr, rms: rms)
                    }

                    // For Apple Speech recognition while AI is silent, apply gentle 2.4x soft-limited pre-amp
                    // so arm's-length conversational voice is crisp and loud without clipping!
                    if applyPreamp {
                        let gain: Float = 2.4
                        for i in 0..<keepFrames {
                            let scaled = dst[i] * gain
                            dst[i] = abs(scaled) > 0.85 ? (0.92 * tanhf(scaled / 0.92)) : scaled
                        }
                    }
                    requestBox.append(monoBuf)
                } else {
                    return
                }
            }

            if !scratch.loggedFirst {
                scratch.loggedFirst = true
                print("[DSH-LIVE] tap first buffer: sr=\(Int(sr)) frames=\(keepFrames) ch=\(srcFmt.channelCount) fmt=\(srcFmt.commonFormat.rawValue) interleaved=\(srcFmt.isInterleaved) layout=\(srcFmt.channelLayout != nil) sanitized=\(needsMonoSanitize) rms=\(String(format: "%.4f", rms))")
            }

            // True logarithmic dBFS metering (-60 dBFS .. -18 dBFS -> 0.15 .. 1.0) so soft arm's-length voice
            // visibly breathes on the Live Voice UI instead of appearing dead until loud shouting!
            let dbfs = 20.0 * log10(max(Double(rms), 1e-5))
            let dbNormalized = min(max((dbfs + 60.0) / 42.0, 0.0), 1.0)
            let normalized = CGFloat(0.15 + dbNormalized * 0.85)
            onLevel(normalized, rms, Double(keepFrames) / sr, spectrumBands)
        }
        return true
    }

    nonisolated static func resolveSupportedRecognizer(preferred: Locale) -> SFSpeechRecognizer? {
        let supported = SFSpeechRecognizer.supportedLocales()
        let preferredLang = preferred.language.languageCode?.identifier ?? ""
        var candidates: [Locale] = [preferred]
        if let exact = supported.first(where: { $0.identifier.replacingOccurrences(of: "_", with: "-").caseInsensitiveCompare(preferred.identifier.replacingOccurrences(of: "_", with: "-")) == .orderedSame }) {
            candidates.insert(exact, at: 0)
        }
        if !preferredLang.isEmpty {
            let langMatches = supported.filter { $0.language.languageCode?.identifier == preferredLang }
            candidates.append(contentsOf: langMatches)
        }
        candidates.append(Locale(identifier: "en-US"))

        var firstNonNil: SFSpeechRecognizer?
        for loc in candidates {
            if let rec = SFSpeechRecognizer(locale: loc) {
                if firstNonNil == nil { firstNonNil = rec }
                if rec.isAvailable { return rec }
            }
        }
        return firstNonNil ?? SFSpeechRecognizer()
    }

    nonisolated static func startRecognitionTask(
        recognizer: SFSpeechRecognizer,
        request: SFSpeechAudioBufferRecognitionRequest,
        onTranscript: @escaping @Sendable (String, Bool) -> Void,
        onSilentEnd: @escaping @Sendable (Int) -> Void = { _ in },
        onFailure: @escaping @Sendable (Int, String) -> Void
    ) -> SFSpeechRecognitionTask {
        recognizer.recognitionTask(with: request) { result, error in
            if let result {
                let text = result.bestTranscription.formattedString
                onTranscript(text, result.isFinal)
            }
            if let error {
                let nsErr = error as NSError
                print("[DSH-LIVE] ASR callback error code=\(nsErr.code): \(error.localizedDescription)")
                // 216 = intentional cancel; 1110 = "No speech detected" timeout; 203 = transient retry
                if nsErr.code == 216 {
                    return
                }
                if nsErr.code == 1110 || nsErr.code == 203 {
                    onSilentEnd(nsErr.code)
                    return
                }
                onFailure(nsErr.code, error.localizedDescription)
            }
        }
    }
}

struct VoiceBargeInEvent {
    let transcript: String
    let startedAt: Date
    let hadActivePlayback: Bool
    let echoReference: String
}

/// Native iOS hold-to-talk & continuous Live Conversation speech recognizer
/// with 5-bar RMS waveform history, VAD auto-endpointing, and Simulator/dictation graceful recovery.
@Observable
@MainActor
final class NativeVoiceRecorder {
    var isRecording = false
    /// True when full-duplex AEC mic + on-device ASR is silently monitoring for user speech to interrupt AI playback (barge-in).
    var isBargeInMonitoring = false
    /// True when microphone audio RMS is actively streaming for visual reactivity even if Apple Speech daemon is unavailable (e.g. Simulator).
    var isAudioMonitoringOnly = false
    var liveTranscript = ""
    /// Spoken language detected for the current live utterance (e.g. `.zh`, `.en`, `.ja`, `.ko`).
    var detectedLiveLanguage: LiveDetectedLanguage?
    /// Optional installed SenseVoice 5-language offline ASR model directory.
    /// When set in continuous Live mode, bypasses single-locale Apple Speech for zero-switch ZH/EN/JA/KO recognition!
    var senseVoiceModelDir: URL?
    var errorMessage: String?
    /// Non-blocking informational hint shown when Apple Speech cannot initialize (never raw English errors).
    var speechUnavailableHint: String?
    var audioLevel: CGFloat = 0.15
    var waveformLevels: [CGFloat] = [0.22, 0.35, 0.28, 0.42, 0.24]
    /// 17-bar rolling speech-gated levels (`0...1`, silent = `0`) driving Gemini-style inline dictation dots/bars.
    var dictationWaveformLevels: [CGFloat] = Array(repeating: 0.0, count: 17)
    /// True while finalizing transcription right after stopping inline dictation (shows icy-blue spinner).
    var isTranscribingDictation = false
    private var dictationReceivedFinalCallback = false
    private var dictationSpokeDetected = false

    /// Optional auto-commit callback for hands-free continuous Live Conversation (fires after silence following speech).
    var onAutoCommitUtterance: ((String) -> Void)?
    /// Multilingual auto-commit callback carrying both the recognized text AND detected language (ZH/EN/JA/KO).
    var onAutoCommitMultilingualUtterance: ((String, LiveDetectedLanguage) -> Void)?
    /// Fired immediately (~70ms) when mic detects likely user onset during playback so speaker can softly duck to 12%.
    /// If the spike collapses (speaker echo / cough), fires `false` after ~320ms to restore full volume smoothly.
    var onBargeInSoftDuck: ((Bool) -> Void)?
    /// Fired immediately (~180ms or first non-echo ASR token) when genuine user speech interrupts playback.
    var onVoiceBargeIn: ((VoiceBargeInEvent) -> Void)?
    var onListeningSpeechStart: ((Date) -> Void)?
    var onDiscardedUtterance: (() -> Void)?
    var autoCommitSilenceSeconds = VoiceTurnPace.standard.silenceSeconds
    /// Configurable barge-in sensitivity (`.standard` / `.sensitive` / `.tapOnly`).
    var bargeInSensitivity: VoiceBargeInSensitivity = .standard

    enum LiveChimeKind {
        case thinking
        case cardReady
        case exit

        func maskDuration(_ duration: Double, hardwareAEC: Bool) -> Double {
            self == .thinking && hardwareAEC ? 0 : duration + 0.09
        }
    }

    private var audioEngine: AVAudioEngine?
    private var playerNode: AVAudioPlayerNode?
    private var chimeNode: AVAudioPlayerNode?
    private var standaloneChimePlayer: AVAudioPlayer?
    private let vpioPlaybackFormat = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: 24_000, channels: 1, interleaved: false)!
    private var isHardwareAECActive = false
    private var vpioPlaybackGen: UInt64 = 0
    private var vpioEnvelopeTask: Task<Void, Never>?
    private var vpioSegments: [VPIOSegment] = []
    private var vpioScheduledEndSample: Int64 = 0
    private var vpioSegmentSeq: UInt64 = 0
    private var vpioTickerToken: UInt64 = 0
    private var vpioDuckRampTask: Task<Void, Never>?
    private var isAssistantPlayingThroughVPIO = false {
        didSet { updateBargeInPlaybackSnapshot() }
    }
    /// Set by `NativeSpeechSpeaker` when non-VPIO playback (`AVAudioPlayer` or `AVSpeechSynthesizer`) is active during Live Voice.
    var isExternalSpeakerPlaying = false {
        didSet {
            if oldValue && !isExternalSpeakerPlaying { lastPlaybackEndedAt = Date() }
            updateBargeInPlaybackSnapshot()
        }
    }
    var isExternalSpeakerDuckable = false
    private var currentSpeakerOutputLevel: CGFloat = 0.0
    private var liveChimeEndsAt: Date = .distantPast
    private var vpioConvergingUntil: Date = .distantPast
    private var lastPlaybackEndedAt: Date = .distantPast {
        didSet { updateBargeInPlaybackSnapshot() }
    }
    private var appleParallelTranscript: String = ""
    private var appleReportedNoSpeech = false
    private var appleParallelLastChangedAt: Date = .distantPast
    private var appleParallelGen: UInt64 = 0
    private let requestBox = AudioTapRequestBox()
    private let senseVoiceCollector = SenseVoiceAudioCollector()
    private var svNoiseFloor: Float = 0.0025
    private var svSpeechPeakRMS: Float = 0.0
    private var svSpeechActive = false
    private var svSpeechStartedAt: Date = .distantPast
    private var svLastVoiceAt: Date = .distantPast
    private var svLastStrongVoiceAt: Date = .distantPast
    private var svLastTextChangeAt: Date = .distantPast
    private var svVoicedSeconds = 0.0
    private var svLastPartialDecodeAt: Date = .distantPast
    private var svPartialDecodeInFlight = false
    private var svFinalDecodeTask: Task<Void, Never>?
    private var svSessionGen: UInt64 = 0
    private var recognitionRequest: SFSpeechAudioBufferRecognitionRequest?
    private var recognitionTask: SFSpeechRecognitionTask?
    private var activeRecognizer: SFSpeechRecognizer?
    private var startTask: Task<Void, Never>?
    private var silenceCommitTask: Task<Void, Never>?
    private var softDuckRestoreTask: Task<Void, Never>?
    private var activeLocale: Locale = .current
    private var activeLanguage: AppLanguagePreference = .system
    private var continuousLiveMode = false
    private var didRetryOnDeviceToggle = false
    private var currentPreferOnDevice = false
    private var tapFramesReceived = 0
    private var engineStartGen: UInt64 = 0
    private var deadTapWatchdogTask: Task<Void, Never>?
    private var speechWhileEmptyStartedAt: Date?
    private var micPermissionCached = false
    private var permissionsGrantedCached = false

    private var useSenseVoiceLiveASR: Bool {
        continuousLiveMode && senseVoiceModelDir != nil
    }
    private(set) var appleSpeechStartedAt: Date?

    @discardableResult
    func noteAppleSpeech(_ text: String) -> Bool {
        guard LiveVoiceASRFusion.hasMeaningfulSpeechContent(text) else { return false }
        noteAppleSpeechStart(at: Date())
        return true
    }

    func noteAppleSpeechStart(at onset: Date) {
        guard appleSpeechStartedAt == nil else { return }
        appleSpeechStartedAt = onset
        onListeningSpeechStart?(onset)
    }

    func discardLiveUtterance() {
        bargeInVoiceOnsetAt = nil
        preDuckPeakRMS = 0
        preDuckSamples.removeAll()
        postDuckSamples.removeAll()
        if isSoftDucked {
            isSoftDucked = false
            onBargeInSoftDuck?(false)
        }
        appleSpeechStartedAt = nil
        silenceCommitTask?.cancel()
        silenceCommitTask = nil
        liveTranscript = ""
        onDiscardedUtterance?()
    }

    private var lastSpeechAudioTime: Date = .distantPast
    private var bargeInAssistantText: String = "" {
        didSet { updateBargeInPlaybackSnapshot() }
    }
    private var bargeInCalibrationSeconds: Double { isHardwareAECActive ? 0.08 : 0.16 }
    private var bargeInStartedAt: Date = .distantPast
    private var bargeInNoiseFloor: CGFloat = 0.06
    private(set) var bargeInVoiceOnsetAt: Date?
    private var bargeInLastLoudAt: Date = .distantPast
    private var pendingAppleBargeIn: (hadPlayback: Bool, reference: String, commandOnly: Bool)?
    private var isSoftDucked = false {
        didSet {
            if !isSoftDucked { pendingAppleBargeIn = nil }
            updateBargeInPlaybackSnapshot()
        }
    }
    private var duckStartedAt: Date = .distantPast
    private var preDuckPeakRMS: CGFloat = 0.0
    private var preDuckSamples: [CGFloat] = []
    private var postDuckSamples: [CGFloat] = []
    private var echoRejectCooldownUntil: Date = .distantPast
    private var didTriggerBargeIn = false
    private var bargeInGen: UInt64 = 0
    private var svBargeInVerifyInFlight = false
    private var svBargeInVerifyTask: Task<Void, Never>?
    var isBargeInVerificationInFlight: Bool { svBargeInVerifyInFlight || (!useSenseVoiceLiveASR && isSoftDucked) }
    func waitForBargeInVerification() async {
        await svBargeInVerifyTask?.value
        while !useSenseVoiceLiveASR && isSoftDucked && !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(20))
        }
    }
    private var lastLevelUIPublishAt: Date = .distantPast
    nonisolated(unsafe) private var audioObservers: [NSObjectProtocol] = []
    private(set) var liveAudioInterrupted = false
    private(set) var liveAudioResumeBlocked = false
    var onLiveAudioInterrupted: (() -> Void)?
    var onLiveAudioResumeRequested: (() -> Void)?

    func setContinuousLiveSessionActive(_ active: Bool) {
        continuousLiveMode = active
    }

    private func interruptAudioSession() {
        liveAudioInterrupted = true
        onLiveAudioInterrupted?()
        _ = stopRecording(deactivateSession: false)
    }

    init() {
        #if os(iOS)
        let center = NotificationCenter.default
        audioObservers.append(center.addObserver(forName: AVAudioSession.interruptionNotification,
                                                  object: AVAudioSession.sharedInstance(), queue: .main) { [weak self] note in
            guard let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
            let options = AVAudioSession.InterruptionOptions(rawValue: note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0)
            Task { @MainActor [weak self] in
                guard let self else { return }
                if type == .began {
                    guard self.continuousLiveMode || self.isRecording || self.isBargeInMonitoring || self.isAudioMonitoringOnly
                            || self.isAssistantPlayingThroughVPIO || self.isExternalSpeakerPlaying else { return }
                    self.interruptAudioSession()
                } else if type == .ended && self.liveAudioInterrupted {
                    self.liveAudioInterrupted = false
                    self.liveAudioResumeBlocked = !options.contains(.shouldResume)
                    if !self.liveAudioResumeBlocked {
                        self.onLiveAudioResumeRequested?()
                    } else {
                        self.errorMessage = L10n.t("音频已中断，请重新开启麦克风", lang: self.activeLanguage)
                    }
                }
            }
        })
        for name in [AVAudioSession.routeChangeNotification, Notification.Name.AVAudioEngineConfigurationChange] {
            audioObservers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self, let engine = self.audioEngine, !engine.isRunning,
                          self.isRecording || self.isBargeInMonitoring || self.isAudioMonitoringOnly else { return }
                    #if canImport(UIKit)
                    if UIApplication.shared.applicationState != .active {
                        // 路由变化没有配对的 .ended，不能据此阻止用户恢复。
                        self.onLiveAudioInterrupted?()
                        _ = self.stopRecording(deactivateSession: false)
                        self.errorMessage = L10n.t("音频已中断，请重新开启麦克风", lang: self.activeLanguage)
                        return
                    }
                    #endif
                    do {
                        try engine.start()
                        if self.isAssistantPlayingThroughVPIO && self.playerNode?.isPlaying != true {
                            self.onLiveAudioInterrupted?()
                            self.onLiveAudioResumeRequested?()
                        }
                    } catch {
                        self.onLiveAudioInterrupted?()
                        _ = self.stopRecording(deactivateSession: false)
                        let nsErr = error as NSError
                        if nsErr.code == AVAudioSession.ErrorCode.cannotInterruptOthers.rawValue
                            || nsErr.code == AVAudioSession.ErrorCode.isBusy.rawValue {
                            self.errorMessage = L10n.t("音频已中断，请重新开启麦克风", lang: self.activeLanguage)
                        } else {
                            self.errorMessage = error.localizedDescription
                        }
                    }
                }
            })
        }
        #endif
    }

    deinit {
        for observer in audioObservers { NotificationCenter.default.removeObserver(observer) }
    }

    func startRecording(
        locale: Locale = .current,
        language: AppLanguagePreference = .system,
        continuousLive: Bool = false,
        clearInterruptionBlock: Bool = false
    ) {
        if clearInterruptionBlock || !continuousLive {
            liveAudioInterrupted = false
            liveAudioResumeBlocked = false
        }
        guard !liveAudioInterrupted, !liveAudioResumeBlocked else { return }
        startTask?.cancel()
        silenceCommitTask?.cancel()
        softDuckRestoreTask?.cancel()
        svFinalDecodeTask?.cancel()
        svBargeInVerifyTask?.cancel()
        svBargeInVerifyTask = nil
        svBargeInVerifyInFlight = false
        bargeInGen &+= 1
        errorMessage = nil
        speechUnavailableHint = nil
        liveTranscript = ""
        detectedLiveLanguage = nil
        isAudioMonitoringOnly = false
        isBargeInMonitoring = false
        isTranscribingDictation = false
        dictationReceivedFinalCallback = false
        dictationSpokeDetected = false
        dictationWaveformLevels = Array(repeating: 0.0, count: 17)
        isSoftDucked = false
        didTriggerBargeIn = false
        bargeInVoiceOnsetAt = nil
        preDuckPeakRMS = 0.0
        preDuckSamples.removeAll()
        postDuckSamples.removeAll()
        echoRejectCooldownUntil = .distantPast
        activeLocale = locale
        activeLanguage = language
        continuousLiveMode = continuousLive
        didRetryOnDeviceToggle = false
        appleSpeechStartedAt = nil
        lastSpeechAudioTime = .distantPast
        // 恢复聆听时丢弃上一轮外放尾音，真正插话仍保留起始音频。
        resetSenseVoiceVADState(clearPreRoll: continuousLive)

        // Fast-path A: SenseVoice 5-language offline ASR + Parallel Apple Neural ASR on warm AVAudioEngine (0ms switch!)
        if useSenseVoiceLiveASR,
           micPermissionCached,
           audioEngine?.isRunning == true {
            cancelParallelAppleASR()
            isRecording = true
            isBargeInMonitoring = false
            isAudioMonitoringOnly = false
            setVPIOBypassed(true)
            requestBox.setPreampEnabled(true)
            armParallelAppleASRIfAvailable(locale: locale)
            print("[DSH-LIVE] SenseVoice + Parallel Apple Neural ASR active listening (VPIO bypassed)")
            return
        }

        // Fast-path B: Apple Speech on warm AVAudioEngine (0ms hot-swap)
        if continuousLive,
           !useSenseVoiceLiveASR,
           permissionsGrantedCached,
           audioEngine?.isRunning == true,
           let recognizer = activeRecognizer {
            setVPIOBypassed(true)
            requestBox.setPreampEnabled(true)
            hotSwapRecognitionRequest(recognizer: recognizer, language: language, preferOnDevice: false, bargeInOnly: false)
            return
        }

        startTask = Task { [weak self] in
            guard let self else { return }
            if !self.micPermissionCached {
                let micGranted = await SpeechAudioBridge.requestMicrophonePermission()
                guard !Task.isCancelled else { return }
                guard micGranted else {
                    self.errorMessage = L10n.t("请在「设置 → 手机能力」开启麦克风权限", lang: language)
                    return
                }
                self.micPermissionCached = true
            }

            if self.useSenseVoiceLiveASR {
                if let svDir = self.senseVoiceModelDir {
                    OnDeviceSenseVoiceRecognizer.shared.warmUpIfNeeded(modelDir: svDir)
                }
                // Opportunistically check/request Speech permission so Apple full neural ASR can run in parallel
                // for superior Chinese & mixed-EN accuracy (never blocks SenseVoice if denied!)
                if !self.permissionsGrantedCached {
                    let cur = SFSpeechRecognizer.authorizationStatus()
                    if cur == .authorized {
                        self.permissionsGrantedCached = true
                        self.activeRecognizer = self.activeRecognizer ?? SpeechAudioBridge.resolveSupportedRecognizer(preferred: locale)
                    } else if cur == .notDetermined {
                        let status = await SpeechAudioBridge.requestSpeechAuthorization()
                        if status == .authorized {
                            self.permissionsGrantedCached = true
                            self.activeRecognizer = self.activeRecognizer ?? SpeechAudioBridge.resolveSupportedRecognizer(preferred: locale)
                        }
                    }
                }
                guard !Task.isCancelled, !self.liveAudioInterrupted, !self.liveAudioResumeBlocked else { return }
                self.beginAudioSession(recognizer: nil, language: language, preferOnDevice: false, bargeInOnly: false)
                self.armParallelAppleASRIfAvailable(locale: locale)
                return
            }

            if !self.permissionsGrantedCached {
                let authStatus = await SpeechAudioBridge.requestSpeechAuthorization()
                guard !Task.isCancelled else { return }
                guard authStatus == .authorized else {
                    self.errorMessage = L10n.t("请在「设置 → 手机能力」开启语音识别权限", lang: language)
                    return
                }
                self.permissionsGrantedCached = true
            }

            let recognizer = self.activeRecognizer ?? SpeechAudioBridge.resolveSupportedRecognizer(preferred: locale)
            guard let recognizer else {
                self.handleRecognizerUnavailable(language: language)
                return
            }

            self.activeRecognizer = recognizer
            // Use Apple's full neural recognizer (`preferOnDevice = false`) for much higher far-field & mixed-language sensitivity.
            guard !Task.isCancelled, !self.liveAudioInterrupted, !self.liveAudioResumeBlocked else { return }
            self.beginAudioSession(recognizer: recognizer, language: language, preferOnDevice: false, bargeInOnly: false)
        }
    }

    /// Transitions directly into full-duplex AEC barge-in monitoring while AI is thinking/speaking.
    /// Hot-swaps on the already-running `AVAudioEngine` (0ms hardware gap!), engages hardware VPIO AEC
    /// (`isVoiceProcessingBypassed = false`), and runs physical before-vs-after soft-duck ratio verification.
    func startBargeInMonitoring(
        locale: Locale = .current,
        language: AppLanguagePreference = .system,
        assistantText: String = ""
    ) {
        guard !liveAudioInterrupted, !liveAudioResumeBlocked else { return }
        bargeInAssistantText = assistantText
        liveTranscript = ""
        if bargeInSensitivity == .tapOnly {
            isBargeInMonitoring = false
            setVPIOBypassed(false)
            requestBox.setPreampEnabled(false)
            return
        }
        // Always reset turn-scoped barge-in state so stale preDuckPeakRMS / cooldown / noiseFloor NEVER leak across turns!
        bargeInGen &+= 1
        svBargeInVerifyTask?.cancel()
        svBargeInVerifyTask = nil
        svBargeInVerifyInFlight = false
        softDuckRestoreTask?.cancel()
        softDuckRestoreTask = nil
        isSoftDucked = false
        preDuckPeakRMS = 0.0
        preDuckSamples.removeAll()
        postDuckSamples.removeAll()
        didTriggerBargeIn = false
        bargeInStartedAt = Date()
        bargeInNoiseFloor = min(max(CGFloat(svNoiseFloor * 55.0), 0.04), 0.13)
        bargeInVoiceOnsetAt = nil
        bargeInLastLoudAt = .distantPast
        echoRejectCooldownUntil = .distantPast
        vpioConvergingUntil = .distantPast
        cancelParallelAppleASR()

        if isBargeInMonitoring && audioEngine?.isRunning == true {
            setVPIOBypassed(false)
            requestBox.setPreampEnabled(false)
            return
        }
        startTask?.cancel()
        silenceCommitTask?.cancel()
        svFinalDecodeTask?.cancel()
        errorMessage = nil
        isRecording = false
        isAudioMonitoringOnly = false
        isBargeInMonitoring = true
        activeLocale = locale
        activeLanguage = language
        continuousLiveMode = true
        didRetryOnDeviceToggle = false
        appleSpeechStartedAt = nil
        lastSpeechAudioTime = .distantPast
        resetSenseVoiceVADState(clearPreRoll: false)

        // Engage full hardware VPIO AEC during AI playback (prevents self-interruption at 100% loudspeaker volume!)
        setVPIOBypassed(false)
        requestBox.setPreampEnabled(false)

        // Fast-path A: SenseVoice warm engine already running — acoustic VPIO + soft-duck barge-in is ready in 0ms!
        if useSenseVoiceLiveASR, micPermissionCached, audioEngine?.isRunning == true {
            requestBox.set(nil)
            recognitionRequest?.endAudio()
            recognitionTask?.cancel()
            recognitionRequest = nil
            recognitionTask = nil
            return
        }

        // Fast-path B: Apple Speech warm engine already running
        if !useSenseVoiceLiveASR,
           permissionsGrantedCached,
           audioEngine?.isRunning == true,
           let recognizer = activeRecognizer {
            hotSwapRecognitionRequest(recognizer: recognizer, language: language, preferOnDevice: recognizer.supportsOnDeviceRecognition, bargeInOnly: true)
            return
        }

        startTask = Task { [weak self] in
            guard let self else { return }
            if !self.micPermissionCached {
                let micGranted = await SpeechAudioBridge.requestMicrophonePermission()
                guard !Task.isCancelled, micGranted else {
                    self.isBargeInMonitoring = false
                    return
                }
                self.micPermissionCached = true
            }
            if self.useSenseVoiceLiveASR {
                guard !Task.isCancelled, !self.liveAudioInterrupted, !self.liveAudioResumeBlocked else { return }
                self.beginAudioSession(recognizer: nil, language: language, preferOnDevice: false, bargeInOnly: true)
                return
            }
            if !self.permissionsGrantedCached {
                let authStatus = await SpeechAudioBridge.requestSpeechAuthorization()
                guard !Task.isCancelled, authStatus == .authorized else {
                    self.isBargeInMonitoring = false
                    return
                }
                self.permissionsGrantedCached = true
            }
            let recognizer = self.activeRecognizer ?? SpeechAudioBridge.resolveSupportedRecognizer(preferred: locale)
            guard let recognizer else {
                self.isBargeInMonitoring = false
                return
            }
            self.activeRecognizer = recognizer
            let preferOnDevice = recognizer.supportsOnDeviceRecognition
            guard !Task.isCancelled, !self.liveAudioInterrupted, !self.liveAudioResumeBlocked else { return }
            self.beginAudioSession(recognizer: recognizer, language: language, preferOnDevice: preferOnDevice, bargeInOnly: true)
        }
    }

    /// Feeds the latest plain text being spoken by the assistant so residual loudspeaker echo never self-triggers barge-in.
    func updateAssistantEchoReference(_ text: String) {
        bargeInAssistantText = text
    }

    /// Seamlessly promotes a running barge-in monitoring session into active listening WITHOUT stopping `AVAudioEngine`
    /// or clipping the user's interrupting words!
    func promoteBargeInToActiveListening(
        clearTranscript: Bool = false, interruptedPlayback: Bool = false, voiceOnsetAt: Date? = nil
    ) {
        bargeInGen &+= 1
        svBargeInVerifyTask?.cancel()
        svBargeInVerifyTask = nil
        svBargeInVerifyInFlight = false
        softDuckRestoreTask?.cancel()
        softDuckRestoreTask = nil
        isSoftDucked = false
        preDuckPeakRMS = 0.0
        preDuckSamples.removeAll()
        postDuckSamples.removeAll()
        isExternalSpeakerPlaying = false
        isExternalSpeakerDuckable = false
        guard audioEngine?.isRunning == true else {
            discardLiveUtterance()
            startRecording(locale: activeLocale, language: activeLanguage, continuousLive: true)
            return
        }
        isBargeInMonitoring = false
        didTriggerBargeIn = false
        bargeInVoiceOnsetAt = nil
        isRecording = true
        continuousLiveMode = true
        lastSpeechAudioTime = Date()
        setVPIOBypassed(true)
        requestBox.setPreampEnabled(true)

        if useSenseVoiceLiveASR {
            if clearTranscript { liveTranscript = "" }
            svSessionGen &+= 1
            svSpeechActive = true
            svSpeechPeakRMS = max(svNoiseFloor * 3.0, 0.012)
            svSpeechStartedAt = Date()
            svLastVoiceAt = Date()
            svLastStrongVoiceAt = svLastVoiceAt
            svLastTextChangeAt = Date()
            svLastPartialDecodeAt = .distantPast
            svPartialDecodeInFlight = false
            let preRoll: TimeInterval
            if interruptedPlayback {
                preRoll = voiceOnsetAt.map { min(1.1, max(0.30, Date().timeIntervalSince($0) + 0.15)) } ?? 0.65
            } else {
                preRoll = min(2.0, Date().timeIntervalSince(bargeInStartedAt))
            }
            senseVoiceCollector.beginUtterance(preRollSeconds: preRoll)
        }
        // 保留停播前的起声预录，只在 tap 层阻断随后到达的扬声器尾音。
        requestBox.setPostStopDrain(seconds: interruptedPlayback ? 0.08 : 0)
        if useSenseVoiceLiveASR {
            armParallelAppleASRIfAvailable(locale: activeLocale)
            return
        }

        if clearTranscript || recognitionRequest == nil {
            if clearTranscript { liveTranscript = "" }
            if let recognizer = activeRecognizer {
                hotSwapRecognitionRequest(recognizer: recognizer, language: activeLanguage, preferOnDevice: false, bargeInOnly: false)
                return
            }
            discardLiveUtterance()
            startRecording(locale: activeLocale, language: activeLanguage, continuousLive: true)
            return
        }
        let trimmed = liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines)
        if noteAppleSpeech(trimmed) {
            scheduleSilenceAutoCommit(currentTranscript: trimmed)
        }
    }

    @discardableResult
    func stopRecording(deactivateSession: Bool = true) -> String {
        appleSpeechStartedAt = nil
        startTask?.cancel()
        startTask = nil
        deadTapWatchdogTask?.cancel()
        deadTapWatchdogTask = nil
        silenceCommitTask?.cancel()
        silenceCommitTask = nil
        softDuckRestoreTask?.cancel()
        softDuckRestoreTask = nil
        svFinalDecodeTask?.cancel()
        svFinalDecodeTask = nil
        svBargeInVerifyTask?.cancel()
        svBargeInVerifyTask = nil
        svBargeInVerifyInFlight = false
        bargeInGen &+= 1
        cancelParallelAppleASR()
        resetSenseVoiceVADState(clearPreRoll: true)
        stopLiveVPIOPlayback()
        isExternalSpeakerPlaying = false
        isExternalSpeakerDuckable = false
        requestBox.set(nil)
        if let engine = audioEngine {
            engine.stop()
            engine.inputNode.removeTap(onBus: 0)
        }
        recognitionRequest?.endAudio()
        recognitionTask?.cancel()
        audioEngine = nil
        playerNode = nil
        chimeNode = nil
        isHardwareAECActive = false
        tapFramesReceived = 0
        speechWhileEmptyStartedAt = nil
        currentSpeakerOutputLevel = 0.0
        preDuckPeakRMS = 0.0
        preDuckSamples.removeAll()
        postDuckSamples.removeAll()
        recognitionRequest = nil
        recognitionTask = nil
        isRecording = false
        isTranscribingDictation = false
        dictationReceivedFinalCallback = false
        dictationSpokeDetected = false
        dictationWaveformLevels = Array(repeating: 0.0, count: 17)
        isBargeInMonitoring = false
        isAudioMonitoringOnly = false
        isSoftDucked = false
        didTriggerBargeIn = false
        bargeInVoiceOnsetAt = nil
        audioLevel = 0.15
        if deactivateSession {
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
        return liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Stops inline tap-to-dictate microphone capture immediately, then awaits final punctuated transcription
    /// from Apple Neural Speech (with SenseVoice 5-language offline fallback/assist when installed) so the UI
    /// can show Gemini's icy-blue circular spinner and return clean punctuated text.
    func finishDictationAndTranscribe() async -> String {
        let finishStartedAt = Date()
        startTask?.cancel()
        startTask = nil
        deadTapWatchdogTask?.cancel()
        deadTapWatchdogTask = nil
        silenceCommitTask?.cancel()
        silenceCommitTask = nil
        softDuckRestoreTask?.cancel()
        softDuckRestoreTask = nil
        svFinalDecodeTask?.cancel()
        svFinalDecodeTask = nil

        // 1. Immediately stop microphone hardware capture while preserving in-flight ASR request for final punctuation
        requestBox.set(nil)
        if let engine = audioEngine {
            engine.stop()
            engine.inputNode.removeTap(onBus: 0)
        }
        audioEngine = nil
        playerNode = nil
        chimeNode = nil
        isHardwareAECActive = false
        isRecording = false
        isBargeInMonitoring = false
        isAudioMonitoringOnly = false
        audioLevel = 0.15
        dictationWaveformLevels = Array(repeating: 0.0, count: 17)
        isTranscribingDictation = true

        let capturedPCM: [Float] = senseVoiceModelDir != nil ? senseVoiceCollector.finishUtterance() : []
        let hadAudio = dictationSpokeDetected
        let svDir = senseVoiceModelDir

        // 2. Signal end-of-audio to Apple Speech so it emits final punctuated transcript
        recognitionRequest?.endAudio()

        // Launch SenseVoice offline decode in parallel when installed & audio was actually spoken
        var svTask: Task<String?, Never>?
        if let svDir, hadAudio, capturedPCM.count >= 4_000 {
            svTask = Task {
                let res = await OnDeviceSenseVoiceRecognizer.shared.transcribe(samples16k: capturedPCM, modelDir: svDir)
                return res?.text.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }

        // 3. Give Apple Speech up to 520ms after endAudio() to deliver its final punctuated result
        if recognitionTask != nil {
            let deadline = Date().addingTimeInterval(hadAudio ? 0.52 : 0.28)
            while !dictationReceivedFinalCallback && Date() < deadline {
                try? await Task.sleep(for: .milliseconds(35))
            }
        }

        let svText = await svTask?.value
        let appleText = liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines)

        // Ensure a crisp, non-flickering ~280ms spinner beat matching Gemini's smooth transition
        let elapsed = Date().timeIntervalSince(finishStartedAt)
        if elapsed < 0.28 {
            try? await Task.sleep(for: .milliseconds(Int((0.28 - elapsed) * 1000)))
        }

        // 4. Clean up recognition task & audio session
        recognitionTask?.cancel()
        recognitionRequest = nil
        recognitionTask = nil
        isTranscribingDictation = false
        dictationReceivedFinalCallback = false
        dictationSpokeDetected = false
        resetSenseVoiceVADState(clearPreRoll: true)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)

        // 5. Pick cleanest punctuated result (Apple Neural primary; SenseVoice multilingual fallback/rescue)
        let finalResult: String
        if !appleText.isEmpty {
            if let sv = svText, !sv.isEmpty {
                let svLang = LiveSpeechLanguageDetector.detect(text: sv)
                let appleLang = LiveSpeechLanguageDetector.detect(text: appleText)
                // Prefer SenseVoice if user spoke JA/KO while Apple recognizer was locked to ZH/EN
                if (svLang == .ja || svLang == .ko) && appleLang != svLang {
                    finalResult = sv
                } else {
                    finalResult = appleText
                }
            } else {
                finalResult = appleText
            }
        } else if let sv = svText, !sv.isEmpty {
            finalResult = sv
        } else {
            finalResult = ""
        }
        liveTranscript = finalResult
        return finalResult
    }

    /// Ends the current recognition turn and returns the transcript WITHOUT tearing down the warm `AVAudioEngine`.
    /// Used in Live Voice right before immediately hot-swapping into barge-in monitoring!
    @discardableResult
    func finishTurnKeepingWarmEngine() -> String {
        silenceCommitTask?.cancel()
        silenceCommitTask = nil
        svFinalDecodeTask?.cancel()
        svFinalDecodeTask = nil
        let captured = liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines)
        cancelParallelAppleASR()
        resetSenseVoiceVADState(clearPreRoll: false)
        isRecording = false
        liveTranscript = ""
        return captured
    }

    /// Manually commits the current in-progress SenseVoice speech buffer (e.g. when user taps Mic while talking).
    func commitActiveSenseVoiceTurnNow() -> Bool {
        guard useSenseVoiceLiveASR, isRecording, svSpeechActive else { return false }
        triggerFinalSenseVoiceCommit()
        return true
    }

    func cancelRecording() {
        _ = stopRecording(deactivateSession: true)
        liveTranscript = ""
    }

    /// Dynamically toggles Apple's hardware VoiceProcessingIO bypass on the live `AVAudioEngine` in 0ms:
    /// - `bypassed == true` (user listening/speaking, AI silent): full far-field studio sensitivity with ZERO voice-call attenuation!
    /// - `bypassed == false` (AI speaking): full 30-40 dB hardware Acoustic Echo Cancellation preventing self-interruption!
    private func setVPIOBypassed(_ bypassed: Bool) {
        guard isHardwareAECActive, let engine = audioEngine else { return }
        if engine.inputNode.isVoiceProcessingBypassed != bypassed {
            engine.inputNode.isVoiceProcessingBypassed = bypassed
        }
    }

    private func resetSenseVoiceVADState(clearPreRoll: Bool) {
        svSessionGen &+= 1
        svFinalDecodeTask = nil
        svSpeechActive = false
        svSpeechPeakRMS = 0.0
        svVoicedSeconds = 0
        requestBox.setPostStopDrain(seconds: 0)
        svSpeechStartedAt = .distantPast
        svLastVoiceAt = .distantPast
        svLastPartialDecodeAt = .distantPast
        svPartialDecodeInFlight = false
        senseVoiceCollector.reset(clearPreRoll: clearPreRoll)
    }

    private func processSenseVoiceListeningFrame(rawRMS: Float, frameDuration: Double) {
        guard useSenseVoiceLiveASR, isRecording, svFinalDecodeTask == nil else { return }
        let now = Date()
        guard now >= liveChimeEndsAt else { return }
        // 首帧可能包含音频路由切换的瞬态声。先用它校准环境，起始音节仍在预录中。
        if tapFramesReceived == 1 {
            svNoiseFloor = min(max(rawRMS, 0.0008), 0.020)
            return
        }

        // Calibrated for real iPhone Pro far-field mic RMS (-50 dBFS onset) with peak-relative sustain gating:
        // once the user speaks, room fan/AC hum or faint exhale below 16% of speech peak NEVER resets silence!
        let onsetThreshold = max(0.0032, svNoiseFloor * 1.95)
        let peakAdaptiveFloor = min(0.010, svSpeechPeakRMS * 0.10)
        let sustainThreshold = max(0.0028, svNoiseFloor * 1.65, peakAdaptiveFloor)

        if !svSpeechActive {
            if rawRMS >= onsetThreshold {
                svVoicedSeconds += frameDuration
                if svVoicedSeconds >= 0.05 {
                    svSpeechActive = true
                    svSpeechPeakRMS = rawRMS
                    svSpeechStartedAt = now
                    onListeningSpeechStart?(now)
                    svLastVoiceAt = now
                    svLastStrongVoiceAt = now
                    svLastTextChangeAt = now
                    svLastPartialDecodeAt = .distantPast
                    senseVoiceCollector.beginUtterance(preRollSeconds: 0.85)
                }
            } else {
                svVoicedSeconds = 0
                // Smoothly adapt ambient room noise floor when user isn't speaking
                svNoiseFloor = min(max(svNoiseFloor * 0.94 + rawRMS * 0.06, 0.0008), 0.020)
            }
            return
        }

        if rawRMS > svSpeechPeakRMS {
            svSpeechPeakRMS = rawRMS
        } else {
            svSpeechPeakRMS = max(svSpeechPeakRMS * 0.996, rawRMS)
        }

        if rawRMS >= sustainThreshold {
            svLastVoiceAt = now
            svVoicedSeconds += frameDuration
        }

        let speechDuration = now.timeIntervalSince(svSpeechStartedAt)
        let silenceDuration = now.timeIntervalSince(svLastVoiceAt)
        let activeText = (appleParallelTranscript.isEmpty ? liveTranscript : appleParallelTranscript)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let effectiveSilenceTarget = LiveVoiceEndpointPolicy.effectiveSilenceSeconds(
            baseSilenceSeconds: autoCommitSilenceSeconds, activeText: activeText, speechDuration: speechDuration
        )

        // 转写可能滞后。即使文字已稳定，也不能在一次短暂的音量回落时截断。
        if rawRMS >= max(onsetThreshold, svSpeechPeakRMS * 0.22) {
            svLastStrongVoiceAt = now
        }
        let textSettled = !activeText.isEmpty && speechDuration >= 0.95
            && now.timeIntervalSince(max(appleParallelLastChangedAt, svLastTextChangeAt)) >= 0.85
            && now.timeIntervalSince(svLastStrongVoiceAt) >= effectiveSilenceTarget

        let capped = speechDuration >= LiveVoiceEndpointPolicy.maxUtteranceSeconds
        if silenceDuration >= effectiveSilenceTarget || textSettled || capped {
            let reason: UtteranceCommitReason = capped ? .maxDuration :
                (silenceDuration >= effectiveSilenceTarget ? .silence : .textSettled)
            triggerFinalSenseVoiceCommit(reason: reason)
            return
        }

        // Live streaming partial preview every ~480ms so the user sees their Chinese / English / Japanese / Korean bubble update live!
        if !svPartialDecodeInFlight,
           speechDuration >= 0.40,
           now.timeIntervalSince(svLastPartialDecodeAt) >= 0.48,
           let modelDir = senseVoiceModelDir {
            let pcm = senseVoiceCollector.snapshotUtterance()
            guard pcm.count >= 6_400 else { return }
            svPartialDecodeInFlight = true
            svLastPartialDecodeAt = now
            let gen = svSessionGen
            Task { [weak self] in
                let result = await OnDeviceSenseVoiceRecognizer.shared.transcribe(samples16k: pcm, modelDir: modelDir)
                await MainActor.run { [weak self] in
                    guard let self, self.svSessionGen == gen else { return }
                    self.svPartialDecodeInFlight = false
                    if let result, self.isRecording, self.svSpeechActive, !result.text.isEmpty {
                        if self.liveTranscript != result.text {
                            self.svLastTextChangeAt = Date()
                        }
                        self.liveTranscript = result.text
                        self.detectedLiveLanguage = result.language
                    }
                }
            }
        }
    }

    private func armParallelAppleASRIfAvailable(locale: Locale) {
        guard useSenseVoiceLiveASR, isRecording, !isBargeInMonitoring, audioEngine?.isRunning == true else { return }
        guard permissionsGrantedCached || SFSpeechRecognizer.authorizationStatus() == .authorized else { return }
        permissionsGrantedCached = true
        let rec = activeRecognizer ?? SpeechAudioBridge.resolveSupportedRecognizer(preferred: locale)
        guard let rec, rec.isAvailable else { return }
        activeRecognizer = rec

        cancelParallelAppleASR()
        appleParallelGen &+= 1
        let gen = appleParallelGen
        let req = SFSpeechAudioBufferRecognitionRequest()
        req.shouldReportPartialResults = true
        req.taskHint = .dictation
        req.requiresOnDeviceRecognition = false // Full Apple cloud neural ASR for maximum Chinese & mixed proper-noun accuracy!

        recognitionRequest = req
        requestBox.set(req)
        recognitionTask = SpeechAudioBridge.startRecognitionTask(
            recognizer: rec,
            request: req,
            onTranscript: { [weak self] text, _ in
                Task { @MainActor [weak self] in
                    guard let self, self.appleParallelGen == gen, self.isRecording else { return }
                    let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !trimmed.isEmpty else { return }
                    if self.appleParallelTranscript != trimmed {
                        self.appleParallelTranscript = trimmed
                        self.appleParallelLastChangedAt = Date()
                    }
                    // Show crisp streaming Apple Neural subtitle live unless SenseVoice already locked a foreign script (JA/KO)
                    if self.detectedLiveLanguage == nil || self.detectedLiveLanguage == .zh {
                        self.liveTranscript = trimmed
                    }
                }
            },
            onSilentEnd: { [weak self] code in
                Task { @MainActor [weak self] in
                    guard let self, self.appleParallelGen == gen, self.isRecording else { return }
                    // 收尾时不能重启识别器，否则会清空尚待融合的转写和无语音判定。
                    if self.svSpeechActive || self.svFinalDecodeTask != nil {
                        self.appleReportedNoSpeech = code == 1110
                        return
                    }
                    self.discardLiveUtterance()
                    self.armParallelAppleASRIfAvailable(locale: self.activeLocale)
                }
            },
            onFailure: { [weak self] _, _ in
                Task { @MainActor [weak self] in
                    guard let self, self.appleParallelGen == gen else { return }
                    self.recognitionRequest = nil
                    self.recognitionTask = nil
                    self.requestBox.set(nil)
                }
            }
        )
    }

    private func cancelParallelAppleASR() {
        appleSpeechStartedAt = nil
        appleParallelGen &+= 1
        appleParallelTranscript = ""
        appleReportedNoSpeech = false
        appleParallelLastChangedAt = .distantPast
        requestBox.set(nil)
        recognitionRequest?.endAudio()
        recognitionTask?.cancel()
        recognitionRequest = nil
        recognitionTask = nil
    }

    private enum UtteranceCommitReason: String { case silence, textSettled, maxDuration, recognitionFinal }

    private func triggerFinalSenseVoiceCommit(reason: UtteranceCommitReason = .recognitionFinal) {
        guard let modelDir = senseVoiceModelDir else { return }
        let pcm = senseVoiceCollector.finishUtterance()
        svSpeechActive = false
        svSpeechPeakRMS = 0.0
        let voicedSeconds = svVoicedSeconds
        svVoicedSeconds = 0
        svPartialDecodeInFlight = false
        svSessionGen &+= 1
        let gen = svSessionGen

        // Prompt parallel Apple Neural ASR to emit its final punctuation & words while SenseVoice decodes in parallel
        recognitionRequest?.endAudio()
        requestBox.set(nil)
        let appleLocaleId = activeRecognizer?.locale.identifier ?? activeLocale.identifier
        let appleAlreadySettled = !appleParallelTranscript.isEmpty
            && Date().timeIntervalSince(appleParallelLastChangedAt) >= 0.14

        // 预录和尾部静音不计入实际人声时长。
        guard pcm.count >= 3_200, voicedSeconds >= 0.16 else {
            discardLiveUtterance()
            senseVoiceCollector.reset(clearPreRoll: true)
            armParallelAppleASRIfAvailable(locale: activeLocale)
            return
        }
        svFinalDecodeTask?.cancel()
        svFinalDecodeTask = Task { [weak self] in
            async let svResultTask = OnDeviceSenseVoiceRecognizer.shared.transcribe(samples16k: pcm, modelDir: modelDir)
            // Skip artificial sleep when Apple transcript is already settled; otherwise allow a crisp 30ms flush window.
            if !appleAlreadySettled {
                try? await Task.sleep(for: .milliseconds(30))
            }
            let result = await svResultTask
            await MainActor.run { [weak self] in
                guard let self, self.svSessionGen == gen, self.isRecording else { return }
                self.svFinalDecodeTask = nil
                let appleCaptured = self.appleParallelTranscript
                let noSpeech = self.appleReportedNoSpeech
                self.cancelParallelAppleASR()

                guard let fused = LiveVoiceASRFusion.selectBestTranscript(
                    senseVoiceText: result?.text,
                    senseVoiceLanguage: result?.language,
                    appleText: appleCaptured,
                    appleLocaleIdentifier: appleLocaleId,
                    appleReportedNoSpeech: noSpeech
                ) else {
                    // Transient noise/cough without valid speech: quietly keep listening!
                    self.discardLiveUtterance()
                    self.armParallelAppleASRIfAvailable(locale: self.activeLocale)
                    return
                }
                print("[DSH-LIVE] SenseVoice commit (\(reason.rawValue))")
                self.detectedLiveLanguage = fused.language
                self.liveTranscript = ""
                self.isRecording = false
                if let multiCb = self.onAutoCommitMultilingualUtterance {
                    multiCb(fused.text, fused.language)
                } else {
                    self.onAutoCommitUtterance?(fused.text)
                }
            }
        }
    }

    /// True when the duplex VPIO engine is already running with an active `.playAndRecord` session,
    /// so `NativeSpeechSpeaker.beginLiveStream` can skip redundant `setCategory`/`setActive(true)` calls
    /// that can trigger transient iOS `OSStatus 560557684` (`!int` / cannotInterruptOthers) errors.
    var isDuplexAudioSessionActive: Bool {
        #if os(iOS)
        return audioEngine?.isRunning == true && AVAudioSession.sharedInstance().category == .playAndRecord
        #else
        return audioEngine?.isRunning == true
        #endif
    }

    private func configureAudioSession() throws {
        let audioSession = AVAudioSession.sharedInstance()
        // CRITICAL: `.videoChat` activates Apple's FAR-FIELD wideband speakerphone microphone beamformer
        // (designed for arm's-length conversation like FaceTime / ChatGPT Voice / Gemini Live) while keeping
        // FULL hardware VoiceProcessingIO (VPIO) AEC — dramatically louder & clearer than `.voiceChat` handset mode!
        let desiredMode: AVAudioSession.Mode = continuousLiveMode ? .videoChat : .default
        let desiredOptions: AVAudioSession.CategoryOptions = continuousLiveMode
            ? [.defaultToSpeaker, .allowBluetoothHFP]
            : [.defaultToSpeaker, .allowBluetoothHFP, .allowBluetoothA2DP, .duckOthers]
        do {
            try audioSession.setCategory(.playAndRecord, mode: desiredMode, options: desiredOptions)
            try audioSession.setActive(true)
        } catch {
            let nsErr = error as NSError
            let fallbackOptions: AVAudioSession.CategoryOptions =
                nsErr.code == AVAudioSession.ErrorCode.cannotInterruptOthers.rawValue
                ? [.defaultToSpeaker, .allowBluetoothHFP, .mixWithOthers]
                : [.defaultToSpeaker]
            try audioSession.setCategory(.playAndRecord, mode: .default, options: fallbackOptions)
            try audioSession.setActive(true)
        }
        // Maximize hardware mic input sensitivity when supported by the active route
        if audioSession.isInputGainSettable {
            try? audioSession.setInputGain(1.0)
        }
        // Ensure loudspeaker output if no external headphones/Bluetooth are connected
        if continuousLiveMode {
            let outputs = audioSession.currentRoute.outputs
            let hasExternalRoute = outputs.contains {
                $0.portType == .bluetoothHFP || $0.portType == .bluetoothA2DP || $0.portType == .bluetoothLE || $0.portType == .headphones || $0.portType == .usbAudio
            }
            if !hasExternalRoute && outputs.contains(where: { $0.portType == .builtInReceiver }) {
                try? audioSession.overrideOutputAudioPort(.speaker)
            }
        }
    }

    /// Plays a subtle, Gemini-style crystalline harmonic micro-chime synthesized purely in memory (zero audio files).
    func playLiveChime(_ kind: LiveChimeKind) {
        let samples = synthesizeChimeSamples(kind)
        guard !samples.isEmpty else { return }

        let duration = Double(samples.count) / 24_000.0

        if kind != .exit,
           let engine = audioEngine, engine.isRunning,
           let chime = chimeNode,
           let buf = AVAudioPCMBuffer(pcmFormat: vpioPlaybackFormat, frameCapacity: AVAudioFrameCount(samples.count)),
           let ch0 = buf.floatChannelData?[0] {
            liveChimeEndsAt = Date().addingTimeInterval(kind.maskDuration(duration, hardwareAEC: isHardwareAECActive))
            buf.frameLength = AVAudioFrameCount(samples.count)
            samples.withUnsafeBufferPointer { src in
                if let base = src.baseAddress {
                    ch0.update(from: base, count: samples.count)
                }
            }
            if !chime.isPlaying { chime.play() }
            chime.scheduleBuffer(buf, completionHandler: nil)
            return
        }

        if kind != .exit {
            liveChimeEndsAt = Date().addingTimeInterval(kind.maskDuration(duration, hardwareAEC: false))
        }
        // Standalone playback (e.g. exit chime after VPIO engine stops)
        let wav = AudioReferenceProcessor.encodeWAV(samples: samples, sampleRate: 24_000)
        if let player = try? AVAudioPlayer(data: wav) {
            player.volume = 0.65
            player.prepareToPlay()
            player.play()
            standaloneChimePlayer = player
        }
    }

    private func synthesizeChimeSamples(_ kind: LiveChimeKind) -> [Float] {
        let sr = 24_000.0
        let notes: [(freq: Double, start: Double, dur: Double, gain: Double)]
        switch kind {
        case .thinking:
            // Warm crystalline rising two-note bell (D5 -> A5)
            notes = [
                (587.33, 0.00, 0.20, 0.14),
                (880.00, 0.08, 0.28, 0.12),
            ]
        case .cardReady:
            // Crisp gentle resolution triad (G5 -> B5)
            notes = [
                (783.99, 0.00, 0.18, 0.13),
                (987.77, 0.07, 0.26, 0.11),
            ]
        case .exit:
            // Soft descending exit chime (A5 -> E5)
            notes = [
                (880.00, 0.00, 0.16, 0.13),
                (659.25, 0.07, 0.24, 0.11),
            ]
        }
        let totalDur = (notes.map { $0.start + $0.dur }.max() ?? 0.3) + 0.02
        let count = Int(sr * totalDur)
        var out = [Float](repeating: 0, count: count)
        for note in notes {
            let startIdx = Int(note.start * sr)
            let len = Int(note.dur * sr)
            for i in 0..<len where (startIdx + i) < count {
                let t = Double(i) / sr
                let attack = min(1.0, t / 0.012)
                let decay = exp(-t / (note.dur * 0.38))
                let env = attack * decay
                // Pure fundamental + soft 2nd harmonic shimmer
                let wave = sin(2.0 * .pi * note.freq * t) + 0.22 * sin(4.0 * .pi * note.freq * t)
                out[startIdx + i] += Float(wave * env * note.gain)
            }
        }
        return out
    }

    // Apple 回调运行在非主线程，进入 MainActor 前就要固定同一时刻的播放状态和参考文本。
    private func updateBargeInPlaybackSnapshot() {
        requestBox.playbackSnapshot = BargeInPlaybackSnapshot(
            active: isAssistantPlayingThroughVPIO || isExternalSpeakerPlaying || isSoftDucked,
            endedAt: lastPlaybackEndedAt, reference: bargeInAssistantText
        )
    }

    private static func gatedBargeInText(_ raw: String, ref: String, hadPlayback: Bool) -> String? {
        guard LiveVoiceBargeInFilter.shouldTriggerBargeIn(
            userPartial: raw, assistantSpoken: ref, playbackActive: hadPlayback
        ) else { return nil }
        if LiveVoiceBargeInFilter.isPureStopCommand(raw) { return raw }
        return LiveVoiceBargeInFilter.stripLeadingEcho(userText: raw, assistantSpoken: ref)
    }

    private func fireVoiceBargeIn(capturedText: String, hadActivePlayback: Bool, echoReference: String) {
        guard isBargeInMonitoring, !didTriggerBargeIn else { return }
        let startedAt = bargeInVoiceOnsetAt ?? Date()
        didTriggerBargeIn = true
        // 短口令或无外放时的插话可能已在预录内说完。
        if LiveVoiceBargeInFilter.isInterruptCommand(capturedText) || !(isAssistantPlayingThroughVPIO || isExternalSpeakerPlaying) {
            svVoicedSeconds = 0.16
        }
        bargeInGen &+= 1
        svBargeInVerifyTask?.cancel()
        svBargeInVerifyTask = nil
        svBargeInVerifyInFlight = false
        bargeInVoiceOnsetAt = nil
        preDuckPeakRMS = 0.0
        preDuckSamples.removeAll()
        postDuckSamples.removeAll()
        softDuckRestoreTask?.cancel()
        softDuckRestoreTask = nil
        isSoftDucked = false
        if !capturedText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            liveTranscript = capturedText
        }
        onVoiceBargeIn?(VoiceBargeInEvent(
            transcript: capturedText, startedAt: startedAt,
            hadActivePlayback: hadActivePlayback, echoReference: echoReference
        ))
    }

    /// Queues a Live Voice TTS clip on the SAME `AVAudioEngine` + `VoiceProcessingIO` hardware AEC graph as the microphone.
    /// Clips are scheduled back-to-back on one `AVAudioPlayerNode` (sample-accurate, zero gap between sentences);
    /// `onStart` fires when this clip actually becomes audible, `onProgress` drives Audio-Synced Text Reveal from the
    /// real render position, and `onComplete` fires after the clip has been played back.
    func enqueueLiveAudioThroughVPIO(
        _ samples: [Float],
        onStart: @escaping @MainActor () -> Void,
        onProgress: @escaping @MainActor (CGFloat, Double) -> Void,
        onComplete: @escaping @MainActor () -> Void
    ) -> Bool {
        guard let engine = audioEngine, let player = playerNode else {
            return false
        }
        if !engine.isRunning {
            do {
                try engine.start()
                if isHardwareAECActive {
                    engine.inputNode.isVoiceProcessingBypassed = isRecording
                }
            } catch {
                return false
            }
        }
        guard !samples.isEmpty,
              let pcmBuffer = AVAudioPCMBuffer(pcmFormat: vpioPlaybackFormat, frameCapacity: AVAudioFrameCount(samples.count)),
              let ch0 = pcmBuffer.floatChannelData?[0] else {
            return false
        }
        pcmBuffer.frameLength = AVAudioFrameCount(samples.count)
        samples.withUnsafeBufferPointer { src in
            if let base = src.baseAddress {
                ch0.update(from: base, count: samples.count)
            }
        }

        // Precompute lightweight 20fps RMS envelope for Live aurora glow & speaker-coupled AEC guard
        let step = max(1, 24_000 / 20)
        var envelope: [CGFloat] = []
        envelope.reserveCapacity(samples.count / step + 1)
        var idx = 0
        while idx < samples.count {
            let end = min(samples.count, idx + step)
            var sumSq: Float = 0
            for j in idx..<end {
                let s = samples[j]
                sumSq += s * s
            }
            let rms = sqrt(sumSq / Float(max(1, end - idx)))
            envelope.append(min(max(CGFloat(rms * 5.2), 0.0), 1.0))
            idx = end
        }

        let wasPlayingVPIO = isAssistantPlayingThroughVPIO
        let wasIdle = vpioSegments.isEmpty
        let frames = Int64(samples.count)
        // Sample-accurate timeline: a clip queued behind others starts exactly where the previous one ends;
        // a clip queued into an empty queue starts "now" on the player timeline.
        let nowSample = currentPlayerSample24k(player) ?? 0
        let startSample = wasIdle ? max(vpioScheduledEndSample, nowSample) : vpioScheduledEndSample
        vpioScheduledEndSample = startSample + frames
        vpioSegmentSeq &+= 1
        let segId = vpioSegmentSeq
        let gen = vpioPlaybackGen
        vpioSegments.append(VPIOSegment(
            id: segId,
            startSample: startSample,
            frameCount: max(1, frames),
            envelope: envelope,
            onStart: onStart,
            onProgress: onProgress,
            started: false
        ))

        isAssistantPlayingThroughVPIO = true
        isExternalSpeakerPlaying = false
        isExternalSpeakerDuckable = false
        setVPIOBypassed(false)
        requestBox.setPreampEnabled(false)
        if !wasPlayingVPIO {
            currentSpeakerOutputLevel = envelope.first ?? 0.2
            // Brief 160ms convergence guard when speaker starts from silence so hardware VPIO AEC locks onto the room path
            vpioConvergingUntil = Date().addingTimeInterval(0.16)
        }
        if wasIdle {
            vpioDuckRampTask?.cancel()
            player.volume = isSoftDucked ? Self.bargeInDuckVolume : 1.0
        }
        if !player.isPlaying {
            player.play()
        }
        player.scheduleBuffer(pcmBuffer, completionCallbackType: .dataPlayedBack) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.vpioPlaybackGen == gen else { return }
                if let idx = self.vpioSegments.firstIndex(where: { $0.id == segId }) {
                    let seg = self.vpioSegments.remove(at: idx)
                    if !seg.started { seg.onStart() }
                    seg.onProgress(0.0, 1.0)
                }
                onComplete()
                if self.vpioSegments.isEmpty {
                    self.vpioTickerToken &+= 1
                    self.vpioEnvelopeTask?.cancel()
                    self.vpioEnvelopeTask = nil
                    self.isAssistantPlayingThroughVPIO = false
                    self.lastPlaybackEndedAt = Date()
                    self.currentSpeakerOutputLevel = 0.0
                } else {
                    self.tickVPIOProgress()
                }
            }
        }
        startVPIOProgressTickerIfNeeded()
        return true
    }

    private struct VPIOSegment {
        let id: UInt64
        let startSample: Int64
        let frameCount: Int64
        let envelope: [CGFloat]
        let onStart: @MainActor () -> Void
        let onProgress: @MainActor (CGFloat, Double) -> Void
        var started: Bool
    }

    /// Speaker level while a barge-in candidate is being verified (-12 dB): low enough for the echo-collapse
    /// ratio check, but far less audible than a hard dip, so false triggers no longer sound like stutters.
    static let bargeInDuckVolume: Float = 0.18

    private func currentPlayerSample24k(_ player: AVAudioPlayerNode) -> Int64? {
        guard player.isPlaying,
              let nodeTime = player.lastRenderTime,
              nodeTime.isSampleTimeValid,
              let pt = player.playerTime(forNodeTime: nodeTime) else { return nil }
        let sr = pt.sampleRate > 0 ? pt.sampleRate : 24_000
        return Int64((Double(pt.sampleTime) * 24_000.0 / sr).rounded())
    }

    private func startVPIOProgressTickerIfNeeded() {
        guard vpioEnvelopeTask == nil else { return }
        vpioTickerToken &+= 1
        let token = vpioTickerToken
        let gen = vpioPlaybackGen
        vpioEnvelopeTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self, self.vpioPlaybackGen == gen, self.vpioTickerToken == token, !self.vpioSegments.isEmpty else { break }
                self.tickVPIOProgress()
                try? await Task.sleep(for: .milliseconds(40))
            }
            if let self, self.vpioTickerToken == token {
                self.vpioEnvelopeTask = nil
            }
        }
    }

    static func renderedSample(_ sample: Int64?, segmentStart: Int64) -> Int64? {
        guard let sample, sample >= segmentStart else { return nil }
        return sample
    }

    /// Reports real render-position progress of the clip currently being heard.
    private func tickVPIOProgress() {
        guard let player = playerNode, !vpioSegments.isEmpty else { return }
        var seg = vpioSegments[0]
        guard let now = Self.renderedSample(currentPlayerSample24k(player), segmentStart: seg.startSample) else { return }
        if !seg.started {
            seg.started = true
            vpioSegments[0] = seg
            seg.onStart()
        }
        let pct = min(1.0, max(0.0, Double(now - seg.startSample) / Double(seg.frameCount)))
        let level: CGFloat
        if seg.envelope.isEmpty {
            level = 0.2
        } else {
            let idx = min(seg.envelope.count - 1, max(0, Int(pct * Double(seg.envelope.count))))
            level = seg.envelope[idx]
        }
        currentSpeakerOutputLevel = level
        seg.onProgress(level, pct)
    }

    /// Trims leading/trailing near-silence from a synthesized clip (keeping a short natural breath) and applies
    /// tiny fades so back-to-back clips join without clicks or dead air.
    nonisolated static func trimSilenceAndFade(_ input: [Float], sampleRate: Double = 24_000) -> [Float] {
        guard input.count > Int(sampleRate * 0.12) else { return input }
        let threshold: Float = 0.006
        var first = 0
        while first < input.count && abs(input[first]) < threshold { first += 1 }
        var last = input.count - 1
        while last > first && abs(input[last]) < threshold { last -= 1 }
        guard last > first else { return input }
        let leadPad = Int(sampleRate * 0.025)
        let tailPad = Int(sampleRate * 0.11)
        let s = max(0, first - leadPad)
        let e = min(input.count, last + 1 + tailPad)
        var out = Array(input[s..<e])
        let fadeIn = min(out.count / 4, Int(sampleRate * 0.006))
        let fadeOut = min(out.count / 4, Int(sampleRate * 0.012))
        if fadeIn > 0 {
            for i in 0..<fadeIn { out[i] *= Float(i) / Float(fadeIn) }
        }
        if fadeOut > 0 {
            for i in 0..<fadeOut { out[out.count - 1 - i] *= Float(i) / Float(fadeOut) }
        }
        return out
    }

    /// Parses 16-bit mono PCM WAV at `expectedRate`, scanning RIFF chunks (Fish Audio inserts an extra `fshw`
    /// chunk and streams with an open-ended `data` size).
    nonisolated static func parsePCM16MonoWAV(_ data: Data, expectedRate: UInt32) -> [Float]? {
        guard data.count > 44 else { return nil }
        return data.withUnsafeBytes { raw -> [Float]? in
            guard let base = raw.baseAddress else { return nil }
            let bytes = base.assumingMemoryBound(to: UInt8.self)
            func u16(_ o: Int) -> UInt16 { UInt16(bytes[o]) | (UInt16(bytes[o + 1]) << 8) }
            func u32(_ o: Int) -> UInt32 {
                UInt32(bytes[o]) | (UInt32(bytes[o + 1]) << 8) | (UInt32(bytes[o + 2]) << 16) | (UInt32(bytes[o + 3]) << 24)
            }
            guard bytes[0] == 0x52, bytes[1] == 0x49, bytes[2] == 0x46, bytes[3] == 0x46,
                  bytes[8] == 0x57, bytes[9] == 0x41, bytes[10] == 0x56, bytes[11] == 0x45 else { return nil }
            var offset = 12
            var channels: UInt16 = 0
            var rate: UInt32 = 0
            var bits: UInt16 = 0
            while offset + 8 <= data.count {
                let size = Int(u32(offset + 4))
                let isFmt = bytes[offset] == 0x66 && bytes[offset + 1] == 0x6D && bytes[offset + 2] == 0x74 && bytes[offset + 3] == 0x20
                let isData = bytes[offset] == 0x64 && bytes[offset + 1] == 0x61 && bytes[offset + 2] == 0x74 && bytes[offset + 3] == 0x61
                if isFmt, offset + 24 <= data.count {
                    channels = u16(offset + 10)
                    rate = u32(offset + 12)
                    bits = u16(offset + 22)
                }
                if isData {
                    guard channels == 1, rate == expectedRate, bits == 16 else { return nil }
                    let start = offset + 8
                    let available = data.count - start
                    let length = (size <= 0 || size > available) ? available : size
                    let count = length / 2
                    guard count > 0 else { return nil }
                    var floats = [Float](repeating: 0, count: count)
                    let pcm = UnsafeRawPointer(bytes.advanced(by: start))
                    for i in 0..<count {
                        let v = Int16(bitPattern: UInt16(pcm.load(fromByteOffset: i * 2, as: UInt8.self)) | (UInt16(pcm.load(fromByteOffset: i * 2 + 1, as: UInt8.self)) << 8))
                        floats[i] = Float(v) / 32768.0
                    }
                    return floats
                }
                guard size >= 0, size < data.count else { return nil }
                offset += 8 + size + (size & 1)
            }
            return nil
        }
    }

    func stopLiveVPIOPlayback() {
        vpioPlaybackGen &+= 1
        vpioTickerToken &+= 1
        vpioEnvelopeTask?.cancel()
        vpioEnvelopeTask = nil
        vpioDuckRampTask?.cancel()
        vpioDuckRampTask = nil
        vpioSegments.removeAll()
        vpioScheduledEndSample = 0
        isAssistantPlayingThroughVPIO = false
        currentSpeakerOutputLevel = 0.0
        if let player = playerNode {
            player.stop()
            player.volume = 1.0
        }
    }

    /// Short 18ms volume ramp (instead of a hard step) so verification ducks never click.
    func setLiveVPIODuck(_ ducked: Bool) {
        guard let player = playerNode else { return }
        let target: Float = ducked ? Self.bargeInDuckVolume : 1.0
        vpioDuckRampTask?.cancel()
        let startVol = player.volume
        vpioDuckRampTask = Task { [weak self] in
            for step in 1...4 {
                guard !Task.isCancelled, let self, let p = self.playerNode else { return }
                p.volume = startVol + (target - startVol) * Float(step) / 4.0
                if step < 4 { try? await Task.sleep(for: .milliseconds(6)) }
            }
        }
    }

    nonisolated static func decodePlaybackPCM24k(_ data: Data) -> (samples: [Float], duration: Double)? {
        // Fast path for 24 kHz mono 16-bit PCM WAV (OmniVoice / Kokoro / ZipVoice / Fish Audio streaming WAV)
        if let pcm = Self.parsePCM16MonoWAV(data, expectedRate: 24_000) {
            return (pcm, Double(pcm.count) / 24_000.0)
        }
        if data.count > 44,
           data[0] == 0x52, data[1] == 0x49, data[2] == 0x46, data[3] == 0x46, // RIFF
           data[8] == 0x57, data[9] == 0x41, data[10] == 0x56, data[11] == 0x45 { // WAVE
            let channels = UInt16(data[22]) | (UInt16(data[23]) << 8)
            let sampleRate = UInt32(data[24]) | (UInt32(data[25]) << 8) | (UInt32(data[26]) << 16) | (UInt32(data[27]) << 24)
            let bitsPerSample = UInt16(data[34]) | (UInt16(data[35]) << 8)
            if channels == 1 && sampleRate == 24_000 && bitsPerSample == 16 &&
               data[36] == 0x64 && data[37] == 0x61 && data[38] == 0x74 && data[39] == 0x61 { // "data"
                let pcmBytes = data.count - 44
                let sampleCount = pcmBytes / 2
                var floats = [Float](repeating: 0, count: sampleCount)
                data.withUnsafeBytes { raw in
                    let base = raw.baseAddress!.advanced(by: 44).assumingMemoryBound(to: Int16.self)
                    for i in 0..<sampleCount {
                        floats[i] = Float(Int16(littleEndian: base[i])) / 32768.0
                    }
                }
                return (floats, Double(sampleCount) / 24_000.0)
            }
        }
        // Fallback for cloud MP3 / M4A / other sample-rate WAVs
        let tmpURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("dsh-vpio-\(UUID().uuidString).audio")
        do {
            try data.write(to: tmpURL, options: .atomic)
            defer { try? FileManager.default.removeItem(at: tmpURL) }
            let decoded = try AudioReferenceProcessor.decodeToMono24kPCM(fileURL: tmpURL, maxDurationSeconds: 120.0)
            return (decoded.samples, decoded.durationSeconds)
        } catch {
            return nil
        }
    }

    private func percentile(_ values: [CGFloat], _ p: Double) -> CGFloat {
        guard !values.isEmpty else { return 0 }
        let sorted = values.sorted()
        let idx = min(sorted.count - 1, max(0, Int(Double(sorted.count - 1) * p)))
        return sorted[idx]
    }

    private enum EchoRejectReason: String { case ratio, contentEcho, noContinuation, timeout }

    private func rejectBargeInEcho(now: Date, preRef: CGFloat, postP50: CGFloat, reason: EchoRejectReason = .ratio) {
        print("[DSH-LIVE] echo rejected (\(reason)): pre=\(String(format: "%.2f", preRef)) postP50=\(String(format: "%.2f", postP50)) floor=\(String(format: "%.2f", bargeInNoiseFloor))")
        discardLiveUtterance()
        // Gentle capped nudge (max 0.20, NEVER locking out real speech!) so speaker residual stays safely below threshold.
        bargeInNoiseFloor = min(0.20, bargeInNoiseFloor + 0.03)
        // 人声字间停顿也会使能量下降。允许尽快重试，内容确认的回声仍保持原冷却。
        echoRejectCooldownUntil = now.addingTimeInterval(reason == .ratio ? 0.20 : 0.45)
    }

    /// Second-stage CONTENT gate after the physical duck-ratio check passed: decodes only the audio heard since the
    /// onset with SenseVoice and interrupts ONLY when it contains words the assistant was NOT saying.
    /// Loud / emotional TTS passages (sobbing, laughing, emphasis) can survive the volume-ratio test, but their
    /// transcript is the assistant's own words, so they are rejected here and playback continues unharmed.
    private func confirmBargeInWithContentGate(now: Date, preRef: CGFloat, postP50: CGFloat, commandOnly: Bool) {
        guard !didTriggerBargeIn, !svBargeInVerifyInFlight else { return }
        let hadPlayback = isAssistantPlayingThroughVPIO || isExternalSpeakerPlaying || isSoftDucked
            || Date().timeIntervalSince(lastPlaybackEndedAt) < 0.45
        let ref = bargeInAssistantText
        guard useSenseVoiceLiveASR, let svDir = senseVoiceModelDir else {
            if !useSenseVoiceLiveASR && isSoftDucked {
                pendingAppleBargeIn = (hadPlayback, ref, commandOnly)
            }
            guard let words = Self.gatedBargeInText(liveTranscript, ref: ref, hadPlayback: hadPlayback),
                  !commandOnly || LiveVoiceBargeInFilter.isInterruptCommand(words) else { return }
            fireVoiceBargeIn(capturedText: words, hadActivePlayback: hadPlayback, echoReference: ref)
            return
        }
        let onset = bargeInVoiceOnsetAt ?? duckStartedAt
        // Only the audio since the onset (+ a short lead): older pre-roll is mostly AI echo and would mask new words.
        let window = isSoftDucked ? min(0.9, max(0.45, now.timeIntervalSince(onset) + 0.15)) : 0.68
        let requireContinuation = isSoftDucked || isExternalSpeakerPlaying || lastPlaybackEndedAt >= bargeInStartedAt
        let pcm = senseVoiceCollector.snapshotPreRoll(seconds: window)
        guard pcm.count >= 4_000 else { return }
        svBargeInVerifyInFlight = true
        svVoicedSeconds = 0
        let gen = bargeInGen
        svBargeInVerifyTask?.cancel()
        svBargeInVerifyTask = Task { [weak self] in
            let result = await OnDeviceSenseVoiceRecognizer.shared.transcribe(samples16k: pcm, modelDir: svDir)
            guard let self, self.bargeInGen == gen, self.isBargeInMonitoring, !self.didTriggerBargeIn else { return }
            // 本次验证使用起声时截取的音频，解码期间开始播放不改变它的来源。
            guard let newWords = Self.gatedBargeInText(result?.text ?? "", ref: ref, hadPlayback: hadPlayback),
                  !commandOnly || LiveVoiceBargeInFilter.isInterruptCommand(newWords) else {
                self.svBargeInVerifyInFlight = false
                self.rejectBargeInEcho(now: Date(), preRef: preRef, postP50: postP50, reason: .contentEcho)
                return
            }
            // 先确认普通插话确有续声，再停掉播报。短口令无需等下一帧。
            if requireContinuation && !LiveVoiceBargeInFilter.isInterruptCommand(newWords) && self.svVoicedSeconds < 0.16 {
                do { try await Task.sleep(for: .milliseconds(220)) } catch { return }
                guard self.bargeInGen == gen, self.isBargeInMonitoring, !self.didTriggerBargeIn else { return }
                guard self.svVoicedSeconds >= 0.16 else {
                    self.svBargeInVerifyInFlight = false
                    self.rejectBargeInEcho(now: Date(), preRef: preRef, postP50: postP50, reason: .noContinuation)
                    return
                }
            }
            // 思考期已连续起声至少 0.25 秒，不能因解码期间开始外放而丢掉这段预录。
            if !requireContinuation { self.svVoicedSeconds = max(self.svVoicedSeconds, 0.16) }
            self.fireVoiceBargeIn(capturedText: newWords, hadActivePlayback: hadPlayback, echoReference: ref)
        }
    }

    func processBargeInAudioFrame(normalized: CGFloat, frameDuration: Double) {
        guard isBargeInMonitoring && !didTriggerBargeIn && bargeInSensitivity != .tapOnly else { return }
        let now = Date()

        // Failsafe: never leave speaker ducked long if CoreAudio hiccups (short so false triggers stay inaudible);
        // Apple 等待转写和 SenseVoice 解码共用验证窗。
        if isSoftDucked && now.timeIntervalSince(duckStartedAt) >= (isBargeInVerificationInFlight ? 1.2 : 0.48) {
            bargeInGen &+= 1
            svBargeInVerifyTask?.cancel()
            svBargeInVerifyInFlight = false
            rejectBargeInEcho(now: now, preRef: preDuckPeakRMS, postP50: percentile(postDuckSamples, 0.50), reason: .timeout)
            return
        }
        if svBargeInVerifyInFlight {
            if normalized >= max(0.18, bargeInNoiseFloor + 0.08) {
                svVoicedSeconds += frameDuration
            }
            return
        }

        // Ignore thinking/cardReady chime ring-down and initial VPIO AEC startup convergence
        if now < liveChimeEndsAt || now < vpioConvergingUntil || now < echoRejectCooldownUntil {
            return
        }

        let baselineStart = max(bargeInStartedAt, liveChimeEndsAt)
        let elapsed = now.timeIntervalSince(baselineStart)

        // 热 VPIO 已有底噪估计，首个 100 ms 音频帧即可参与续说判定。
        if elapsed < bargeInCalibrationSeconds {
            bargeInNoiseFloor = min(max(bargeInNoiseFloor * 0.72 + normalized * 0.28, 0.03), 0.18)
            return
        }

        let assistantOutputtingAudio = isAssistantPlayingThroughVPIO || isExternalSpeakerPlaying
        let inPostPlaybackTail = !assistantOutputtingAudio && now.timeIntervalSince(lastPlaybackEndedAt) < 0.30
        let canSoftDuckSpeaker = isAssistantPlayingThroughVPIO || (isExternalSpeakerPlaying && isExternalSpeakerDuckable)

        // 一个 tap 可能覆盖整整 100ms。降音后的第一帧仍夹着旧外放，等两帧稳定采样再判断。
        if isSoftDucked {
            guard pendingAppleBargeIn == nil else { return }
            let duckElapsed = now.timeIntervalSince(duckStartedAt)
            guard duckElapsed >= 0.095 + frameDuration * 0.5 else { return }
            postDuckSamples.append(normalized)
            guard duckElapsed >= 0.155, postDuckSamples.count >= 2 else { return }

            let preRef = preDuckSamples.isEmpty ? preDuckPeakRMS : percentile(preDuckSamples, 0.70)
            let postP50 = percentile(postDuckSamples, 0.50)
            func retained(_ level: CGFloat) -> Bool {
                LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(
                    preDuckRMS: Double(preRef), postDuckRMS: Double(level),
                    noiseFloor: Double(bargeInNoiseFloor), sensitivity: bargeInSensitivity
                ) && (isHardwareAECActive || (level >= 0.26 && level >= preRef * 0.65))
            }
            // 短口令可能在第二帧前结束。只有首帧仍强且识别出明确口令时才放行。
            let sustained = retained(postP50)
            if sustained || retained(postDuckSamples[0]) {
                print("[DSH-LIVE] barge-in ratio passed: pre=\(String(format: "%.2f", preRef)) postP50=\(String(format: "%.2f", postP50)) floor=\(String(format: "%.2f", bargeInNoiseFloor))")
                confirmBargeInWithContentGate(now: now, preRef: preRef, postP50: postP50, commandOnly: !sustained)
            } else {
                rejectBargeInEcho(now: now, preRef: preRef, postP50: postP50)
            }
            return
        }

        // Ignore trailing room echo right after a chunk ends (300ms reverb cooldown)
        if inPostPlaybackTail {
            bargeInVoiceOnsetAt = nil
            preDuckSamples.removeAll()
            preDuckPeakRMS = 0
            return
        }

        // STAGE 1: Sweet-spot linear scale (`rawRMS * 55.0`) calibrated for iPhone Pro VPIO `.videoChat`:
        // - Quiet room / VPIO residual echo: ~0.04..0.17 (stays cleanly below threshold!)
        // - Normal arm's-length human voice: ~0.25..0.85 (crosses threshold cleanly & survives -24 dB duck!)
        let speakerMargin: CGFloat = assistantOutputtingAudio
            ? (bargeInSensitivity == .sensitive ? currentSpeakerOutputLevel * 0.08 : currentSpeakerOutputLevel * 0.14)
            : 0.0
        let baseMargin: CGFloat = (bargeInSensitivity == .sensitive) ? 0.08 : 0.11
        let minFloor: CGFloat = (bargeInSensitivity == .sensitive) ? 0.18 : 0.24
        let duckThreshold = max(minFloor, bargeInNoiseFloor + baseMargin + speakerMargin)
        let releaseThreshold = max(0.12, bargeInNoiseFloor + 0.05)

        if normalized >= duckThreshold {
            bargeInLastLoudAt = now
            preDuckPeakRMS = max(preDuckPeakRMS, normalized)
            preDuckSamples.append(normalized)
            if preDuckSamples.count > 10 {
                preDuckSamples.removeFirst(preDuckSamples.count - 10)
            }
            if bargeInVoiceOnsetAt == nil {
                liveTranscript = ""
                bargeInVoiceOnsetAt = now
            }
            let holdSec = now.timeIntervalSince(bargeInVoiceOnsetAt ?? now) + frameDuration
            // While the assistant is talking, require a slightly longer onset so short echo bursts don't trigger ducks
            if holdSec >= (assistantOutputtingAudio ? 0.085 : 0.060), !canSoftDuckSpeaker || preDuckSamples.count >= 2 {
                if canSoftDuckSpeaker {
                    isSoftDucked = true
                    duckStartedAt = now
                    postDuckSamples.removeAll()
                    softDuckRestoreTask?.cancel()
                    onBargeInSoftDuck?(true)
                } else if assistantOutputtingAudio && useSenseVoiceLiveASR {
                    // Non-duckable external TTS fallback (AVSpeechSynthesizer): require loud deliberate onset + strict SenseVoice keyword check
                    let preRef = percentile(preDuckSamples, 0.70)
                    preDuckPeakRMS = 0.0
                    preDuckSamples.removeAll()
                    if preRef >= 0.36 {
                        confirmBargeInWithContentGate(now: now, preRef: preRef, postP50: 0, commandOnly: false)
                    }
                    if !svBargeInVerifyInFlight { bargeInVoiceOnsetAt = nil }
                } else if holdSec >= 0.25 && normalized >= duckThreshold + 0.04 && useSenseVoiceLiveASR {
                    confirmBargeInWithContentGate(now: now, preRef: preDuckPeakRMS, postP50: 0, commandOnly: false)
                    // 解码期间保留声学起点，确认或拒绝时再清理。
                    if !svBargeInVerifyInFlight { bargeInVoiceOnsetAt = nil }
                    preDuckPeakRMS = 0
                    preDuckSamples.removeAll()
                }
            }
        } else {
            // Apple 短句可能先结束发声，随后才返回首个有效转写。
            let releaseGap = !useSenseVoiceLiveASR ? 0.50 : max(0.14, frameDuration * 1.5)
            if bargeInVoiceOnsetAt != nil, now.timeIntervalSince(bargeInLastLoudAt) > releaseGap {
                bargeInVoiceOnsetAt = nil
                preDuckPeakRMS = 0.0
                preDuckSamples.removeAll()
            }
            if normalized < bargeInNoiseFloor {
                bargeInNoiseFloor = min(max(bargeInNoiseFloor * 0.88 + normalized * 0.12, 0.03), 0.18)
            } else if normalized < releaseThreshold {
                bargeInNoiseFloor = min(max(bargeInNoiseFloor * 0.94 + normalized * 0.06, 0.03), 0.18)
            }
        }
    }

    private func hotSwapRecognitionRequest(
        recognizer: SFSpeechRecognizer,
        language: AppLanguagePreference,
        preferOnDevice: Bool,
        bargeInOnly: Bool
    ) {
        requestBox.set(nil)
        recognitionRequest?.endAudio()
        recognitionTask?.cancel()
        recognitionRequest = nil
        recognitionTask = nil

        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        request.taskHint = continuousLiveMode ? .dictation : .unspecified
        request.requiresOnDeviceRecognition = preferOnDevice && recognizer.supportsOnDeviceRecognition
        currentPreferOnDevice = request.requiresOnDeviceRecognition
        speechWhileEmptyStartedAt = nil

        recognitionRequest = request
        requestBox.set(request)
        isRecording = !bargeInOnly
        isBargeInMonitoring = bargeInOnly
        isAudioMonitoringOnly = false
        if bargeInOnly {
            bargeInVoiceOnsetAt = nil
            bargeInStartedAt = Date()
        }

        print("[DSH-LIVE] hotSwap ASR: locale=\(recognizer.locale.identifier) onDevice=\(currentPreferOnDevice) bargeIn=\(bargeInOnly)")
        attachRecognitionTask(recognizer: recognizer, request: request, language: language, preferOnDevice: currentPreferOnDevice)
    }

    private func beginAudioSession(
        recognizer: SFSpeechRecognizer?,
        language: AppLanguagePreference,
        preferOnDevice: Bool,
        bargeInOnly: Bool,
        allowVPIO: Bool = true
    ) {
        guard !Task.isCancelled, !self.liveAudioInterrupted, !self.liveAudioResumeBlocked else { return }
        deadTapWatchdogTask?.cancel()
        deadTapWatchdogTask = nil
        requestBox.set(nil)
        if let existing = audioEngine {
            existing.stop()
            existing.inputNode.removeTap(onBus: 0)
        }
        recognitionRequest?.endAudio()
        recognitionTask?.cancel()
        tapFramesReceived = 0
        speechWhileEmptyStartedAt = nil

        do {
            try configureAudioSession()

            let engine = AVAudioEngine()
            var attachedPlayer: AVAudioPlayerNode?
            var attachedChime: AVAudioPlayerNode?
            var vpioEnabled = false

            if continuousLiveMode {
                // CRITICAL Apple CoreAudio order: enable VoiceProcessingIO (VPIO) on `inputNode` FIRST,
                // BEFORE attaching/connecting player nodes or querying `mainMixerNode` / `outputNode`!
                if allowVPIO {
                    do {
                        try engine.inputNode.setVoiceProcessingEnabled(true)
                        // Start bypassed when user is listening (full far-field sensitivity!);
                        // engage full AEC (`false`) immediately when monitoring during AI playback!
                        engine.inputNode.isVoiceProcessingBypassed = !bargeInOnly
                        engine.inputNode.isVoiceProcessingAGCEnabled = false
                        if #available(iOS 17.0, *) {
                            engine.inputNode.voiceProcessingOtherAudioDuckingConfiguration = .init(
                                enableAdvancedDucking: false,
                                duckingLevel: .min
                            )
                        }
                        vpioEnabled = true
                    } catch {
                        print("[DSH-LIVE] setVoiceProcessingEnabled failed: \(error.localizedDescription)")
                        vpioEnabled = false
                    }
                }
                let player = AVAudioPlayerNode()
                let chime = AVAudioPlayerNode()
                engine.attach(player)
                engine.attach(chime)
                engine.connect(player, to: engine.mainMixerNode, format: vpioPlaybackFormat)
                engine.connect(chime, to: engine.mainMixerNode, format: vpioPlaybackFormat)
                _ = engine.outputNode
                attachedPlayer = player
                attachedChime = chime
            }

            let request: SFSpeechAudioBufferRecognitionRequest?
            if let recognizer, !useSenseVoiceLiveASR {
                let req = SFSpeechAudioBufferRecognitionRequest()
                req.shouldReportPartialResults = true
                req.taskHint = continuousLiveMode ? .dictation : .unspecified
                req.requiresOnDeviceRecognition = preferOnDevice && recognizer.supportsOnDeviceRecognition
                currentPreferOnDevice = req.requiresOnDeviceRecognition
                request = req
                requestBox.set(req)
            } else {
                request = nil
                currentPreferOnDevice = false
                requestBox.set(nil)
            }
            requestBox.setPreampEnabled(!bargeInOnly)

            engineStartGen &+= 1
            let startGen = engineStartGen
            let collector: SenseVoiceAudioCollector? = (useSenseVoiceLiveASR || senseVoiceModelDir != nil) ? senseVoiceCollector : nil
            if !continuousLiveMode, collector != nil {
                senseVoiceCollector.beginUtterance(preRollSeconds: 0)
            }

            let tapInstalled = SpeechAudioBridge.installAudioTap(
                on: engine.inputNode,
                requestBox: requestBox,
                senseVoiceCollector: collector,
                enableSpectrumFFT: !continuousLiveMode
            ) { [weak self] normalized, rawRMS, frameDur, spectrumBands in
                Task { @MainActor [weak self] in
                    guard let self, self.engineStartGen == startGen,
                          self.isRecording || self.isBargeInMonitoring || self.isAudioMonitoringOnly else { return }
                    self.tapFramesReceived &+= 1
                    let now = Date()
                    // Coalesce @Observable visual UI updates to ~20 Hz (50 ms) unless amplitude jumps sharply,
                    // while keeping real-time VAD / barge-in processing below at full native CoreAudio tap rate.
                    if now.timeIntervalSince(self.lastLevelUIPublishAt) >= 0.050 || abs(normalized - self.audioLevel) >= 0.04 {
                        self.lastLevelUIPublishAt = now
                        self.audioLevel = normalized
                        if !self.continuousLiveMode {
                            if self.isRecording && !spectrumBands.isEmpty {
                                self.dictationWaveformLevels = spectrumBands
                            }
                            var next = Array(self.waveformLevels.dropFirst())
                            next.append(normalized)
                            self.waveformLevels = next
                        }
                    }
                    if normalized > 0.25 {
                        self.lastSpeechAudioTime = now
                        if self.continuousLiveMode, !self.useSenseVoiceLiveASR, self.isRecording, now >= self.liveChimeEndsAt {
                            self.noteAppleSpeechStart(at: now)
                        }
                        // Silent-ASR Auto-Recovery Watchdog for Apple Speech fallback mode
                        if !self.useSenseVoiceLiveASR && self.isRecording && self.liveTranscript.isEmpty && !self.didRetryOnDeviceToggle {
                            if self.speechWhileEmptyStartedAt == nil {
                                self.speechWhileEmptyStartedAt = now
                            } else if let started = self.speechWhileEmptyStartedAt,
                                      now.timeIntervalSince(started) >= 2.0,
                                      let rec = self.activeRecognizer {
                                self.didRetryOnDeviceToggle = true
                                self.speechWhileEmptyStartedAt = nil
                                self.discardLiveUtterance()
                                print("[DSH-LIVE] silent-ASR watchdog flipping onDevice \(self.currentPreferOnDevice) -> \(!self.currentPreferOnDevice)")
                                self.hotSwapRecognitionRequest(
                                    recognizer: rec,
                                    language: self.activeLanguage,
                                    preferOnDevice: !self.currentPreferOnDevice,
                                    bargeInOnly: false
                                )
                            }
                        }
                    } else if self.liveTranscript.isEmpty,
                              let started = self.speechWhileEmptyStartedAt,
                              now.timeIntervalSince(self.lastSpeechAudioTime) > 0.65,
                              now.timeIntervalSince(started) < 2.0 {
                        self.speechWhileEmptyStartedAt = nil
                    }

                    if !self.continuousLiveMode && self.isRecording {
                        // True real-time 17-band FFT vocal spectrum (zero right-to-left scrolling!)
                        if rawRMS > 0.006 {
                            self.dictationSpokeDetected = true
                        }
                    }

                    if self.isBargeInMonitoring && !self.didTriggerBargeIn {
                        // 只对 UI 电平限幅，外放验证需要保留降音前后的真实比例。
                        let linearLevel = CGFloat(rawRMS * 55.0)
                        self.processBargeInAudioFrame(normalized: linearLevel, frameDuration: frameDur)
                    } else if self.useSenseVoiceLiveASR && self.isRecording {
                        self.processSenseVoiceListeningFrame(rawRMS: rawRMS, frameDuration: frameDur)
                    }
                }
            }
            guard tapInstalled else {
                if allowVPIO {
                    print("[DSH-LIVE] installTap failed under VPIO, retrying without VPIO")
                    beginAudioSession(recognizer: recognizer, language: language, preferOnDevice: preferOnDevice, bargeInOnly: bargeInOnly, allowVPIO: false)
                    return
                }
                if !bargeInOnly {
                    errorMessage = L10n.t("未检测到可用麦克风输入通道", lang: language)
                }
                isRecording = false
                isBargeInMonitoring = false
                return
            }

            engine.prepare()
            try engine.start()
            // Re-assert VPIO bypass AFTER `engine.start()` because CoreAudio can reset VPIO bypass during AudioOutputUnitStart!
            if vpioEnabled {
                engine.inputNode.isVoiceProcessingBypassed = !bargeInOnly
            }
            attachedPlayer?.play()
            attachedChime?.play()

            audioEngine = engine
            playerNode = attachedPlayer
            chimeNode = attachedChime
            isHardwareAECActive = vpioEnabled
            recognitionRequest = request
            isRecording = !bargeInOnly
            isBargeInMonitoring = bargeInOnly
            isAudioMonitoringOnly = false
            if bargeInOnly {
                bargeInStartedAt = Date()
            }

            print("[DSH-LIVE] audioEngine started: mode=videoChat vpio=\(vpioEnabled) bypassed=\(!bargeInOnly) senseVoice=\(useSenseVoiceLiveASR) onDevice=\(currentPreferOnDevice) bargeIn=\(bargeInOnly)")
            if let recognizer, let request {
                attachRecognitionTask(recognizer: recognizer, request: request, language: language, preferOnDevice: currentPreferOnDevice)
            }

            // Dead-Tap Watchdog: if VPIO started cleanly yet delivers 0 audio buffers after 0.95s,
            // automatically rebuild the engine without VPIO so the mic NEVER hangs silently!
            if vpioEnabled {
                deadTapWatchdogTask = Task { [weak self] in
                    try? await Task.sleep(for: .milliseconds(950))
                    guard !Task.isCancelled, let self, self.engineStartGen == startGen,
                          self.isRecording || self.isBargeInMonitoring else { return }
                    if self.tapFramesReceived == 0 {
                        print("[DSH-LIVE] dead-tap watchdog triggered (0 buffers under VPIO), restarting without VPIO")
                        self.beginAudioSession(
                            recognizer: recognizer,
                            language: language,
                            preferOnDevice: preferOnDevice,
                            bargeInOnly: self.isBargeInMonitoring,
                            allowVPIO: false
                        )
                    }
                }
            }
        } catch {
            print("[DSH-LIVE] engine.start error (allowVPIO=\(allowVPIO)): \(error.localizedDescription)")
            if allowVPIO {
                beginAudioSession(recognizer: recognizer, language: language, preferOnDevice: preferOnDevice, bargeInOnly: bargeInOnly, allowVPIO: false)
                return
            }
            if !bargeInOnly {
                errorMessage = "\(L10n.t("语音启动失败", lang: language)): \(error.localizedDescription)"
            }
            isRecording = false
            isBargeInMonitoring = false
        }
    }

    private func attachRecognitionTask(
        recognizer: SFSpeechRecognizer,
        request: SFSpeechAudioBufferRecognitionRequest,
        language: AppLanguagePreference,
        preferOnDevice: Bool
    ) {
        appleSpeechStartedAt = nil
        silenceCommitTask?.cancel()
        silenceCommitTask = nil
        let reqId = ObjectIdentifier(request)
        recognitionTask = SpeechAudioBridge.startRecognitionTask(
            recognizer: recognizer,
            request: request,
            onTranscript: { [weak self, requestBox] text, isFinal in
                let snapshot = requestBox.playbackSnapshot
                let hadPlayback = snapshot.hadPlayback(at: Date())
                let ref = snapshot.reference
                Task { @MainActor [weak self] in
                    guard let self, self.recognitionRequest.map(ObjectIdentifier.init) == reqId else { return }
                    if self.isBargeInMonitoring && !self.didTriggerBargeIn {
                        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                        if isFinal && !LiveVoiceASRFusion.hasMeaningfulSpeechContent(trimmed) {
                            self.discardLiveUtterance()
                            guard let rec = self.activeRecognizer else { return }
                            self.hotSwapRecognitionRequest(recognizer: rec, language: language,
                                preferOnDevice: preferOnDevice, bargeInOnly: true)
                            return
                        }
                        let now = Date()
                        if let gate = self.pendingAppleBargeIn {
                            self.liveTranscript = trimmed
                            guard let words = Self.gatedBargeInText(trimmed, ref: gate.reference, hadPlayback: gate.hadPlayback),
                                  !gate.commandOnly || LiveVoiceBargeInFilter.isInterruptCommand(words) else { return }
                            self.fireVoiceBargeIn(capturedText: words, hadActivePlayback: gate.hadPlayback, echoReference: gate.reference)
                            return
                        }
                        guard self.bargeInSensitivity != .tapOnly, now >= self.liveChimeEndsAt,
                              now >= self.echoRejectCooldownUntil, now >= self.vpioConvergingUntil,
                              now.timeIntervalSince(self.bargeInStartedAt) >= self.bargeInCalibrationSeconds,
                              let words = Self.gatedBargeInText(trimmed, ref: ref, hadPlayback: hadPlayback)
                        else { return }
                        if self.isSoftDucked || self.isAssistantPlayingThroughVPIO || self.isExternalSpeakerDuckable {
                            // 可降音的外放由音量和文字共同决定，不能让局部转写抢先停播。
                            guard self.bargeInVoiceOnsetAt != nil, !trimmed.isEmpty else { return }
                            self.liveTranscript = trimmed
                        } else if now.timeIntervalSince(self.lastPlaybackEndedAt) >= 0.30 {
                            self.fireVoiceBargeIn(capturedText: words, hadActivePlayback: hadPlayback, echoReference: ref)
                        }
                        return
                    }
                    guard self.isRecording || self.isTranscribingDictation else { return }
                    let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !trimmed.isEmpty {
                        self.liveTranscript = text
                    }
                    if !self.continuousLiveMode {
                        if isFinal {
                            self.dictationReceivedFinalCallback = true
                        }
                        return
                    }
                    guard self.noteAppleSpeech(trimmed) else {
                        if isFinal {
                            self.discardLiveUtterance()
                            guard self.audioEngine?.isRunning == true, let rec = self.activeRecognizer else { return }
                            self.hotSwapRecognitionRequest(recognizer: rec, language: language,
                                preferOnDevice: self.currentPreferOnDevice, bargeInOnly: false)
                        }
                        return
                    }
                    if isFinal {
                        self.commitAppleSpeech(reason: .recognitionFinal)
                    } else {
                        self.scheduleSilenceAutoCommit(currentTranscript: trimmed)
                    }
                }
            },
            onSilentEnd: { [weak self] code in
                Task { @MainActor [weak self] in
                    guard let self, self.recognitionRequest.map(ObjectIdentifier.init) == reqId else { return }
                    guard self.continuousLiveMode,
                          self.audioEngine?.isRunning == true,
                          self.isRecording || self.isBargeInMonitoring,
                          let rec = self.activeRecognizer else { return }
                    let wasBargeIn = self.isBargeInMonitoring
                    // Apple Speech ended the task after brief silence (1110) or transient reset (203):
                    // commit any meaningful captured text first, otherwise seamlessly re-arm so hands-free listening NEVER dies!
                    let captured = self.liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !wasBargeIn && LiveVoiceASRFusion.hasMeaningfulSpeechContent(captured) {
                        self.commitAppleSpeech(reason: .recognitionFinal)
                        return
                    }
                    self.discardLiveUtterance()
                    print("[DSH-LIVE] ASR ended silently (code=\(code)), re-arming continuous listening (bargeIn=\(wasBargeIn))")
                    try? await Task.sleep(for: .milliseconds(80))
                    guard self.recognitionRequest.map(ObjectIdentifier.init) == reqId,
                          self.audioEngine?.isRunning == true,
                          self.isRecording || self.isBargeInMonitoring else { return }
                    self.hotSwapRecognitionRequest(
                        recognizer: rec,
                        language: language,
                        preferOnDevice: self.currentPreferOnDevice,
                        bargeInOnly: self.isBargeInMonitoring
                    )
                }
            },
            onFailure: { [weak self] code, message in
                Task { @MainActor [weak self] in
                    guard let self, self.recognitionRequest.map(ObjectIdentifier.init) == reqId,
                          self.isRecording || self.isBargeInMonitoring else { return }
                    let wasBargeIn = self.isBargeInMonitoring
                    if self.continuousLiveMode { self.discardLiveUtterance() }
                    let isInitFailure = message.localizedCaseInsensitiveContains("Failed to initialize recognizer")
                        || code == 1101 || code == 1107 || code == 102
                    // Automatic single retry flipping on-device vs server mode before falling back
                    if !self.didRetryOnDeviceToggle,
                       let rec = self.activeRecognizer,
                       ((preferOnDevice && self.liveTranscript.isEmpty) || (isInitFailure && rec.supportsOnDeviceRecognition)) {
                        self.didRetryOnDeviceToggle = true
                        self.hotSwapRecognitionRequest(recognizer: rec, language: language, preferOnDevice: !preferOnDevice, bargeInOnly: wasBargeIn)
                        return
                    }
                    if wasBargeIn {
                        // Keep acoustic barge-in running even if ASR task silently ended!
                        self.recognitionRequest = nil
                        self.recognitionTask = nil
                        self.requestBox.set(nil)
                        return
                    }
                    if isInitFailure {
                        self.handleRecognizerUnavailable(language: language)
                    } else {
                        _ = self.stopRecording(deactivateSession: !self.continuousLiveMode)
                        self.errorMessage = "\(L10n.t("语音启动失败", lang: language)): \(message)"
                    }
                }
            }
        )
    }

    private func commitAppleSpeech(reason: UtteranceCommitReason) {
        let text = finishTurnKeepingWarmEngine()
        print("[DSH-LIVE] Apple Speech commit (\(reason.rawValue))")
        let detected = LiveSpeechLanguageDetector.detect(text: text)
        detectedLiveLanguage = detected
        if let multiCb = onAutoCommitMultilingualUtterance {
            multiCb(text, detected)
        } else {
            onAutoCommitUtterance?(text)
        }
    }

    private func scheduleSilenceAutoCommit(currentTranscript: String) {
        silenceCommitTask?.cancel()
        let now = Date()
        let start = appleSpeechStartedAt ?? now
        let deadline = start.addingTimeInterval(LiveVoiceEndpointPolicy.maxUtteranceSeconds)
        let delay = LiveVoiceEndpointPolicy.effectiveSilenceSeconds(
            baseSilenceSeconds: autoCommitSilenceSeconds, activeText: currentTranscript, speechDuration: now.timeIntervalSince(start)
        )
        silenceCommitTask = Task { [weak self] in
            guard let self else { return }
            while true {
                let target = min(deadline, max(now, self.lastSpeechAudioTime).addingTimeInterval(delay))
                let remaining = target.timeIntervalSinceNow
                if remaining <= 0 { break }
                do { try await Task.sleep(for: .seconds(remaining)) } catch { return }
            }
            guard !Task.isCancelled, self.isRecording else { return }
            if LiveVoiceASRFusion.hasMeaningfulSpeechContent(self.liveTranscript) {
                self.commitAppleSpeech(reason: Date() >= deadline ? .maxDuration : .silence)
            } else {
                self.discardLiveUtterance()
                guard self.continuousLiveMode, self.audioEngine?.isRunning == true, let rec = self.activeRecognizer else { return }
                self.hotSwapRecognitionRequest(recognizer: rec, language: self.activeLanguage,
                    preferOnDevice: self.currentPreferOnDevice, bargeInOnly: false)
            }
        }
    }

    private func handleRecognizerUnavailable(language: AppLanguagePreference) {
        recognitionRequest?.endAudio()
        recognitionTask?.cancel()
        recognitionRequest = nil
        recognitionTask = nil

        #if targetEnvironment(simulator)
        let hint = L10n.t("模拟器暂不支持苹果原生听写引擎（真机可用）· 点击下方「问问 DSH」可实时对话并语音播报", lang: language)
        #else
        let hint = L10n.t("苹果语音听写暂不可用，请在系统「设置 → 通用 → 键盘」开启「启用听写」", lang: language)
        #endif

        if continuousLiveMode {
            // Keep AVAudioEngine running in audio-monitoring mode so Live aurora still responds to voice!
            isRecording = false
            isAudioMonitoringOnly = (audioEngine?.isRunning == true)
            speechUnavailableHint = hint
        } else {
            _ = stopRecording()
            errorMessage = hint
        }
    }
}

/// Gemini / ChatGPT-grade Streaming Voice Output Engine supporting:
/// 1. Concurrent-pipelined Expressive Neural TTS (SiliconFlow CosyVoice2/IndexTTS2, Fish Audio/Fish Speech, MiniMax Speech, OpenAI/Self-hosted)
/// 2. Gapless sequential `AVAudioPlayer` queue with live output RMS metering (drives Live aurora pulse)
/// 3. Instant <30ms barge-in cancellation
/// 4. Automatic seamless fallback to iOS `AVSpeechSynthesizer` (Premium/Enhanced neural voices)
@Observable
@MainActor
final class NativeSpeechSpeaker: NSObject, AVSpeechSynthesizerDelegate, AVAudioPlayerDelegate {
    var speakingMessageId: String?
    /// True the exact millisecond the first synthesized audio chunk actually begins playing out loud
    /// (transitions Gemini Live UI from orbiting `∴` thinking dots to Audio-Synced Text Reveal!).
    private(set) var playbackStartedAt: Date?
    var isActivelyPlayingAudio = false
    /// Progressively revealed spoken text synchronized word-by-word to the currently playing TTS audio.
    var revealedSpokenText = ""
    /// Live playback RMS amplitude (0.0...1.0) while expressive neural TTS is speaking.
    var outputAudioLevel: CGFloat = 0.0
    /// Non-blocking hint if cloud TTS failed and fell back to system voice.
    var lastTTSErrorHint: String?
    /// Non-nil while auditioning a specific voice card in Settings or Quick Picker.
    var previewingVoiceId: String?
    /// Invoked when a single utterance or complete live stream finishes naturally (not cancelled),
    /// enabling hands-free continuous Live listening.
    var onFinishSpeaking: (() -> Void)?
    /// Optional unified VPIO full-duplex audio host (`NativeVoiceRecorder`). When connected during Live Voice,
    /// all neural TTS playback routes through its `AVAudioPlayerNode` inside the hardware-AEC `AVAudioEngine`,
    /// completely preventing the AI from hearing its own loudspeaker voice!
    weak var duplexAudioHost: NativeVoiceRecorder?

    struct ExpressiveStreamConfig {
        let client: ExpressiveTTSClient
        let engine: TTSEngineKind
        let voice: VoiceProfile
        let settings: LiveVoiceSettings
        let apiKey: String
        let referenceAudioData: Data?
        let referenceAudioURL: URL?
        let onDeviceModelDir: URL?
        /// Optional Tier-2 on-device neural fallback (e.g. OmniVoice Metal / Kokoro) when a cloud engine fails
        /// (such as MiniMax 1008 insufficient balance or network timeout), keeping high-emotion neural audio!
        let fallbackOnDeviceEngine: TTSEngineKind?
        let fallbackOnDeviceModelDir: URL?

        init(
            client: ExpressiveTTSClient,
            engine: TTSEngineKind,
            voice: VoiceProfile,
            settings: LiveVoiceSettings,
            apiKey: String,
            referenceAudioData: Data?,
            referenceAudioURL: URL?,
            onDeviceModelDir: URL?,
            fallbackOnDeviceEngine: TTSEngineKind? = nil,
            fallbackOnDeviceModelDir: URL? = nil
        ) {
            self.client = client
            self.engine = engine
            self.voice = voice
            self.settings = settings
            self.apiKey = apiKey
            self.referenceAudioData = referenceAudioData
            self.referenceAudioURL = referenceAudioURL
            self.onDeviceModelDir = onDeviceModelDir
            self.fallbackOnDeviceEngine = fallbackOnDeviceEngine
            self.fallbackOnDeviceModelDir = fallbackOnDeviceModelDir
        }
    }

    private let synthesizer = AVSpeechSynthesizer()
    private var activeUtteranceIds: Set<ObjectIdentifier> = []
    private var liveStreamActive = false
    private var liveStreamFinishedFeeding = false
    private var liveStreamLocale: Locale = .current
    private var liveSpeechRate: Double = 1.04
    private var cachedVoicesByLang: [String: AVSpeechSynthesisVoice] = [:]

    // Concurrent Expressive Neural TTS pipeline state
    private var expressiveConfig: ExpressiveStreamConfig?
    private var streamGeneration: UInt64 = 0
    private var nextSentenceSeq: Int = 0
    private var nextPlaySeq: Int = 0
    private var pendingSentenceText: [Int: String] = [:]
    struct PreparedSpeech: Sendable {
        let data: Data
        let duplexSamples: [Float]?

        nonisolated init(data: Data, interactive: Bool, playbackOnly: Bool) throws {
            guard interactive, let decoded = NativeVoiceRecorder.decodePlaybackPCM24k(data) else {
                // AVAudioPlayer may still support a format that the PCM converter rejected.
                self.data = data
                duplexSamples = nil
                return
            }
            let samples = NativeVoiceRecorder.trimSilenceAndFade(decoded.samples)
            guard samples.contains(where: { $0.isFinite && abs($0) > 0.0001 }) else {
                throw ExpressiveTTSError.invalidAudioResponse
            }
            // Streaming WAVs may declare an unknown data length. Give the standalone player a finite file.
            if playbackOnly {
                self.data = AudioReferenceProcessor.encodeWAV(samples: samples, sampleRate: 24_000)
                duplexSamples = nil
            } else {
                self.data = data
                duplexSamples = samples
            }
        }
    }

    private var bufferedAudio: [Int: Result<PreparedSpeech, Error>] = [:]
    private var playbackOnly = false
    private var synthTasks: [Int: Task<Void, Never>] = [:]
    private var activeAudioPlayer: AVAudioPlayer?
    private var isPlayingOnDuplexVPIO = false
    /// Clips already queued on the VPIO player node but not yet fully played back.
    private var vpioInFlightCount = 0
    private var isInteractiveLiveStream = false
    private var completedSpokenPrefix = ""
    private var activePlayingChunkText = ""

    private func activeEchoReference(for chunkText: String) -> String {
        Self.joinSpokenSegments(String(completedSpokenPrefix.suffix(80)), chunkText)
    }

    var recentEchoReference: String {
        if !activePlayingChunkText.isEmpty {
            return activeEchoReference(for: activePlayingChunkText)
        }
        return String(completedSpokenPrefix.suffix(160))
    }

    private var activeStreamToneCue: String? = nil
    private var meteringTask: Task<Void, Never>?
    private var isPlayingFallbackSentence = false

    override init() {
        super.init()
        synthesizer.delegate = self
    }

    /// Starts a streaming TTS session for Live Voice so sentences can be enqueued as soon as tokens arrive.
    func beginLiveStream(
        messageId: String,
        locale: Locale,
        keepLiveAudioSession: Bool = true,
        expressive: ExpressiveStreamConfig? = nil
    ) {
        stop()
        streamGeneration &+= 1
        lastTTSErrorHint = nil

        // Tap-only replies need no input or acoustic echo cancellation. Release the capture graph
        // before changing category. The normal finish / manual interrupt paths reopen it for listening.
        playbackOnly = keepLiveAudioSession && duplexAudioHost?.bargeInSensitivity == .tapOnly
        if playbackOnly {
            duplexAudioHost?.stopRecording(deactivateSession: false)
        }
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        let duplexAlreadyReady = keepLiveAudioSession && !playbackOnly && (duplexAudioHost?.isDuplexAudioSessionActive == true)
        if !duplexAlreadyReady {
            do {
                if keepLiveAudioSession && !playbackOnly {
                    if session.category != .playAndRecord || session.mode != .videoChat {
                        try session.setCategory(.playAndRecord, mode: .videoChat, options: [.defaultToSpeaker, .allowBluetoothHFP])
                    }
                } else {
                    try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
                }
                try session.setActive(true)
            } catch {
                let nsErr = error as NSError
                let isCannotInterrupt = nsErr.code == AVAudioSession.ErrorCode.cannotInterruptOthers.rawValue
                    || nsErr.code == AVAudioSession.ErrorCode.cannotStartPlaying.rawValue
                    || nsErr.code == AVAudioSession.ErrorCode.isBusy.rawValue
                if isCannotInterrupt {
                    // Retry with `.mixWithOthers` so transient Focus/banner/other-app audio never breaks Live Voice
                    let recovered: Bool = {
                        do {
                            if keepLiveAudioSession && !playbackOnly {
                                try session.setCategory(.playAndRecord, mode: .videoChat, options: [.defaultToSpeaker, .allowBluetoothHFP, .mixWithOthers])
                            } else {
                                try session.setCategory(.playback, mode: .spokenAudio, options: [.mixWithOthers, .duckOthers])
                            }
                            try session.setActive(true)
                            return true
                        } catch {
                            return false
                        }
                    }()
                    if !recovered {
                        #if canImport(UIKit)
                        if UIApplication.shared.applicationState == .active && !(duplexAudioHost?.isDuplexAudioSessionActive == true) {
                            lastTTSErrorHint = L10n.t("音频已中断，请重新开启麦克风", lang: AppStore.savedLanguage)
                        }
                        #endif
                    }
                } else {
                    lastTTSErrorHint = error.localizedDescription
                }
            }
        }
        #endif

        liveStreamActive = true
        playbackStartedAt = nil
        liveStreamFinishedFeeding = false
        isInteractiveLiveStream = keepLiveAudioSession
        isActivelyPlayingAudio = false
        completedSpokenPrefix = ""
        activePlayingChunkText = ""
        activeStreamToneCue = nil
        revealedSpokenText = ""
        liveStreamLocale = locale
        liveSpeechRate = expressive?.settings.speechRate ?? 1.04
        speakingMessageId = messageId

        if let expressive, expressive.engine != .system {
            if expressive.engine.isOnDevice {
                if expressive.onDeviceModelDir != nil {
                    expressiveConfig = expressive
                } else {
                    lastTTSErrorHint = L10n.t("请先在「设置 → 实时语音与音色」下载本机神经语音包（当前使用系统语音兜底）", lang: AppStore.savedLanguage)
                }
            } else {
                let trimmedKey = expressive.apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
                let base = expressive.settings.effectiveBaseURL.lowercased()
                let isSelfHosted = base.contains("127.0.0.1") || base.contains("localhost") || base.contains("192.168.") || base.contains("10.")
                    || (expressive.engine == .fishAudio && !base.contains("fish.audio"))
                if !trimmedKey.isEmpty || isSelfHosted {
                    expressiveConfig = expressive
                }
            }
        }
    }

    /// Enqueues one cleaned sentence/clause into the live speech queue.
    /// In Expressive TTS mode, launches background synthesis immediately while earlier sentences play.
    func enqueueLiveSentence(_ text: String) {
        guard liveStreamActive else { return }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        // Carry sustained emotional tone across stateless per-sentence streaming TTS calls so
        // emotions never drop back to flat neutral after sentence 1, while stripping cues everywhere except Fish S2/S3.
        let continuity = LiveEmotionCue.applyContinuity(to: trimmed, activeTone: activeStreamToneCue)
        activeStreamToneCue = continuity.activeTone
        let displayText = LiveEmotionCue.stripCues(trimmed)
        guard !displayText.isEmpty else { return }

        if let cfg = expressiveConfig {
            let seq = nextSentenceSeq
            nextSentenceSeq += 1
            let gen = streamGeneration
            let fastMode = isInteractiveLiveStream
            let standalone = playbackOnly
            pendingSentenceText[seq] = displayText
            let cloudText = (cfg.engine == .fishAudio) ? continuity.fishText : displayText
            let chunkEmotionCue = continuity.chunkTone
            let blockKey = cfg.engine.rawValue
            // After a non-transient cloud failure (e.g. insufficient balance), skip the doomed request entirely
            // and go straight to the on-device voice, instead of paying a failed round-trip on every sentence.
            let skipCloud = !cfg.engine.isOnDevice
                && cfg.fallbackOnDeviceEngine != nil
                && (Self.cloudTTSBlockedUntil[blockKey].map { $0 > Date() } ?? false)

            synthTasks[seq] = Task { [weak self] in
                @Sendable func prepare(_ data: Data) async throws -> PreparedSpeech {
                    try await Task.detached(priority: .userInitiated) {
                        try PreparedSpeech(data: data, interactive: fastMode, playbackOnly: standalone)
                    }.value
                }
                let result: Result<PreparedSpeech, Error>
                var cloudFallbackBanner: String?
                do {
                    if cfg.engine.isOnDevice, let modelDir = cfg.onDeviceModelDir {
                        let wavData = try await OnDeviceVoiceEngine.shared.synthesizeWAV(
                            engine: cfg.engine,
                            text: displayText,
                            modelDir: modelDir,
                            voice: cfg.voice,
                            speed: Float(cfg.settings.speechRate),
                            referenceAudioURL: cfg.referenceAudioURL,
                            persona: cfg.settings.personaStyle,
                            interactiveFastMode: fastMode
                        )
                        result = .success(try await prepare(wavData))
                    } else {
                        do {
                            if skipCloud { throw CloudTTSSkipped() }
                            let req = ExpressiveTTSRequest(
                                text: cloudText,
                                voice: cfg.voice,
                                settings: cfg.settings,
                                apiKey: cfg.apiKey,
                                referenceAudioData: cfg.referenceAudioData,
                                lowLatency: fastMode,
                                dynamicEmotionCue: chunkEmotionCue
                            )
                            let data = try await cfg.client.synthesizeSpeech(req)
                            result = .success(try await prepare(data))
                        } catch let cloudErr {
                            var reason = L10n.t("暂时不可用", lang: AppStore.savedLanguage)
                            if !(cloudErr is CloudTTSSkipped) {
                                if cloudErr is CancellationError { throw cloudErr }
                                let classified = Self.classifyCloudFailure(cloudErr)
                                reason = classified.reason
                                Self.cloudTTSBlockedUntil[blockKey] = Date().addingTimeInterval(classified.blockSeconds)
                            }
                            // Tier-2 High-Emotion On-Device Neural Fallback (e.g. OmniVoice Metal / Kokoro)
                            // whenever cloud TTS fails (such as MiniMax 1008 insufficient balance!)
                            if let fbEngine = cfg.fallbackOnDeviceEngine,
                               let fbDir = cfg.fallbackOnDeviceModelDir {
                                let wavData = try await OnDeviceVoiceEngine.shared.synthesizeWAV(
                                    engine: fbEngine,
                                    text: displayText,
                                    modelDir: fbDir,
                                    voice: cfg.voice,
                                    speed: Float(cfg.settings.speechRate),
                                    referenceAudioURL: cfg.referenceAudioURL,
                                    persona: cfg.settings.personaStyle,
                                    interactiveFastMode: fastMode
                                )
                                if !(cloudErr is CloudTTSSkipped) {
                                    cloudFallbackBanner = String(format: L10n.t("%@ %@，已自动切回本机 %@ 播报", lang: AppStore.savedLanguage), "\(L10n.t(cfg.engine.shortLabelZh, lang: AppStore.savedLanguage))", "\(reason)", "\(L10n.t(fbEngine.shortLabelZh, lang: AppStore.savedLanguage))")
                                }
                                result = .success(try await prepare(wavData))
                            } else {
                                throw cloudErr
                            }
                        }
                    }
                } catch {
                    result = .failure(error)
                }
                await MainActor.run { [weak self] in
                    guard let self, self.streamGeneration == gen, self.liveStreamActive else { return }
                    if let banner = cloudFallbackBanner, self.lastTTSErrorHint == nil {
                        self.lastTTSErrorHint = banner
                    }
                    self.synthTasks.removeValue(forKey: seq)
                    self.bufferedAudio[seq] = result
                    self.drainExpressiveQueue()
                }
            }
            return
        }

        enqueueSystemUtterance(displayText, locale: liveStreamLocale, rateMultiplier: Float(liveSpeechRate))
    }

    private struct CloudTTSSkipped: Error {}

    /// Per-engine "skip cloud until" timestamps shared across Live Voice sessions in this app run.
    static func clearCloudBlock(for engine: TTSEngineKind) {
        cloudTTSBlockedUntil.removeValue(forKey: engine.rawValue)
    }

    private static var cloudTTSBlockedUntil: [String: Date] = [:]

    /// Non-transient failures (balance / auth / missing key) skip the cloud engine for 30 minutes;
    /// transient ones (timeout, 5xx) only for a short cool-off so the current reply stays smooth.
    private static func classifyCloudFailure(_ error: Error) -> (blockSeconds: TimeInterval, reason: String) {
        if case ExpressiveTTSError.missingApiKey = error { return (1800, L10n.t("未配置 Key", lang: AppStore.savedLanguage)) }
        if case let ExpressiveTTSError.httpStatus(code, _) = error {
            switch code {
            case 402, 1008: return (1800, L10n.t("余额不足", lang: AppStore.savedLanguage))
            case 401, 403, 1004: return (1800, L10n.t("鉴权失败", lang: AppStore.savedLanguage))
            default: break
            }
        }
        let desc = error.localizedDescription.lowercased()
        if desc.contains("balance") || desc.contains("insufficient") || desc.contains("credit") || desc.contains("quota") || desc.contains("payment") {
            return (1800, L10n.t("余额不足", lang: AppStore.savedLanguage))
        }
        return (25, L10n.t("暂时不可用", lang: AppStore.savedLanguage))
    }

    /// Signals that no more sentences will be enqueued for the current Live Voice response.
    /// Fires `onFinishSpeaking` immediately if all queued chunks have already finished speaking.
    func finishLiveStream() {
        guard liveStreamActive else { return }
        liveStreamFinishedFeeding = true
        if expressiveConfig != nil {
            drainExpressiveQueue()
            return
        }
        if activeUtteranceIds.isEmpty {
            liveStreamActive = false
            liveStreamFinishedFeeding = false
            speakingMessageId = nil
            previewingVoiceId = nil
            outputAudioLevel = 0.0
            onFinishSpeaking?()
        }
    }

    /// Auditions a preset or cloned voice card using the configured expressive engine (or system voice fallback).
    func previewVoice(
        voice: VoiceProfile,
        text: String,
        locale: Locale,
        expressive: ExpressiveStreamConfig?,
        keepLiveAudioSession: Bool = false
    ) {
        if previewingVoiceId == voice.id {
            stop()
            return
        }
        beginLiveStream(
            messageId: "preview-\(voice.id)",
            locale: locale,
            keepLiveAudioSession: keepLiveAudioSession,
            expressive: expressive
        )
        previewingVoiceId = voice.id
        enqueueLiveSentence(text)
        finishLiveStream()
    }

    func toggleSpeak(messageId: String, markdown: String, locale: Locale) {
        if speakingMessageId == messageId {
            stop()
            return
        }
        stop()

        let plain = ChatFollowUpAdvisor.stripMarkdownForSpeech(markdown)
        guard !plain.isEmpty else { return }

        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try? session.setActive(true)
        #endif

        speakingMessageId = messageId
        enqueueSystemUtterance(plain, locale: locale, rateMultiplier: 1.04)
    }

    /// Smoothly ducks playback volume during early voice barge-in detection (75ms),
    /// eliminating residual echo so genuine human interruption is physically confirmed in ~220ms
    /// while brief ambient clicks restore cleanly to 100% without cancelling speech.
    func setTemporaryDuck(_ ducked: Bool) {
        if isPlayingOnDuplexVPIO {
            duplexAudioHost?.setLiveVPIODuck(ducked)
        }
        activeAudioPlayer?.setVolume(ducked ? NativeVoiceRecorder.bargeInDuckVolume : 1.0, fadeDuration: 0.025)
    }

    func stop() {
        streamGeneration &+= 1
        // 每个合成任务会取消自己的原生令牌，关闭试听不能中断实时对话。
        for (_, task) in synthTasks { task.cancel() }
        synthTasks.removeAll()
        bufferedAudio.removeAll()
        pendingSentenceText.removeAll()
        nextSentenceSeq = 0
        nextPlaySeq = 0
        expressiveConfig = nil
        isPlayingFallbackSentence = false
        isInteractiveLiveStream = false
        isActivelyPlayingAudio = false
        activePlayingChunkText = ""
        activeStreamToneCue = nil
        vpioInFlightCount = 0

        if isPlayingOnDuplexVPIO {
            isPlayingOnDuplexVPIO = false
            duplexAudioHost?.stopLiveVPIOPlayback()
        }
        duplexAudioHost?.isExternalSpeakerPlaying = false
        duplexAudioHost?.isExternalSpeakerDuckable = false

        meteringTask?.cancel()
        meteringTask = nil
        if let player = activeAudioPlayer {
            player.delegate = nil
            player.stop()
            activeAudioPlayer = nil
        }
        outputAudioLevel = 0.0

        activeUtteranceIds.removeAll()
        liveStreamActive = false
        liveStreamFinishedFeeding = false
        speakingMessageId = nil
        previewingVoiceId = nil
        if synthesizer.isSpeaking || synthesizer.isPaused {
            synthesizer.stopSpeaking(at: .immediate)
        }
    }

    private func drainExpressiveQueue() {
        guard liveStreamActive else { return }
        guard activeAudioPlayer == nil && !isPlayingFallbackSentence else { return }

        let gen = streamGeneration

        while let nextResult = bufferedAudio[nextPlaySeq] {
            let fallbackText = pendingSentenceText[nextPlaySeq] ?? ""

            // Primary Live Voice path: queue every ready clip back-to-back on the unified VPIO hardware-AEC graph
            // (sample-accurate, zero gap between sentences) while Apple's DSP cancels loudspeaker echo in hardware.
            if case let .success(clip) = nextResult, let samples = clip.duplexSamples, let host = duplexAudioHost {
                let chunkText = fallbackText
                if vpioInFlightCount == 0 && !chunkText.isEmpty {
                    host.updateAssistantEchoReference(activeEchoReference(for: chunkText))
                }
                let started = host.enqueueLiveAudioThroughVPIO(
                    samples,
                    onStart: { [weak self] in
                        guard let self, self.streamGeneration == gen else { return }
                        self.beginPlayingChunk(chunkText)
                    },
                    onProgress: { [weak self] level, pct in
                        guard let self, self.streamGeneration == gen, self.isPlayingOnDuplexVPIO else { return }
                        self.outputAudioLevel = level
                        self.updateRevealedText(chunk: chunkText, progress: pct)
                    },
                    onComplete: { [weak self] in
                        guard let self, self.streamGeneration == gen else { return }
                        self.vpioInFlightCount = max(0, self.vpioInFlightCount - 1)
                        self.isPlayingOnDuplexVPIO = self.vpioInFlightCount > 0
                        if !self.isPlayingOnDuplexVPIO { self.outputAudioLevel = 0.0 }
                        self.commitFinishedChunkText(chunkText)
                        self.drainExpressiveQueue()
                    }
                )
                if started {
                    bufferedAudio.removeValue(forKey: nextPlaySeq)
                    pendingSentenceText.removeValue(forKey: nextPlaySeq)
                    nextPlaySeq += 1
                    vpioInFlightCount += 1
                    isPlayingOnDuplexVPIO = true
                    continue
                }
            }

            // Non-VPIO paths (AVAudioPlayer / system voice) play strictly one at a time, after queued VPIO audio drains.
            if vpioInFlightCount > 0 { return }
            bufferedAudio.removeValue(forKey: nextPlaySeq)
            pendingSentenceText.removeValue(forKey: nextPlaySeq)

            switch nextResult {
            case let .success(clip):
                do {
                    let player = try AVAudioPlayer(data: clip.data)
                    player.delegate = self
                    player.isMeteringEnabled = true
                    let prepared = player.prepareToPlay()
                    if prepared && isInteractiveLiveStream && !fallbackText.isEmpty {
                        duplexAudioHost?.updateAssistantEchoReference(activeEchoReference(for: fallbackText))
                    }
                    if prepared && player.play() {
                        activeAudioPlayer = player
                        beginPlayingChunk(fallbackText)
                        if isInteractiveLiveStream {
                            duplexAudioHost?.isExternalSpeakerPlaying = true
                            duplexAudioHost?.isExternalSpeakerDuckable = true
                        }
                        startOutputMetering()
                        return
                    }
                    lastTTSErrorHint = ExpressiveTTSError.invalidAudioResponse.localizedDescription
                } catch {
                    let nsErr = error as NSError
                    if nsErr.domain == NSOSStatusErrorDomain && (nsErr.code == 560557684 || nsErr.code == 561017449 || nsErr.code == 560030580) {
                        lastTTSErrorHint = L10n.t("音频已中断，请重新开启麦克风", lang: AppStore.savedLanguage)
                    } else {
                        lastTTSErrorHint = error.localizedDescription
                    }
                }
            case let .failure(error):
                let nsErr = error as NSError
                if nsErr.domain == NSOSStatusErrorDomain && (nsErr.code == 560557684 || nsErr.code == 561017449 || nsErr.code == 560030580) {
                    lastTTSErrorHint = L10n.t("音频已中断，请重新开启麦克风", lang: AppStore.savedLanguage)
                } else {
                    lastTTSErrorHint = error.localizedDescription
                }
            }
            if startSystemFallbackIfEnabled(fallbackText) { return }
            nextPlaySeq += 1
        }

        if liveStreamFinishedFeeding && nextPlaySeq >= nextSentenceSeq && vpioInFlightCount == 0 {
            liveStreamActive = false
            liveStreamFinishedFeeding = false
            expressiveConfig = nil
            speakingMessageId = nil
            previewingVoiceId = nil
            isActivelyPlayingAudio = false
            outputAudioLevel = 0.0
            meteringTask?.cancel()
            meteringTask = nil
            onFinishSpeaking?()
        }
    }

    private static func joinSpokenSegments(_ prefix: String, _ next: String) -> String {
        guard !prefix.isEmpty else { return next }
        guard !next.isEmpty else { return prefix }
        if prefix.last?.isWhitespace == true || next.first?.isWhitespace == true {
            return prefix + next
        }
        // Automatically insert a space when joining English/ASCII punctuation or words (`area.` + `Highlights` -> `area. Highlights`)
        let prevASCIIPunctOrWord = prefix.last.map { ch in
            ch.isASCII && (ch.isLetter || ch.isNumber || ".,!?;:)".contains(ch))
        } ?? false
        let nextASCIIWord = next.first.map { ch in
            ch.isASCII && (ch.isLetter || ch.isNumber || "(".contains(ch))
        } ?? false
        if prevASCIIPunctOrWord && nextASCIIWord {
            return "\(prefix) \(next)"
        }
        return prefix + next
    }

    private func beginPlayingChunk(_ text: String) {
        if playbackStartedAt == nil { playbackStartedAt = Date() }
        isActivelyPlayingAudio = true
        activePlayingChunkText = text
        // 未播放的后续段落不可能产生回声，避免把真实追问中的地名等过滤掉。
        duplexAudioHost?.updateAssistantEchoReference(activeEchoReference(for: text))
    }

    private func updateRevealedText(chunk: String, progress: Double) {
        guard !chunk.isEmpty else { return }
        let chars = Array(chunk)
        let clamped = min(max(progress, 0.0), 1.0)
        // Lead slightly (1.06x) so the currently spoken word is always visibly readable right as you hear it
        let count = min(chars.count, max(1, Int(ceil(Double(chars.count) * min(1.0, clamped * 1.06)))))
        let partial = String(chars.prefix(count))
        let joined = Self.joinSpokenSegments(completedSpokenPrefix, partial)
        if joined != revealedSpokenText {
            revealedSpokenText = joined
        }
    }

    private func commitFinishedChunkText(_ chunk: String) {
        guard !chunk.isEmpty else { return }
        completedSpokenPrefix = Self.joinSpokenSegments(completedSpokenPrefix, chunk)
        activePlayingChunkText = ""
        revealedSpokenText = completedSpokenPrefix
    }

    private func startOutputMetering() {
        meteringTask?.cancel()
        let gen = streamGeneration
        meteringTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(55))
                guard !Task.isCancelled, let self, self.streamGeneration == gen,
                      let player = self.activeAudioPlayer, player.isPlaying else { break }
                player.updateMeters()
                let power = player.averagePower(forChannel: 0) // -160 dB .. 0 dB
                let linear = max(0.0, min(1.0, (power + 48.0) / 42.0))
                self.outputAudioLevel = CGFloat(linear)
                if player.duration > 0.05 && !self.activePlayingChunkText.isEmpty {
                    let pct = min(1.0, player.currentTime / player.duration)
                    self.updateRevealedText(chunk: self.activePlayingChunkText, progress: pct)
                }
            }
            await MainActor.run { [weak self] in
                if self?.activeAudioPlayer == nil {
                    self?.outputAudioLevel = 0.0
                }
            }
        }
    }

    private func startSystemFallbackIfEnabled(_ text: String) -> Bool {
        guard expressiveConfig?.settings.autoFallbackToSystemVoice == true, !text.isEmpty else { return false }
        isPlayingFallbackSentence = true
        enqueueSystemUtterance(text, locale: liveStreamLocale, rateMultiplier: Float(liveSpeechRate))
        return true
    }

    private func enqueueSystemUtterance(_ text: String, locale: Locale, rateMultiplier: Float) {
        let utterance = AVSpeechUtterance(string: text)
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let effectiveLocale = trimmed.count >= 3 ? LiveSpeechLanguageDetector.detect(text: trimmed).speechLocale : locale
        utterance.voice = bestVoice(for: effectiveLocale)
        let clamped = min(max(rateMultiplier, 0.8), 1.25)
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate * clamped
        utterance.preUtteranceDelay = 0.0
        utterance.postUtteranceDelay = 0.03
        if isInteractiveLiveStream && activeUtteranceIds.isEmpty && !text.isEmpty {
            duplexAudioHost?.updateAssistantEchoReference(activeEchoReference(for: text))
        }
        activeUtteranceIds.insert(ObjectIdentifier(utterance))
        synthesizer.speak(utterance)
    }

    private func bestVoice(for locale: Locale) -> AVSpeechSynthesisVoice? {
        let normalizedTag = locale.identifier.replacingOccurrences(of: "_", with: "-")
        if let cached = cachedVoicesByLang[normalizedTag] {
            return cached
        }
        let langCode = locale.language.languageCode?.identifier.lowercased() ?? "en"
        let allVoices = AVSpeechSynthesisVoice.speechVoices()
        let exactMatches = allVoices.filter {
            $0.language.replacingOccurrences(of: "_", with: "-").caseInsensitiveCompare(normalizedTag) == .orderedSame
        }
        let pool: [AVSpeechSynthesisVoice]
        if !exactMatches.isEmpty {
            pool = exactMatches
        } else {
            pool = allVoices.filter {
                $0.language.lowercased().hasPrefix(langCode)
            }
        }
        let best = pool.max(by: { $0.quality.rawValue < $1.quality.rawValue })
            ?? AVSpeechSynthesisVoice(language: normalizedTag)
            ?? AVSpeechSynthesisVoice(language: langCode)
        if let best {
            cachedVoicesByLang[normalizedTag] = best
        }
        return best
    }

    nonisolated func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) {
        audioPlayerDidFinishPlaying(player, successfully: false)
    }

    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor [weak self] in
            guard let self, self.activeAudioPlayer === player else { return }
            self.activeAudioPlayer = nil
            self.duplexAudioHost?.isExternalSpeakerPlaying = false
            self.duplexAudioHost?.isExternalSpeakerDuckable = false
            self.meteringTask?.cancel()
            self.meteringTask = nil
            self.outputAudioLevel = 0.0
            if flag {
                self.commitFinishedChunkText(self.activePlayingChunkText)
            } else {
                self.lastTTSErrorHint = ExpressiveTTSError.invalidAudioResponse.localizedDescription
                self.isActivelyPlayingAudio = false
                if self.startSystemFallbackIfEnabled(self.activePlayingChunkText) { return }
            }
            self.nextPlaySeq += 1
            self.drainExpressiveQueue()
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didStart utterance: AVSpeechUtterance) {
        let uid = ObjectIdentifier(utterance)
        let text = utterance.speechString
        Task { @MainActor [weak self] in
            guard let self, self.liveStreamActive, self.activeUtteranceIds.contains(uid) else { return }
            if self.isInteractiveLiveStream {
                self.duplexAudioHost?.isExternalSpeakerPlaying = true
                self.duplexAudioHost?.isExternalSpeakerDuckable = false
            }
            self.beginPlayingChunk(text)
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, willSpeakRangeOfSpeechString range: NSRange, utterance: AVSpeechUtterance) {
        let uid = ObjectIdentifier(utterance)
        let text = utterance.speechString
        guard let spoken = Range(range, in: text) else { return }
        Task { @MainActor [weak self] in
            guard let self, self.liveStreamActive, self.activeUtteranceIds.contains(uid) else { return }
            self.revealedSpokenText = Self.joinSpokenSegments(self.completedSpokenPrefix, String(text[..<spoken.upperBound]))
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        endSystemUtterance(ObjectIdentifier(utterance), completedText: utterance.speechString)
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        endSystemUtterance(ObjectIdentifier(utterance), completedText: nil)
    }

    private nonisolated func endSystemUtterance(_ uid: ObjectIdentifier, completedText: String?) {
        Task { @MainActor [weak self] in
            // stop() removes the IDs first, so manual interruptions cannot advance a newer reply.
            guard let self, self.activeUtteranceIds.remove(uid) != nil else { return }
            if let completedText {
                if self.liveStreamActive { self.commitFinishedChunkText(completedText) }
            } else {
                self.lastTTSErrorHint = L10n.t("音频已中断，请重新开启麦克风", lang: AppStore.savedLanguage)
            }
            if self.activeUtteranceIds.isEmpty {
                self.isActivelyPlayingAudio = false
                self.duplexAudioHost?.isExternalSpeakerPlaying = false
                self.duplexAudioHost?.isExternalSpeakerDuckable = false
            }
            if self.isPlayingFallbackSentence {
                self.isPlayingFallbackSentence = false
                self.nextPlaySeq += 1
                self.drainExpressiveQueue()
            } else if self.liveStreamActive {
                if self.liveStreamFinishedFeeding { self.finishLiveStream() }
            } else if self.activeUtteranceIds.isEmpty {
                self.speakingMessageId = nil
                self.previewingVoiceId = nil
                self.onFinishSpeaking?()
            }
        }
    }
}

/// Nonisolated bridge writing captured audio tap buffers to a compressed `.m4a` file while
/// simultaneously streaming the exact same audio into `SFSpeechRecognizer` for automatic reference transcript generation.
private enum ReferenceCaptureBridge {
    nonisolated static func installCaptureTap(
        on inputNode: AVAudioInputNode,
        outputURL: URL,
        request: SFSpeechAudioBufferRecognitionRequest?,
        onLevel: @escaping @Sendable (CGFloat) -> Void
    ) throws -> AVAudioFile {
        inputNode.removeTap(onBus: 0)
        let outFormat = inputNode.outputFormat(forBus: 0)
        let hwFormat = inputNode.inputFormat(forBus: 0)
        let tapFormat = (outFormat.sampleRate > 0 && outFormat.channelCount > 0) ? outFormat : hwFormat
        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVSampleRateKey: tapFormat.sampleRate,
            AVNumberOfChannelsKey: tapFormat.channelCount,
            AVEncoderAudioQualityKey: AVAudioQuality.high.rawValue,
        ]
        let audioFile = try AVAudioFile(forWriting: outputURL, settings: settings, commonFormat: tapFormat.commonFormat, interleaved: tapFormat.isInterleaved)
        inputNode.installTap(onBus: 0, bufferSize: 1024, format: tapFormat) { buffer, _ in
            try? audioFile.write(from: buffer)
            request?.append(buffer)
            guard let channelData = buffer.floatChannelData?[0] else { return }
            let count = Int(buffer.frameLength)
            guard count > 0 else { return }
            var sum: Float = 0
            for i in 0..<count {
                let s = channelData[i]
                sum += s * s
            }
            let rms = sqrt(sum / Float(count))
            onLevel(min(max(CGFloat(rms * 14.0), 0.12), 1.0))
        }
        return audioFile
    }
}

/// Records a 5–20 second `.m4a` voice sample for zero-shot voice cloning with live auto-transcription and instant playback preview.
@Observable
@MainActor
final class ReferenceAudioRecorder: NSObject, AVAudioPlayerDelegate {
    var isRecording = false
    var isPlayingPreview = false
    var elapsedSeconds: Double = 0
    var audioLevel: CGFloat = 0.12
    var waveformLevels: [CGFloat] = Array(repeating: 0.16, count: 16)
    var autoTranscript: String = ""
    var recordedURL: URL?
    var errorMessage: String?

    private var audioEngine: AVAudioEngine?
    private var outputFile: AVAudioFile?
    private var recognitionRequest: SFSpeechAudioBufferRecognitionRequest?
    private var recognitionTask: SFSpeechRecognitionTask?
    private var timerTask: Task<Void, Never>?
    private var previewPlayer: AVAudioPlayer?
    private var startDate: Date?
    private var lastLevelUIPublishUptime: TimeInterval = 0

    func startRecording(locale: Locale, language: AppLanguagePreference) {
        stopPlayback()
        stopRecording()
        errorMessage = nil
        autoTranscript = ""
        elapsedSeconds = 0
        if let recordedURL { try? FileManager.default.removeItem(at: recordedURL) }
        recordedURL = nil

        Task { [weak self] in
            guard let self else { return }
            let micGranted = await SpeechAudioBridge.requestMicrophonePermission()
            guard micGranted else {
                self.errorMessage = L10n.t("请在「设置 → 手机能力」开启麦克风权限", lang: language)
                return
            }
            let speechStatus = await SpeechAudioBridge.requestSpeechAuthorization()

            let tempURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("dsh-voice-ref-\(UUID().uuidString).m4a")
            do {
                let session = AVAudioSession.sharedInstance()
                try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothHFP])
                try session.setActive(true)

                let engine = AVAudioEngine()
                var recRequest: SFSpeechAudioBufferRecognitionRequest?
                var recognizer: SFSpeechRecognizer?
                if speechStatus == .authorized, let rec = SpeechAudioBridge.resolveSupportedRecognizer(preferred: locale) {
                    let req = SFSpeechAudioBufferRecognitionRequest()
                    req.shouldReportPartialResults = true
                    if rec.supportsOnDeviceRecognition {
                        req.requiresOnDeviceRecognition = true
                    }
                    recRequest = req
                    recognizer = rec
                }

                let file = try ReferenceCaptureBridge.installCaptureTap(
                    on: engine.inputNode,
                    outputURL: tempURL,
                    request: recRequest
                ) { [weak self] level in
                    Task { @MainActor [weak self] in
                        guard let self, self.isRecording else { return }
                        let now = ProcessInfo.processInfo.systemUptime
                        if now - self.lastLevelUIPublishUptime >= 0.050 {
                            self.lastLevelUIPublishUptime = now
                            self.audioLevel = level
                            var next = Array(self.waveformLevels.dropFirst())
                            next.append(level)
                            self.waveformLevels = next
                        }
                    }
                }

                engine.prepare()
                try engine.start()

                self.audioEngine = engine
                self.outputFile = file
                self.recognitionRequest = recRequest
                self.recordedURL = tempURL
                self.isRecording = true
                self.startDate = Date()

                if let recognizer, let recRequest {
                    self.recognitionTask = SpeechAudioBridge.startRecognitionTask(
                        recognizer: recognizer,
                        request: recRequest,
                        onTranscript: { [weak self] text, _ in
                            Task { @MainActor [weak self] in
                                guard let self, !text.isEmpty else { return }
                                self.autoTranscript = text
                            }
                        },
                        onFailure: { _, _ in }
                    )
                }

                self.timerTask = Task { [weak self] in
                    while !Task.isCancelled {
                        try? await Task.sleep(for: .milliseconds(100))
                        guard !Task.isCancelled, let self, self.isRecording, let start = self.startDate else { break }
                        let sec = Date().timeIntervalSince(start)
                        self.elapsedSeconds = sec
                        // Automatically cap reference recording at 12.5 seconds (ideal 8-12s for 1:1 transcript alignment)
                        if sec >= 12.5 {
                            self.stopRecording()
                            break
                        }
                    }
                }
            } catch {
                self.errorMessage = error.localizedDescription
                self.isRecording = false
            }
        }
    }

    func stopRecording() {
        timerTask?.cancel()
        timerTask = nil
        if let engine = audioEngine {
            engine.stop()
            engine.inputNode.removeTap(onBus: 0)
        }
        recognitionRequest?.endAudio()
        recognitionTask?.cancel()
        audioEngine = nil
        outputFile = nil // Closes and finalizes M4A header!
        recognitionRequest = nil
        recognitionTask = nil
        isRecording = false
        audioLevel = 0.12
        lastLevelUIPublishUptime = 0
    }

    func togglePreviewPlayback(url: URL) {
        if isPlayingPreview {
            stopPlayback()
            return
        }
        stopRecording()
        do {
            #if os(iOS)
            let session = AVAudioSession.sharedInstance()
            try? session.setCategory(.playback, mode: .default)
            try? session.setActive(true)
            #endif
            let player = try AVAudioPlayer(contentsOf: url)
            player.delegate = self
            player.prepareToPlay()
            player.play()
            previewPlayer = player
            isPlayingPreview = true
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func stopPlayback() {
        previewPlayer?.delegate = nil
        previewPlayer?.stop()
        previewPlayer = nil
        isPlayingPreview = false
    }

    nonisolated func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) {
        audioPlayerDidFinishPlaying(player, successfully: false)
    }

    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor [weak self] in
            self?.previewPlayer = nil
            self?.isPlayingPreview = false
        }
    }
}
