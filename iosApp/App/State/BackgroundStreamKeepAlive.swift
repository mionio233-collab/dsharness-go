import AVFoundation
import Foundation
#if canImport(UIKit)
import UIKit
#endif

/// Keeps active AI streaming & agent tool sessions alive cleanly when the user switches apps
/// or locks the iPhone screen, preventing iOS from suspending the process and dropping open
/// SSE/TCP sockets after ~25–30 seconds.
///
/// Design principles:
/// 1. Reference-counted by conversation stream ID — strictly ZERO background activity when idle.
/// 2. Combines `UIApplication.beginBackgroundTask` with a silent `.playback + .mixWithOthers`
///    in-memory audio keep-alive ONLY while a stream is actively running AND the app leaves
///    foreground (never pauses/ducks the user's Music, Podcasts, or Videos, and never collides
///    with Live Voice's `.playAndRecord` VPIO audio session).
/// 3. Enforces a 15-minute hard safety ceiling so an abandoned/hung network call can never
///    drain battery indefinitely.
@MainActor
final class BackgroundStreamKeepAlive {
    static let shared = BackgroundStreamKeepAlive()

    /// Set to `true` while `DSHLiveVoiceView` owns `AVAudioSession` (`.playAndRecord`).
    var isLiveVoiceAudioActive: Bool = false {
        didSet {
            if isLiveVoiceAudioActive {
                stopSilentAudioKeepAlive()
            } else {
                syncKeepAliveState()
            }
        }
    }

    /// Allows disabling silent audio keep-alive in tests or if the user opts out.
    var enableAudioKeepAlive: Bool = true {
        didSet { syncKeepAliveState() }
    }

    private let enableSystemSideEffects: Bool
    private(set) var activeStreamIds: Set<String> = []
    private(set) var isSceneInactiveOrBackground: Bool = false

    #if canImport(UIKit)
    private var bgTaskId: UIBackgroundTaskIdentifier = .invalid
    private var silentPlayer: AVAudioPlayer?
    private var didActivateAudioSession: Bool = false
    private var safetyDeadlineTask: Task<Void, Never>?
    private var silentWAVDataCache: Data?
    nonisolated(unsafe) private var notificationObservers: [NSObjectProtocol] = []
    #endif

    init(enableSystemSideEffects: Bool = true) {
        self.enableSystemSideEffects = enableSystemSideEffects
        #if canImport(UIKit)
        if enableSystemSideEffects {
            registerLifecycleObservers()
        }
        #endif
    }

    deinit {
        #if canImport(UIKit)
        for token in notificationObservers {
            NotificationCenter.default.removeObserver(token)
        }
        #endif
    }

    var hasActiveStreams: Bool { !activeStreamIds.isEmpty }

    func beginStream(_ id: String) {
        activeStreamIds.insert(id)
        syncKeepAliveState()
    }

    func endStream(_ id: String) {
        activeStreamIds.remove(id)
        syncKeepAliveState()
    }

    func sceneDidLeaveForeground() {
        isSceneInactiveOrBackground = true
        syncKeepAliveState()
    }

    func sceneDidBecomeActive() {
        isSceneInactiveOrBackground = false
        syncKeepAliveState()
    }

    private func syncKeepAliveState() {
        #if canImport(UIKit)
        guard enableSystemSideEffects else { return }
        let running = !activeStreamIds.isEmpty

        if running {
            ensureBackgroundTaskAssertion()
            if isSceneInactiveOrBackground && enableAudioKeepAlive && !isLiveVoiceAudioActive {
                startSilentAudioKeepAliveIfNeeded()
            } else {
                stopSilentAudioKeepAlive()
            }
        } else {
            stopSilentAudioKeepAlive()
            endBackgroundTaskAssertion()
        }
        #endif
    }

    #if canImport(UIKit)
    private func registerLifecycleObservers() {
        let nc = NotificationCenter.default
        // Arm silent keep-alive synchronously on `willResignActive` (before lock-screen / app-switch finishes
        // transitioning to background) so iOS reliably grants background audio continuity without frame delay.
        notificationObservers.append(
            nc.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in self?.sceneDidLeaveForeground() }
            }
        )
        notificationObservers.append(
            nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in self?.sceneDidLeaveForeground() }
            }
        )
        notificationObservers.append(
            nc.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in self?.sceneDidBecomeActive() }
            }
        )
        notificationObservers.append(
            nc.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
                let rawType = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
                Task { @MainActor in
                    guard let self else { return }
                    if rawType == AVAudioSession.InterruptionType.ended.rawValue {
                        self.syncKeepAliveState()
                    }
                }
            }
        )
    }

    private func ensureBackgroundTaskAssertion() {
        guard bgTaskId == .invalid else { return }
        bgTaskId = UIApplication.shared.beginBackgroundTask(withName: "DSHActiveStreamKeepAlive") { [weak self] in
            Task { @MainActor in
                guard let self else { return }
                // Before iOS expires the short ~30s assertion, ensure silent audio keep-alive is armed if still streaming!
                if !self.activeStreamIds.isEmpty && self.enableAudioKeepAlive && !self.isLiveVoiceAudioActive {
                    self.startSilentAudioKeepAliveIfNeeded()
                }
                self.endBackgroundTaskAssertion()
            }
        }
    }

    private func endBackgroundTaskAssertion() {
        guard bgTaskId != .invalid else { return }
        let id = bgTaskId
        bgTaskId = .invalid
        UIApplication.shared.endBackgroundTask(id)
    }

    private func startSilentAudioKeepAliveIfNeeded() {
        guard silentPlayer?.isPlaying != true else { return }
        do {
            let session = AVAudioSession.sharedInstance()
            // `.mixWithOthers` guarantees we NEVER interrupt or duck the user's Apple Music, Spotify,
            // Bilibili, podcasts, or calls when switching apps during an AI response.
            try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
            try session.setActive(true)
            didActivateAudioSession = true

            let wav = silentWAVDataCache ?? Self.makeSilentWAVData()
            silentWAVDataCache = wav

            let player = try AVAudioPlayer(data: wav)
            player.numberOfLoops = -1
            // PCM samples are bit-exact digital zero (0x0000), so volume 0.01 outputs exact 0.0 dB silence
            // while preventing iOS from treating a volume-0 player as muted/suspended in background.
            player.volume = 0.01
            player.prepareToPlay()
            if player.play() {
                silentPlayer = player
                armSafetyWatchdog()
            }
        } catch {
            // Best-effort: fallback to standard UIBackgroundTask if audio route cannot be activated.
        }
    }

    private func stopSilentAudioKeepAlive() {
        safetyDeadlineTask?.cancel()
        safetyDeadlineTask = nil
        if let player = silentPlayer {
            player.stop()
            silentPlayer = nil
        }
        if didActivateAudioSession && !isLiveVoiceAudioActive {
            didActivateAudioSession = false
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    private func armSafetyWatchdog() {
        safetyDeadlineTask?.cancel()
        safetyDeadlineTask = Task { [weak self] in
            // 15-minute ceiling matches OpenAIChatClient resource timeout so background audio can never leak.
            try? await Task.sleep(for: .seconds(900))
            guard !Task.isCancelled else { return }
            await MainActor.run {
                self?.stopSilentAudioKeepAlive()
                self?.endBackgroundTaskAssertion()
            }
        }
    }

    /// Generates a minimal 1-second 8 kHz 16-bit mono silent PCM WAV in memory (~16 KB, zero disk I/O).
    private static func makeSilentWAVData() -> Data {
        let sampleRate: UInt32 = 8_000
        let numChannels: UInt16 = 1
        let bitsPerSample: UInt16 = 16
        let numSamples: UInt32 = sampleRate
        let dataSize = numSamples * UInt32(numChannels) * UInt32(bitsPerSample / 8)
        let chunkSize = 36 + dataSize
        let byteRate = sampleRate * UInt32(numChannels) * UInt32(bitsPerSample / 8)
        let blockAlign = numChannels * (bitsPerSample / 8)

        var data = Data(capacity: Int(44 + dataSize))
        func appendLE<T: FixedWidthInteger>(_ value: T) {
            var le = value.littleEndian
            withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
        }
        data.append(contentsOf: "RIFF".utf8)
        appendLE(chunkSize)
        data.append(contentsOf: "WAVE".utf8)
        data.append(contentsOf: "fmt ".utf8)
        appendLE(UInt32(16))
        appendLE(UInt16(1)) // PCM
        appendLE(numChannels)
        appendLE(sampleRate)
        appendLE(byteRate)
        appendLE(blockAlign)
        appendLE(bitsPerSample)
        data.append(contentsOf: "data".utf8)
        appendLE(dataSize)
        data.append(Data(count: Int(dataSize)))
        return data
    }
    #endif
}
